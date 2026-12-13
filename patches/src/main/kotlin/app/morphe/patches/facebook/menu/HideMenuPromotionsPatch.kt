/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.menu

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.font.textLayoutObtainPatch
import app.morphe.patches.facebook.media.taptoplay.isEnumNaming
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.profile.bloksNodeFactsPatch
import app.morphe.patches.facebook.profile.bloksNodes
import app.morphe.patches.facebook.profile.childGetters
import app.morphe.patches.facebook.profile.filterChildren
import app.morphe.patches.facebook.profile.isChildGetter
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.executeBytecode
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField

internal const val HIDE_SECTION = "$EXTENSION_PACKAGE/menu/MenuSections;->hideSection(Ljava/lang/Object;)Z"
internal const val HIDE_SERVER_SECTION = "$EXTENSION_PACKAGE/menu/MenuSections;->hideServerSection(Ljava/lang/Object;)Z"
internal const val HIDE_FOLDER = "$EXTENSION_PACKAGE/menu/MenuSections;->hideFolder(Ljava/lang/Object;)Z"
internal const val SECTION_FOLDED = "$EXTENSION_PACKAGE/menu/MenuSections;->collapsed(ZLjava/lang/Object;)Z"
internal const val MUSE_DISMISSED ="$EXTENSION_PACKAGE/menu/MuseCard;->dismissed(ZLjava/lang/Object;)Z"
internal const val SHORTCUTS_KEPT = "$EXTENSION_PACKAGE/menu/MenuShortcuts;->kept(Ljava/util/List;)Ljava/util/List;"
internal const val TILES_SHOWN = "$EXTENSION_PACKAGE/menu/MenuShortcuts;->shown(I)I"
internal const val HELP_ROWS_KEPT = "$EXTENSION_PACKAGE/menu/MenuRows;->help(Ljava/util/List;)Ljava/util/List;"
internal const val SETTINGS_ROWS_KEPT = "$EXTENSION_PACKAGE/menu/MenuRows;->settings(Ljava/util/List;)Ljava/util/List;"
internal const val SUBSCRIPTION_ROWS_KEPT = "$EXTENSION_PACKAGE/menu/MenuRows;->subscriptions(Ljava/util/List;)Ljava/util/List;"
internal const val LIST_COPY_OF = "$IMMUTABLE_LIST->copyOf(Ljava/util/Collection;)$IMMUTABLE_LIST"
internal const val HEADER_KEPT_OPEN = "$EXTENSION_PACKAGE/menu/MenuSections;->keepsHeaderOpen(Ljava/lang/Object;)Z"
internal const val MENU_BLOKS_CHILDREN = "$EXTENSION_PACKAGE/menu/MenuBloks;->children(Ljava/util/List;)Ljava/util/List;"
internal const val MENU_BLOKS_VISITED = "$EXTENSION_PACKAGE/menu/MenuBloks;->visited(Ljava/lang/Object;)Ljava/lang/Object;"
private const val SPARSE_VALUE_AT = "Landroid/util/SparseArray;->valueAt(I)Ljava/lang/Object;"

/** A Bloks node's attribute walk: one visitor in, a boolean out, every attribute read by its index. */
internal fun visitsAttributes(method: Method): Boolean =
    !AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null &&
        method.returnType == "Z" && method.parameterTypes.size == 1 &&
        method.implementation!!.instructions.any { (it as? ReferenceInstruction)?.reference?.toString() == SPARSE_VALUE_AT }

/** Hands each attribute the walk reads to [MENU_BLOKS_VISITED] before the visitor sees it. */
internal fun MutableMethod.passVisitedValues() {
    val reads = implementation!!.instructions.withIndex()
        .filter { (it.value as? ReferenceInstruction)?.reference?.toString() == SPARSE_VALUE_AT }.map { it.index }
    for (index in reads.asReversed()) {
        val result = getInstruction(index + 1)
        if (result.opcode != Opcode.MOVE_RESULT_OBJECT) {
            throw PatchException("$PATCH: $definingClass->$name doesn't keep the value it reads")
        }
        val register = (result as OneRegisterInstruction).registerA
        addInstructions(
            index + 2,
            """
                invoke-static/range { v$register .. v$register }, $MENU_BLOKS_VISITED
                move-result-object v$register
            """,
        )
    }
}

/** The boolean the patch adds to the Menu's group header, set on a header whose group is kept open. */
internal const val HEADER_FLAG = "hushKeptOpen"

/**
 * Both sections of a Menu group ask the extension about the group as soon as they know it, and
 * hand back no children when it says the group goes. See MenuSectionAnchors.kt for how the Menu is
 * built. Help and support goes only by its own switch (issue #224), and every other group, Settings
 * included, builds as Facebook built it. The server section asks again right before it adds the
 * bookmarks folder Facebook draws inside it, and a yes leaves only that folder out: the PROFILE
 * group's, Your shortcuts, goes by its own switch while the profile card around it stays (#445).
 *
 * Right after the native section reads its group, whether the group is folded goes to the extension
 * too, which can answer that Settings and privacy is open, so it builds its rows without a tap
 * (issue #224). A tap on its header leaves it open too, since the next build asks again. Whether the
 * group starts open, which seeds its header's chevron and label, gets the same answer, so the header
 * opens with it. After that the header keeps whether it's collapsed in its own state and flips it on
 * every tap, so the section also marks the header it makes for a group kept open, and the header's
 * render and tap handler take a marked header as expanded. If Facebook moved the fold or the header,
 * the rest of the patch goes on without it.
 *
 * The Muse card is a bookmark, not a group: right after its component reads whether the card was
 * dismissed, the answer and the bookmark go to the extension, which can answer yes instead. See
 * MuseCardAnchors.kt.
 *
 * The Meta AI shortcut is a bookmark too, one of the Menu's shortcut rows: right after their
 * section reads its list of bookmarks, the list goes through the extension, which can leave Meta
 * AI's out, and back into an ImmutableList. See MenuShortcutAnchors.kt.
 *
 * Right after that section reads how many tiles show above See more, the count goes to the extension
 * too, which can answer the count picked in Menu tiles before See more, or more than any Menu holds
 * while Open See more in the Menu is on, so every tile shows and See more doesn't (#721). The same
 * list hook puts the tiles picked in Menu tile order first. See MenuShortcutAnchors.kt.
 *
 * The Help and support and Settings and privacy rows come to the native section from two builders.
 * Right after each call the list goes through the extension, which leaves out the rows picked in
 * Menu tiles to hide, and back into an ImmutableList. 584 inlined both builders into the section,
 * so there the hooks go right after it reads or writes each kept list. The Subscriptions group
 * (Meta Verified, Facebook Plus, Meta One) is a section of its own whose rows are the server's
 * bookmarks: right after it builds them they go through the extension the same way, and with all
 * of them picked the section draws nothing, its heading included (#653). See MenuRowAnchors.kt.
 *
 * Accounts whose Menu slides in from the side can get the server-drawn Bloks Menu there, which none
 * of the hooks above reach (#184). The server's answer to which Menu goes in the panel goes to the
 * extension, which answers the native one while any Menu switch acts. See MenuPanelAnchors.kt.
 *
 * On some accounts the top of the Menu, the profile card with Create Facebook Page and Your shortcuts
 * under it, is a Bloks view inside the native Menu (#445). Every list the Bloks node classes' child
 * getters return goes to the extension, as Hide profile notes hands them over, and so does every
 * attribute a node's attribute walk hands its visitor, which is how 586's renderer reaches the
 * profile card's lists. With a switch on the extension leaves out Create Facebook Page or Your
 * shortcuts from the list where it sits beside the profile row. See MenuBloks.java.
 *
 * The same lists give the extension your name, and every text layout of more than one line asks it
 * for a paint ([textLayoutObtainPatch]), so with a big font your name at the top of the Menu wraps
 * between its words instead of breaking one (#605). See MenuName.java.
 */
@Suppress("unused")
val hideMenuPromotionsPatch = patch(
    name = "Hide Menu promotions",
    description = "Hides the Upgrades and Also from Meta sections and the Muse card in Facebook's Menu, so the " +
        "Menu has fewer ads for Meta's products. Settings, Help and your shortcuts stay. On by default. Turn it " +
        "off in Hushfacebook settings > Menu. Switches there, off by default, also hide the Meta AI shortcut, the " +
        "Your shortcuts row, the Create Facebook Page row or the whole Help and support section and keep Settings and privacy open, and a list there hides the Menu tiles " +
        "and Help, Settings and Subscriptions rows you pick, such as Gaming or Orders and payments. Others there " +
        "open See more by itself, set how many tiles show before it, and put the tiles you pick first.",
    default = true,
) {
    category("Interface")
    dependsOn(settingsPatch, menuSubpagesPatch, textLayoutObtainPatch, bloksNodeFactsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    executeBytecode {
        val isGroupEnum = { type: String -> classDefByOrNull(type)?.let { isEnumNaming(it, SECTION_NAMES) } == true }

        val native = single(NATIVE_SECTION_KEY, "native Menu group section", ::isNativeSectionChildren)
        val nativeRead = nativeGroupRead(native, isGroupEnum) ?: throw PatchException(
            "$PATCH: ${native.definingClass}->${native.name} doesn't make one call answering the Menu's group enum " +
                "(${SECTION_NAMES.joinToString()}) and keep its answer",
        )
        val server = singleOf(SERVER_POSITIONS.first(), "server Menu group section") { classDef, method ->
            isServerSectionChildren(method) || isOutlinedServerSectionChildren(method, classDef)
        }
        val serverRead = serverGroupRead(server, isGroupEnum) ?: throw PatchException(
            "$PATCH: ${server.definingClass}->${server.name} doesn't read one group field of its own class",
        )
        if (serverRead.type != nativeRead.type) {
            throw PatchException(
                "$PATCH: the native section's group is ${nativeRead.type} and the server section's ${serverRead.type}",
            )
        }

        val rows = rowListHooks(native)
        val nativeMethod = mutableClassDefBy(native.definingClass).findMutableMethodOf(native)
        val fold = foldRead(native, nativeRead)
        if (fold == null) {
            patchLog.warning(
                "$PATCH: ${native.definingClass}->${native.name} doesn't read whether its group is folded once, " +
                    "from a state it casts, before its group. Settings and privacy builds folded as Facebook builds it.",
            )
        } else {
            val start = startRead(native, nativeRead)
            if (start == null) {
                patchLog.warning(
                    "$PATCH: ${native.definingClass}->${native.name} doesn't hand its header whether its group " +
                        "starts open from one flag of its own. A Settings and privacy kept open shows a folded header.",
                )
            } else {
                // Before askAboutFolding, whose code goes in above the seed and would move it.
                keepHeaderOpen(native, nativeMethod, nativeRead, start)
            }
            nativeMethod.askAboutFolding(nativeRead, fold, start)
        }
        nativeMethod.buildNothingWhenHidden(nativeRead, children(native), HIDE_SECTION)
        // On 586 the lists are kept in the static method beside the section that makes the builds.
        val site = rowListSite(native) { classDefByOrNull(it) }
        val siteMethod = if (site === native) nativeMethod else mutableClassDefBy(site.definingClass).findMutableMethodOf(site)
        siteMethod.passRowListsThrough(rows)
        passSubscriptionRowsThrough(isGroupEnum)
        val serverMethod = mutableClassDefBy(server.definingClass).findMutableMethodOf(server)
        val folderAdd = nativeFolderAdd(server, serverRead)
        // 588's Android 9 build checks and adds the folder in the static its server section is outlined into.
        val outlinedAdd = if (folderAdd != null) null else classDefByOrNull(server.definingClass)
            ?.let { outlinedBody(server, it) }?.let { outlinedFolderAdd(server, serverRead, it) }
        if (folderAdd != null) {
            // Before buildNothingWhenHidden, whose code goes in above the add and would move it.
            serverMethod.skipFolderWhenHidden(serverRead, folderAdd)
        } else if (outlinedAdd != null) {
            mutableClassDefBy(server.definingClass).findMutableMethodOf(outlinedAdd.body)
                .skipFolderWhenHidden(GroupRead(-1, outlinedAdd.group, serverRead.type), outlinedAdd.add)
        } else {
            patchLog.warning(
                "$PATCH: ${server.definingClass}->${server.name} doesn't add one bookmarks folder of its own after " +
                    "checking it's there. Hide Your shortcuts leaves a natively drawn Your shortcuts row in the Menu.",
            )
        }
        serverMethod.buildNothingWhenHidden(serverRead, children(server), HIDE_SERVER_SECTION)

        val render = single(NT_DISMISSED_UPDATE, "Menu bookmark render", ::isBookmarkRender)
        val component = mutableClassDefBy(render.definingClass)
        val dismissal = dismissalRead(component, render) ?: throw PatchException(
            "$PATCH: ${render.definingClass}->${render.name} doesn't make one dismissal read before " +
                "\"$NT_DISMISSED_UPDATE\" and compare its answer at once",
        )
        component.findMutableMethodOf(render).askAboutDismissal(dismissal)

        // 585's folder section hands its build to a singleton, so the builder is found through the body it calls.
        val folders = folderSectionBuilders(
            classDefByStrings(FOLDER_SECTION, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        )
        val folder = folders.singleOrNull()
            ?: throw PatchException("$PATCH: expected one Menu bookmarks folder section loading \"$FOLDER_SECTION\", found ${folders.size}")
        val listRead = bookmarkListRead(folder) ?: throw PatchException(
            "$PATCH: ${folder.definingClass}->${folder.name} doesn't read one bookmark list of its own class",
        )
        val countRead = tileCountRead(folder, listRead)
        if (countRead == null) {
            patchLog.warning(
                "$PATCH: ${folder.definingClass}->${folder.name} doesn't read how many tiles show above See more " +
                    "from one int field of its own right before checking it. The Menu shows as many tiles as Facebook picks.",
            )
        }
        mutableClassDefBy(folder.definingClass).findMutableMethodOf(folder).hookFolderSection(listRead, countRead)
        askAboutBloksPanel()
        askAboutBloksMenuPage()
        try {
            askAboutBloksMenuShell()
        } catch (failure: PatchException) {
            patchLog.warning("${failure.message}. An account the server gives the Bloks Menu may still get it in the Menu page.")
        }
        try {
            childGetters(bloksNodes()).forEach { getter ->
                mutableClassDefBy(getter.definingClass).methods.single {
                    it.name == getter.name && isChildGetter(it)
                }.filterChildren(MENU_BLOKS_CHILDREN)
            }
            val walks = bloksNodes().flatMap { node -> mutableClassDefBy(node.type).methods.filter(::visitsAttributes) }
            if (walks.isEmpty()) throw PatchException("no Bloks node class walks its attributes for a visitor")
            walks.forEach { it.passVisitedValues() }
        } catch (failure: PatchException) {
            patchLog.warning("$PATCH: ${failure.message}. Create Facebook Page and a Bloks drawn Your shortcuts stay in the Menu.")
        }
        enableStatus("menuPromotions")
    }
}

/** The one children builder of a class loading [string] that [wanted] takes, outside the extension. */
private fun BytecodePatchContext.single(string: String, what: String, wanted: (Method) -> Boolean): Method {
    val found = classDefByStrings(string, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { classDef -> classDef.methods.filter(wanted) }
    return found.singleOrNull()
        ?: throw PatchException("$PATCH: expected one $what loading \"$string\", found ${found.size}")
}

/**
 * Hands the Subscriptions section's rows to the extension right after the section builds them
 * (#653), or warns and leaves them when the section isn't the one MenuRowAnchors.kt describes.
 */
private fun BytecodePatchContext.passSubscriptionRowsThrough(isGroupEnum: (String) -> Boolean) {
    val builders = classDefByStrings(SUBSCRIPTIONS_SECTION_KEY, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { classDef -> classDef.methods.filter { holdsString(it, SUBSCRIPTIONS_SECTION_KEY) } }
    val builder = builders.singleOrNull()
    val read = builder?.let { subscriptionRowsRead(it, isGroupEnum) }
    if (builder == null || read == null) {
        patchLog.warning(
            "$PATCH: expected one Menu Subscriptions section loading \"$SUBSCRIPTIONS_SECTION_KEY\" that builds its " +
                "rows with one call, found ${builders.size}. Menu tiles to hide doesn't offer the Subscriptions rows.",
        )
        return
    }
    mutableClassDefBy(builder.definingClass).findMutableMethodOf(builder)
        .passListThrough(read.index, read.register, SUBSCRIPTION_ROWS_KEPT)
}

/** [single], with the class beside each method for [wanted] to read. */
private fun BytecodePatchContext.singleOf(string: String, what: String, wanted: (ClassDef, Method) -> Boolean): Method {
    val found = classDefByStrings(string, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { classDef -> classDef.methods.filter { wanted(classDef, it) } }
    return found.singleOrNull()
        ?: throw PatchException("$PATCH: expected one $what loading \"$string\", found ${found.size}")
}

private fun BytecodePatchContext.children(method: Method): ChildrenList = childrenList(method) { call ->
    classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) }
} ?: throw PatchException(
    "$PATCH: ${method.definingClass}->${method.name} doesn't read its children from one list it builds",
)

/**
 * Right after the section puts its group in a register, the group goes to [hook], and a yes hands
 * back a new, empty list of children built the way the section builds its own. A no goes on with
 * the section's own next instruction. The list's field is read through a 4-bit operand, so the
 * one register borrowed is a free local no higher than v15; the group goes through the range form,
 * which names any register.
 */
internal fun MutableMethod.buildNothingWhenHidden(read: GroupRead, list: ChildrenList, hook: String) {
    val index = read.index + 1
    val answer = freeLocalsAt(PATCH, index, 1).single()
    addInstructionsWithLabels(
        index,
        """
            invoke-static/range { v${read.register} .. v${read.register} }, $hook
            move-result v$answer
            if-eqz v$answer, :facebook
            new-instance v$answer, ${list.builder}
            invoke-direct/range { v$answer .. v$answer }, ${list.builder}-><init>()V
            iget-object v$answer, v$answer, ${list.children}
            return-object v$answer
        """.trimIndent(),
        ExternalLabel("facebook", getInstruction(index)),
    )
}

/**
 * Right before the server section checks the bookmarks folder Facebook draws inside it, the group
 * goes to [HIDE_FOLDER], and a yes skips the folder's add the way a missing folder does, so the
 * server's own parts around it still build (#445). The group goes through the range form, which
 * names any register, and the answer into a free local nothing reads where either way lands.
 */
internal fun MutableMethod.skipFolderWhenHidden(read: GroupRead, add: NativeFolderAdd) {
    val answer = freeLocalsAt(PATCH, add.check, 1, targets = listOf(add.skip), highest = 255).single()
    addInstructionsWithLabels(
        add.check,
        """
            invoke-static/range { v${read.register} .. v${read.register} }, $HIDE_FOLDER
            move-result v$answer
            if-nez v$answer, :hidden
        """.trimIndent(),
        ExternalLabel("hidden", getInstruction(add.skip)),
    )
}

/**
 * Right after the native section puts its group in a register, whether the group is folded and the
 * group go to [SECTION_FOLDED], and its answer replaces the one the section read at [fold]. With a
 * [start], the flag the header is seeded from, which says whether the group starts open, goes the
 * same way turned around and comes back turned around again, so the header shows what the rows do.
 * Nothing between the reads and the group writes those registers, which [foldRead] and [startRead]
 * make sure of. The call's operands are 4-bit, so the two registers borrowed are free locals no
 * higher than v15, and the moves name any register.
 */
internal fun MutableMethod.askAboutFolding(read: GroupRead, fold: FoldRead, start: StartRead? = null) {
    val index = read.index + 1
    val (folded, group) = freeLocalsAt(PATCH, index, 2)
    // The start flag says whether the group starts open, so it's turned into a fold for the
    // question and the answer is turned back.
    val header = start?.let {
        """
            xor-int/lit8 v$folded, v${it.register}, 0x1
            invoke-static { v$folded, v$group }, $SECTION_FOLDED
            move-result v$folded
            xor-int/lit8 v$folded, v$folded, 0x1
            move/from16 v${it.register}, v$folded
        """.trimIndent()
    }.orEmpty()
    addInstructions(
        index,
        """
            move/from16 v$folded, v${fold.register}
            move-object/from16 v$group, v${read.register}
            invoke-static { v$folded, v$group }, $SECTION_FOLDED
            move-result v$folded
            move/from16 v${fold.register}, v$folded
        """.trimIndent() + "\n" + header,
    )
}

/**
 * Marks the header the native section makes for a group the extension keeps open, with a
 * [HEADER_FLAG] the patch adds to the header's class (false on every header nothing marks), and has
 * each of the header's reads of whether it's collapsed take a marked header as expanded, so a tap
 * leaves its arrow up and its label on "Section is expanded" (#224 follow-up). When the seed, the
 * header or its reads aren't where they were, the header goes as Facebook draws it and the rest of
 * the patch goes on.
 */
private fun BytecodePatchContext.keepHeaderOpen(native: Method, nativeMethod: MutableMethod, group: GroupRead, start: StartRead) {
    val seed = headerSeed(native, group, start)
    val headerClass = seed?.takeIf { classDefByOrNull(it.headerClass) != null }?.let { mutableClassDefBy(it.headerClass) }
    val reads = headerClass?.let(::headerStateReads)
    if (seed == null || headerClass == null || reads == null || reads.count { it.click } != 1 || reads.all { it.click } ||
        headerClass.fields.any { it.name == HEADER_FLAG }
    ) {
        patchLog.warning(
            "$PATCH: ${native.definingClass}->${native.name} doesn't seed one header whose render and tap handler each " +
                "read its collapsed state once. A tap on a Settings and privacy kept open turns its arrow down.",
        )
        return
    }
    headerClass.instanceFields.add(
        ImmutableField(headerClass.type, HEADER_FLAG, "Z", AccessFlags.PUBLIC.value, null, null, null).toMutable(),
    )
    nativeMethod.seedHeaderFlag(seed)
    reads.forEach { headerClass.findMutableMethodOf(it.method).keepReadOpen(it, headerClass.type) }
}

/**
 * Right after the native section seeds its header, the group goes to [HEADER_KEPT_OPEN] and the
 * answer into the header's [HEADER_FLAG]. The group goes through the range form, which names any
 * register. The store's operands are 4-bit, so the one register borrowed is a free local no higher
 * than v15, and the header's register is already one, the seed's own store naming it.
 */
internal fun MutableMethod.seedHeaderFlag(seed: HeaderSeed) {
    val index = seed.index + 1
    val flag = freeLocalsAt(PATCH, index, 1).single()
    addInstructions(
        index,
        """
            invoke-static/range { v${seed.group} .. v${seed.group} }, $HEADER_KEPT_OPEN
            move-result v$flag
            iput-boolean v$flag, v${seed.header}, ${seed.headerClass}->$HEADER_FLAG:Z
        """.trimIndent(),
    )
}

/**
 * Right before [read]'s stash the header's [HEADER_FLAG] goes into the read's free local, and right
 * after the read a marked header reads as expanded: the render clears the collapsed state it reads,
 * and the tap handler sets it, so the flip it hands on and the label it sets both say expanded.
 * Booleans stay booleans through `and-int`, `or-int` and an `xor-int/lit8` with 1, so the method
 * verifies as before. The code after the read goes in first, so the stash stays where it was found.
 */
internal fun MutableMethod.keepReadOpen(read: HeaderStateRead, headerClass: String) {
    val mark = read.free
    val state = read.register
    val force = if (read.click) {
        "or-int v$state, v$state, v$mark"
    } else {
        """
            xor-int/lit8 v$mark, v$mark, 0x1
            and-int v$state, v$state, v$mark
        """.trimIndent()
    }
    addInstructions(read.read + 1, force)
    addInstructions(read.stash, "iget-boolean v$mark, v${read.header}, $headerClass->$HEADER_FLAG:Z")
}

/**
 * Right after the folder section reads its bookmarks, a list that's there goes through
 * [SHORTCUTS_KEPT], which never answers null for one, and back through ImmutableList.copyOf into
 * the same register. `copyOf` hands an ImmutableList back as it is, so a list the extension left
 * alone is Facebook's own. A missing list goes on to the section's own null check untouched.
 */
internal fun MutableMethod.passBookmarksThroughShortcuts(read: BookmarkListRead) =
    passListThrough(read.index, read.register, SHORTCUTS_KEPT)

/**
 * Hands the folder section's count of tiles above See more to the extension right after [count]
 * reads it, when there's a read, then its list of bookmarks as [passBookmarksThroughShortcuts] does,
 * the later index first so the earlier one still holds. A count read something jumps right past
 * is left alone, with a warning.
 */
internal fun MutableMethod.hookFolderSection(list: BookmarkListRead, count: TileCountRead?) {
    val asked = count != null && run {
        val next = implementation!!.instructions[count.index + 1] as BuilderInstruction
        next.location.labels.isEmpty().also { clear ->
            if (!clear) {
                patchLog.warning(
                    "$PATCH: $definingClass->$name jumps to right after its count of tiles. The Menu shows as many tiles as Facebook picks.",
                )
            }
        }
    }
    if (asked && count!!.index > list.index) askAboutTileCount(count)
    passBookmarksThroughShortcuts(list)
    if (asked && count!!.index < list.index) askAboutTileCount(count)
}

/** Right after [count] reads it, the count of tiles above See more goes through [TILES_SHOWN] into the same register. */
private fun MutableMethod.askAboutTileCount(count: TileCountRead) = addInstructions(
    count.index + 1,
    """
        invoke-static/range { v${count.register} .. v${count.register} }, $TILES_SHOWN
        move-result v${count.register}
    """.trimIndent(),
)

/**
 * Right after the instruction at [at] puts a list in [register], a list that's there goes through
 * [hook] and back through ImmutableList.copyOf into the same register. A missing list goes on to
 * the method's own next instruction untouched.
 */
internal fun MutableMethod.passListThrough(at: Int, register: Int, hook: String) {
    val index = at + 1
    addInstructionsWithLabels(
        index,
        """
            if-eqz v$register, :facebook
            invoke-static/range { v$register .. v$register }, $hook
            move-result-object v$register
            invoke-static/range { v$register .. v$register }, $LIST_COPY_OF
            move-result-object v$register
        """.trimIndent(),
        ExternalLabel("facebook", getInstruction(index)),
    )
}

/**
 * A row list build the native section calls, by its signature, and the extension hook its list goes
 * through. On 584, where the section keeps the list itself, [call] names the field [kept] instead.
 */
internal data class RowListHook(val call: String, val hook: String, val kept: FieldReference? = null)

private fun signature(call: MethodReference) =
    "${call.definingClass}->${call.name}(${call.parameterTypes.joinToString("")})${call.returnType}"

/**
 * The native section's two row list builds, Settings and privacy's then Help and support's, each
 * with its hook, once both are found once on one class and share the one row item MenuRows can
 * read. 584 calls no build: its two kept lists ([keptRowLists]) take the hooks, once the section
 * builds the one row item MenuRows can read. So do those of 586's Android 9 build, kept in the
 * static method beside the section. [classDef] finds a class of the app by type.
 */
internal fun rowListHooks(native: Method, classDef: (String) -> ClassDef?): List<RowListHook> {
    // On 586 a static method beside the section makes the builds or keeps the lists ([rowListSite]).
    val site = rowListSite(native, classDef)
    val builds = rowListBuilds(site)
    if (builds.isEmpty()) {
        val kept = keptRowLists(site) ?: throw PatchException(
            "$PATCH: expected ${site.definingClass}->${site.name} to build one Settings and privacy row list " +
                "or keep it beside the Help and support one, found neither",
        )
        val items = constructedTypes(site).filter { type -> classDef(type)?.let(::isReadableRowItem) == true }
        if (items.size != 1) {
            throw PatchException("$PATCH: ${site.definingClass}->${site.name} builds ${items.size} readable row items, not one")
        }
        return listOf(
            RowListHook(reference(kept.settings), SETTINGS_ROWS_KEPT, kept.settings),
            RowListHook(reference(kept.help), HELP_ROWS_KEPT, kept.help),
        )
    }
    val settings = builds.singleOrNull() ?: throw PatchException(
        "$PATCH: expected ${site.definingClass}->${site.name} to build one Settings and privacy row list, found ${builds.size}",
    )
    val helps = site.implementation!!.instructions
        .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
        .filter { isHelpRowListBuild(it, settings.definingClass) }
        .distinctBy(::signature)
    val help = helps.singleOrNull() ?: throw PatchException(
        "$PATCH: expected ${site.definingClass}->${site.name} to build one Help and support row list, found ${helps.size}",
    )
    val owner = classDef(settings.definingClass)
        ?: throw PatchException("$PATCH: the row list builder ${settings.definingClass} isn't in this build")
    val builders = listOf(settings, help).map { call ->
        owner.methods.singleOrNull { signature(it) == signature(call) && it.implementation != null }
            ?: throw PatchException("$PATCH: ${signature(call)} has no body in this build")
    }
    val items = builders.map(::constructedTypes).reduce { one, other -> one intersect other }
        .filter { type -> classDef(type)?.let(::isReadableRowItem) == true }
    if (items.size != 1) {
        throw PatchException("$PATCH: the Help and Settings row builders share ${items.size} readable row items, not one")
    }
    return listOf(RowListHook(signature(settings), SETTINGS_ROWS_KEPT), RowListHook(signature(help), HELP_ROWS_KEPT))
}

private fun BytecodePatchContext.rowListHooks(native: Method) = rowListHooks(native) { classDefByOrNull(it) }

/**
 * Each of [hooks]' lists, right after the section keeps it, goes through its hook: after the build's
 * call, or on 584 after the one read of the kept list and the one write of a list just built, so the
 * kept list stays Facebook's own. The reads are found on this method as it is now, after the group
 * hook moved its code down, and hooked from the last up so the earlier ones stay where they were found.
 */
internal fun MutableMethod.passRowListsThrough(hooks: List<RowListHook>) {
    hooks.flatMap { hook ->
        val kept = hook.kept
        if (kept != null) {
            val reads = keptListReads(this, kept) ?: throw PatchException(
                "$PATCH: $definingClass->$name has another way into the code after it reads or writes ${hook.call}",
            )
            if (reads.size != 2) {
                throw PatchException("$PATCH: expected $definingClass->$name to read ${hook.call} once and write it once, found ${reads.size}")
            }
            return@flatMap reads.map { it to hook.hook }
        }
        val reads = rowListReads(this) { signature(it) == hook.call }
            ?: throw PatchException("$PATCH: $definingClass->$name doesn't keep the list ${hook.call} hands back")
        val read = reads.singleOrNull()
            ?: throw PatchException("$PATCH: expected $definingClass->$name to call ${hook.call} once, found ${reads.size}")
        listOf(read to hook.hook)
    }.sortedByDescending { it.first.index }.forEach { (read, hook) -> passListThrough(read.index, read.register, hook) }
}

/**
 * Right after the bookmark component reads whether its card was dismissed, the answer and the
 * bookmark go to [MUSE_DISMISSED], and what it says replaces Facebook's answer before the render
 * compares it with the card's state. Both registers fit the non-range call's 4-bit operands, which
 * [dismissalRead] makes sure of.
 */
internal fun MutableMethod.askAboutDismissal(read: DismissalRead) = addInstructions(
    read.index + 1,
    """
        invoke-static { v${read.answer}, v${read.bookmark} }, $MUSE_DISMISSED
        move-result v${read.answer}
    """.trimIndent(),
)
