/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.ads.affiliate.writesRegister
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.util.classDefForEachReferencing
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

private const val REEL_ITEMS = "watch_items"
private const val RESIZED = "hushfacebookReelsResized"
private const val LIST = "Ljava/util/List;"
private const val CONTEXT = "Landroid/content/Context;"

private fun Instruction.ref() = (this as? ReferenceInstruction)?.reference
private fun Method.code() = implementation?.instructions?.toList().orEmpty()

/** The Reels root stores the data and then the literal key on the same list section. */
private fun Method.reelListKeys() = code().windowed(3).mapNotNull { (data, literal, key) ->
    if ((literal.ref() as? StringReference)?.string != REEL_ITEMS ||
        data.opcode != Opcode.IPUT_OBJECT || key.opcode != Opcode.IPUT_OBJECT ||
        (data as TwoRegisterInstruction).registerB != (key as TwoRegisterInstruction).registerB ||
        key.registerA != (literal as OneRegisterInstruction).registerA
    ) return@mapNotNull null
    val rows = data.ref() as FieldReference
    val field = key.ref() as FieldReference
    if (rows.type == LIST && field.type == "Ljava/lang/String;") rows.definingClass to field else null
}

/**
 * #531. A turn changes the root's height. DataDiffSection compares only the list and two flags,
 * then its callback treats the same reel object as unchanged. Check the parent heights at both
 * steps. The bit belongs to this one diff, so concurrent lists never borrow it. Leave the item
 * identity check alone so the player stays on the same reel.
 */
internal fun hookReelPageResize(height: FieldReference, warn: (String) -> Unit) {
    val root = classDefByOrNull(height.definingClass) ?: return warn("no Reels root for $height")
    val section = root.superclass?.let { classDefByOrNull(it) } ?: return warn("no base section for ${root.type}")
    val parent = section.instanceFields.singleOrNull { it.type == section.type && AccessFlags.PUBLIC.isSet(it.accessFlags) }
        ?: return warn("no single section parent in ${section.type}")
    val (type, key) = root.methods.filter { holdsString(it, REEL_ITEMS) }.flatMap { it.reelListKeys() }.distinct()
        .singleOrNull() ?: return warn("no single $REEL_ITEMS list key in ${root.type}")
    val list = mutableClassDefByOrNull(type) ?: return warn("no $REEL_ITEMS list class $type")
    if (list.superclass != section.type || list.methods.none { it.name == "<init>" && holdsString(it, "DataDiffSection") } ||
        root.instanceFields.none { it == height && AccessFlags.PUBLIC.isSet(it.accessFlags) } ||
        section.instanceFields.none { it == key && AccessFlags.PUBLIC.isSet(it.accessFlags) }
    ) return warn("no readable Reels height and key on ${root.type} and $type")

    val same = list.methods.singleOrNull { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Z" &&
            method.parameterTypes.map(Any::toString) == listOf(section.type) &&
            method.code().any { it.ref().toString() == "$LIST->equals(Ljava/lang/Object;)Z" }
    } ?: return warn("no list equality check in $type")
    val diff = list.methods.singleOrNull {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" && it.parameterTypes.size == 4 &&
            it.parameterTypes.slice(1..2).map(Any::toString) == listOf(section.type, section.type)
    } ?: return warn("no list diff in $type")
    val code = diff.code()
    val init = code.withIndex().singleOrNull { (_, instruction) ->
        val call = instruction.ref() as? MethodReference
        instruction.opcode == Opcode.INVOKE_DIRECT && call?.name == "<init>" &&
            call.parameterTypes.map(Any::toString) == listOf(diff.parameterTypes.last().toString(), LIST, LIST)
    } ?: return warn("no single diff callback in $type")
    val old = diff.implementation!!.registerCount - 3
    if (same.implementation!!.registerCount !in 3..16 || old !in 2..14 ||
        code.take(init.index).any { it.opcode != Opcode.CHECK_CAST && (writesRegister(it, old) || writesRegister(it, old + 1)) }
    ) return warn("no usable pair of sections in $type")

    val callbackType = (init.value.ref() as MethodReference).definingClass
    val callback = mutableClassDefByOrNull(callbackType) ?: return warn("no diff callback $callbackType")
    val checks = callback.superclass?.let { mutableClassDefByOrNull(it) } ?: return warn("no base for $callbackType")
    val contents = checks.methods.singleOrNull { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Z" &&
            method.parameterTypes.map(Any::toString) == listOf("I", "I") &&
            method.code().let { body ->
                body.count { it.ref().toString() == "$LIST->get(I)Ljava/lang/Object;" } == 2 &&
                    body.any { it.opcode == Opcode.IF_NE } &&
                    body.any { it.ref().toString() == "Ljava/lang/Object;->equals(Ljava/lang/Object;)Z" }
            }
    } ?: return warn("no content check for $callbackType")
    val cast = contents.code().withIndex().singleOrNull { (_, it) ->
        it.opcode == Opcode.CHECK_CAST && it.ref().toString() == callbackType
    } ?: return warn("no cast to $callbackType in the content check")
    val self = (cast.value as OneRegisterInstruction).registerA
    if (self > 15 || list.methods.any { it.name == RESIZED } || callback.fields.any { it.name == RESIZED }) {
        return warn("cannot mark a Reels resize on $callbackType")
    }
    val local: Int
    val changed: Int
    try {
        local = diff.freeLocalsAt(RESIZED, init.index + 1, 1).single()
        changed = contents.freeLocalsAt(RESIZED, cast.index + 1, 1).single()
    } catch (failure: PatchException) {
        return warn("no free register for a Reels resize: ${failure.message}")
    }

    val gate = resizeGate(type, key, parent, height)
    val flag = ImmutableField(callbackType, RESIZED, "Z", AccessFlags.PUBLIC.value, null, null, null).toMutable()
    list.methods.add(gate)
    // Both views are cached independently, and another patch may already have read either.
    callback.fields.add(flag)
    callback.instanceFields.add(flag)
    same.addInstructions(
        0,
        """
            invoke-static { p0, p1 }, $gate
            move-result v0
            if-eqz v0, :facebook
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("facebook", same.getInstruction(0)),
    )
    diff.addInstructions(
        init.index + 1,
        """
            invoke-static { p2, p3 }, $gate
            move-result v$local
            iput-boolean v$local, v${(init.value as FiveRegisterInstruction).registerC}, $flag
        """,
    )
    contents.addInstructions(
        cast.index + 1,
        """
            iget-boolean v$changed, v$self, $flag
            if-eqz v$changed, :facebook
            const/4 v$changed, 0x0
            return v$changed
        """,
        ExternalLabel("facebook", contents.getInstruction(cast.index + 1)),
    )
    hookReelLayout(height, parent, warn)
}

/** Only the two interned watch_items keys can reach the Reels classes or the extension. */
private fun resizeGate(type: String, key: FieldReference, parent: FieldReference, height: FieldReference) =
    ImmutableMethod(
        type, RESIZED, List(2) { ImmutableMethodParameter(parent.type, null, null) }, "Z",
        AccessFlags.PRIVATE.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(5),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                if-eqz p0, :keep
                if-eqz p1, :keep
                const-string/jumbo v0, "$REEL_ITEMS"
                iget-object v1, p0, $key
                if-ne v0, v1, :keep
                iget-object v1, p1, $key
                if-ne v0, v1, :keep
                iget-object v0, p0, $parent
                iget-object v1, p1, $parent
                instance-of v2, v0, ${height.definingClass}
                if-eqz v2, :keep
                instance-of v2, v1, ${height.definingClass}
                if-eqz v2, :keep
                check-cast v0, ${height.definingClass}
                check-cast v1, ${height.definingClass}
                iget v0, v0, $height
                iget v1, v1, $height
                if-eq v0, v1, :keep
                invoke-static { v0, v1 }, $TAB_BAR_SCROLL_AWAY->refreshReels(II)Z
                move-result v2
                return v2
                :keep
                const/4 v2, 0x0
                return v2
            """,
        )
    }

private const val REEL_EVENT = "updateState:WatchDiscoverRootSection.releasePostChain"
private const val RESIZE_EVENT = 1002
private const val REQUEST = "hushfacebookRequestReelResize"
private const val HOME = "hushfacebookReelSectionHome"
private const val FILLED = "hushfacebookReelListFilled"
private const val PENDING = "hushfacebookPendingReelHeight"
private const val RECYCLER = "Landroidx/recyclerview/widget/RecyclerView;"

/**
 * The maker can sleep until the next swipe. Use the Reels section's own scoped update queue to
 * build children on a turn. Litho copies the state before applying updates, then calls createChildren.
 * Only that new root gets the queued height, so the old and new heights still differ in the diff.
 */
private fun hookReelLayout(height: FieldReference, parent: FieldReference, warn: (String) -> Unit) {
    val root = mutableClassDefByOrNull(height.definingClass) ?: return warn("no Reels root for $height")
    val section = classDefByOrNull(parent.type) ?: return warn("no section for $parent")
    val invalidate = section.methods.singleOrNull { method ->
        AccessFlags.STATIC.isSet(method.accessFlags) && AccessFlags.PUBLIC.isSet(method.accessFlags) &&
            method.returnType == "V" && method.parameterTypes.map(Any::toString) == listOf(section.type) &&
            method.code().any { it.opcode == Opcode.IPUT_BOOLEAN } && method.code().any { it.ref() == parent } &&
            method.code().any { it.opcode == Opcode.INVOKE_STATIC && it.ref() == method }
    } ?: return warn("no recursive section invalidation in ${section.type}")
    val build = root.methods.singleOrNull {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.parameterTypes.size == 1 && holdsString(it, REEL_ITEMS)
    } ?: return warn("no Reels child builder in ${root.type}")
    val context = build.parameterTypes.single().toString()
    val start = build.code()
    if (start.size < 4 || start[0].opcode != Opcode.MOVE_OBJECT_FROM16 || start[1].opcode != Opcode.IGET_OBJECT ||
        start[2].opcode != Opcode.CHECK_CAST || start.none { it.opcode == Opcode.IGET && it.ref() == height }
    ) return warn("no Reels state and height in $build")
    val copy = start[0] as TwoRegisterInstruction
    val self = copy.registerA
    val load = start[1] as TwoRegisterInstruction
    val data = load.registerA
    // The initial copy and state cast leave v0 and v1 free, even with the parameters above v15.
    if (copy.registerB != build.implementation!!.registerCount - 2 || self < 2 || load.registerB != self ||
        data < 2 || data == self || (start[2] as OneRegisterInstruction).registerA != data
    ) return warn("no room for the layout update in $build")
    val state = mutableClassDefByOrNull(start[2].ref().toString()) ?: return warn("no Reels state class in $build")

    val dispatch = root.methods.singleOrNull { holdsString(it, REEL_EVENT) }?.code()
        ?: return warn("no $REEL_EVENT in ${root.type}")
    val label = dispatch.indexOfFirst { (it.ref() as? StringReference)?.string == REEL_EVENT }
    if (label !in 6 until dispatch.lastIndex) return warn("missing Reels update context")
    val scope = dispatch.getOrNull(label - 6)?.ref() as? MethodReference
    val factory = dispatch.getOrNull(label - 1)?.ref() as? MethodReference
    val queue = dispatch.getOrNull(label + 1)?.ref() as? MethodReference
    if (scope?.definingClass != context || scope.returnType != section.type || scope.parameterTypes.isNotEmpty() ||
        dispatch[label - 6].opcode != Opcode.INVOKE_VIRTUAL || dispatch[label + 1].opcode != Opcode.INVOKE_VIRTUAL ||
        (dispatch[label - 6] as FiveRegisterInstruction).registerC != (dispatch[label + 1] as FiveRegisterInstruction).registerC ||
        factory?.name != "<init>" || factory.parameterTypes.map(Any::toString) != listOf("[Ljava/lang/Object;", "I") ||
        queue?.returnType != "V" || queue.parameterTypes.map(Any::toString) != listOf(factory.definingClass, "Ljava/lang/String;")
    ) return warn("no scoped Reels update queue for $REEL_EVENT")
    val apply = state.methods.singleOrNull {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" &&
            it.parameterTypes.map(Any::toString) == listOf(factory.definingClass)
    } ?: return warn("no Reels update handler in ${state.type}")
    val body = apply.code()
    val args = body.getOrNull(0)?.ref() as? FieldReference
    val kind = body.getOrNull(1)?.ref() as? FieldReference
    if (args?.type != "[Ljava/lang/Object;" || kind?.type != "I" || args.definingClass != factory.definingClass ||
        kind.definingClass != factory.definingClass || apply.implementation!!.registerCount !in 4..16 ||
        body.filterIsInstance<SwitchPayload>().singleOrNull()?.switchElements?.none { it.key == RESIZE_EVENT } != true ||
        state.fields.any { it.name == PENDING } || root.methods.any { it.name == REQUEST }
    ) return warn("cannot reserve a Reels layout update in $apply")
    val tree = sectionTree(scope, queue) ?: return warn("no section tree behind $queue")
    val stub = sectionStub(REQUEST_STUB, "Z", "Ljava/lang/Object;", "Ljava/lang/String;", "I")
        ?: return warn("no $REQUEST_STUB stub")
    val homeStub = sectionStub(SECTION_HOME_STUB, "[Ljava/lang/Object;", "Ljava/lang/Object;")
        ?: return warn("no $SECTION_HOME_STUB stub")

    if (!fillSectionContext(context)) {
        warn("no Android context read from $context, reels opened over a tab keep their height as a tablet turns")
    }
    if (!fillPlayerCheck()) {
        warn("no check for Facebook's full-screen player, a reel's page can come out short once a tablet is turned back upright")
    }
    val list = sectionList(root.type, tree.owner)
    val listStub = sectionStub(SECTION_LIST_STUB, "Landroid/view/View;", "Ljava/lang/Object;")
    if (list == null || listStub == null) {
        warn("no list read from ${tree.owner}, a reel can keep its upright page once Facebook's sideways player is closed")
    } else {
        root.addStatic(list)
        listStub.addInstructions(0, "invoke-static { p0 }, $list\nmove-result-object p0\nreturn-object p0")
    }
    val home = sectionHome(root.type, scope, tree)
    root.addStatic(home)
    homeStub.addInstructions(0, "invoke-static { p0 }, $home\nmove-result-object p0\nreturn-object p0")
    val request = resizeRequest(root.type, factory, tree)
    root.addStatic(request)
    val pending = ImmutableField(state.type, PENDING, "I", AccessFlags.PUBLIC.value, null, null, null).toMutable()
    state.fields.add(pending)
    state.instanceFields.add(pending)
    stub.addInstructions(
        0,
        """
            invoke-static/range { p0 .. p2 }, $request
            move-result p2
            return p2
        """,
    )
    apply.addInstructions(
        0,
        """
            iget v0, p1, $kind
            const/16 v1, $RESIZE_EVENT
            if-ne v0, v1, :facebook
            iget-object v0, p1, $args
            const/4 v1, 0x0
            aget-object v0, v0, v1
            check-cast v0, Ljava/lang/Integer;
            invoke-virtual { v0 }, Ljava/lang/Integer;->intValue()I
            move-result v0
            iput v0, p0, $pending
            return-void
        """,
        ExternalLabel("facebook", apply.getInstruction(0)),
    )
    build.addInstructions(
        3,
        """
            move-object/from16 v0, p1
            iget v1, v$data, $pending
            if-lez v1, :bind
            iput v1, v$self, $height
            const/4 v1, 0x0
            iput v1, v$data, $pending
            invoke-static { v$self }, $invalidate
            :bind
            iget v1, v$self, $height
            invoke-static { v0, v1 }, $TAB_BAR_SCROLL_AWAY->bindReelSection(Ljava/lang/Object;I)V
        """,
    )
}

internal const val SECTION_CONTEXT_STUB = "sectionContext"

/**
 * The one Android context [type] or a parent keeps, which is the screen a list is made for, when the
 * extension can read it. The class's own getter answers the application's context instead (591:
 * LX/01To;->A01).
 */
internal fun androidContextOf(type: String): FieldReference? {
    val classes = generateSequence(classDefByOrNull(type)) { made -> made.superclass?.let { classDefByOrNull(it) } }.toList()
    val field = classes.flatMap { it.instanceFields }.singleOrNull { it.type == CONTEXT } ?: return null
    val readable = AccessFlags.PUBLIC.isSet(field.accessFlags) &&
        classes.all { it.type !in listOf(type, field.definingClass) || AccessFlags.PUBLIC.isSet(it.accessFlags) }
    return field.takeIf { readable }
}

/**
 * Reels opened from the feed run in a screen of their own, with the same root section. The context
 * tells its section from the Reels tab's. False, with nothing changed, when it can't be read.
 */
private fun fillSectionContext(type: String): Boolean {
    val field = androidContextOf(type) ?: return false
    val stub = mutableClassDefByOrNull(TAB_BAR_SCROLL_AWAY)?.methods?.singleOrNull {
        it.name == SECTION_CONTEXT_STUB && it.returnType == CONTEXT && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(Any::toString) == listOf("Ljava/lang/Object;")
    } ?: return false
    stub.addInstructions(
        0,
        """
            check-cast p0, $type
            iget-object p0, p0, $field
            return-object p0
        """,
    )
    return true
}

internal const val PLAYER_SHOWS = "isFullScreenVideoPlayerVisible"
internal const val PLAYER_STUB = "fullScreenPlayerShows"

/**
 * How Facebook asks a screen for its full-screen players, by the one name Redex leaves alone there:
 * the static that finds the screen's holder from a context, and the holder's own question. Null
 * unless there's exactly one of each that the extension can call.
 */
internal fun playerCheck(): Pair<MethodReference, MethodReference>? {
    val asks = mutableSetOf<String>()
    var ask: MethodReference? = null
    classDefForEachReferencing(names = listOf(PLAYER_SHOWS)) { owner ->
        owner.methods.flatMap { it.code() }.filter { it.opcode == Opcode.INVOKE_INTERFACE }.forEach { call ->
            val ref = call.ref() as? MethodReference ?: return@forEach
            if (ref.name == PLAYER_SHOWS && ref.returnType == "Z" && ref.parameterTypes.isEmpty() && asks.add(ref.definingClass)) ask = ref
        }
    }
    val shows = ask?.takeIf { asks.size == 1 } ?: return null
    if (classDefByOrNull(shows.definingClass)?.let { AccessFlags.PUBLIC.isSet(it.accessFlags) } != true) return null
    val finders = mutableListOf<MethodReference>()
    classDefForEachReferencing(types = listOf(shows.definingClass)) { owner ->
        if (!AccessFlags.PUBLIC.isSet(owner.accessFlags)) return@classDefForEachReferencing
        owner.methods.filterTo(finders) {
            AccessFlags.STATIC.isSet(it.accessFlags) && AccessFlags.PUBLIC.isSet(it.accessFlags) &&
                it.returnType == shows.definingClass && it.parameterTypes.map(Any::toString) == listOf(CONTEXT)
        }
    }
    return finders.singleOrNull()?.let { it to shows }
}

/**
 * Turned on its side, a tablet gets Facebook's sideways player over the reel (591). The extension
 * asks before it fits any row under it. False, with nothing changed, when it can't.
 */
private fun fillPlayerCheck(): Boolean {
    val (finder, shows) = playerCheck() ?: return false
    val stub = mutableClassDefByOrNull(TAB_BAR_SCROLL_AWAY)?.methods?.singleOrNull {
        it.name == PLAYER_STUB && it.returnType == "Z" && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(Any::toString) == listOf(CONTEXT)
    } ?: return false
    stub.addInstructions(
        0,
        """
            invoke-static { p0 }, $finder
            move-result-object p0
            if-eqz p0, :none
            invoke-interface { p0 }, $shows
            move-result p0
            return p0
        """,
        ExternalLabel("none", stub.getInstruction(0)),
    )
    return true
}

internal const val REQUEST_STUB = "requestReelResize"
internal const val SECTION_HOME_STUB = "sectionHome"
internal const val SECTION_LIST_STUB = "sectionList"

private fun sectionStub(name: String, returns: String, vararg takes: String) =
    mutableClassDefByOrNull(TAB_BAR_SCROLL_AWAY)?.methods?.singleOrNull {
        it.name == name && it.returnType == returns && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(Any::toString) == takes.toList()
    }

private fun MutableClass.addStatic(method: MutableMethod) {
    methods.add(method)
    directMethods.add(method)
}

/** How a section's context finds its tree, the root's key there, and how the tree takes an update. */
private class SectionTree(val find: MethodReference, val key: FieldReference, val update: MethodReference) {
    val owner get() = find.returnType
}

/**
 * What the context's own update queue works with (591: LX/01lC;->A0O): the scoped section, its tree
 * and key, and the call that hands all three to the tree. The tree lives as long as the list, where
 * the context is made anew for each build.
 */
private fun sectionTree(scope: MethodReference, queue: MethodReference): SectionTree? {
    // Every component context has the call, and a section's answers it its own way.
    val code = generateSequence(classDefByOrNull(scope.definingClass)) { made -> made.superclass?.let { classDefByOrNull(it) } }
        .flatMap { it.methods }.firstOrNull { it.name == queue.name && it.returnType == queue.returnType &&
            it.parameterTypes.map(Any::toString) == queue.parameterTypes.map(Any::toString) }?.code() ?: return null
    val calls = code.mapNotNull { it.ref() as? MethodReference }
    val key = code.mapNotNull { it.ref() as? FieldReference }.singleOrNull {
        it.definingClass == scope.returnType && it.type == "Ljava/lang/String;"
    } ?: return null
    val find = calls.singleOrNull { it != scope && it.definingClass == scope.definingClass && it.parameterTypes.isEmpty() } ?: return null
    val update = calls.singleOrNull {
        it.definingClass == find.returnType && it.returnType == "V" && it.parameterTypes.map(Any::toString) ==
            listOf("Ljava/lang/String;", queue.parameterTypes[0].toString(), "Ljava/lang/String;")
    } ?: return null
    return SectionTree(find, key, update).takeIf { calls.size == 3 && scope in calls }
}

private fun ClassDef.openField(wanted: (Field) -> Boolean) = instanceFields.singleOrNull(wanted)
    ?.takeIf { AccessFlags.PUBLIC.isSet(accessFlags) && AccessFlags.PUBLIC.isSet(it.accessFlags) }

/**
 * The list view [type], a section tree, fills right now. The tree tells its rows to a batcher, which
 * passes them on to the target that owns the list's binder, and the binder keeps the view it's
 * mounted in (591: LX/01vm;->A09, LX/01vy;->A05, LX/01vR;->A00, LX/01h5;->A0A).
 */
private fun sectionList(holder: String, type: String): MutableMethod? {
    val tree = classDefByOrNull(type) ?: return null
    fun ClassDef.passesOnTo() = instanceFields.map { it.type }.singleOrNull { it in interfaces }
    val batches = tree.openField { classDefByOrNull(it.type)?.passesOnTo() != null } ?: return null
    val batcher = classDefByOrNull(batches.type) ?: return null
    val target = batcher.passesOnTo() ?: return null
    val passes = batcher.openField { it.type == target } ?: return null
    /** The one view field both of a binder's own mount and unmount write. */
    fun ClassDef.mounted(): Field? {
        val written = methods.filter {
            !AccessFlags.STATIC.isSet(it.accessFlags) && AccessFlags.PUBLIC.isSet(it.accessFlags) && it.returnType == "V" &&
                it.parameterTypes.map(Any::toString) == listOf(RECYCLER)
        }.mapNotNull { method ->
            method.code().filter { it.opcode == Opcode.IPUT_OBJECT }.map { it.ref().toString() }
                .filter { it.startsWith("${this.type}->") && it.endsWith(":$RECYCLER") }.distinct().singleOrNull()
        }
        return if (written.size == 2 && written.distinct().size == 1) openField { it.toString() == written[0] } else null
    }
    val ends = mutableListOf<Pair<Field, Field>>()
    classDefForEachReferencing(types = listOf(target)) { owner ->
        if (target !in owner.interfaces || owner.type == batcher.type) return@classDefForEachReferencing
        val binder = owner.openField { classDefByOrNull(it.type)?.mounted() != null } ?: return@classDefForEachReferencing
        ends += binder to classDefByOrNull(binder.type)!!.mounted()!!
    }
    val (binder, mounted) = ends.singleOrNull() ?: return null
    return ImmutableMethod(
        holder, FILLED, listOf(ImmutableMethodParameter("Ljava/lang/Object;", null, null)), "Landroid/view/View;",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(2),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                instance-of v0, p0, $type
                if-eqz v0, :none
                check-cast p0, $type
                iget-object p0, p0, $batches
                if-eqz p0, :none
                iget-object p0, p0, $passes
                instance-of v0, p0, ${binder.definingClass}
                if-eqz v0, :none
                check-cast p0, ${binder.definingClass}
                iget-object p0, p0, $binder
                if-eqz p0, :none
                iget-object p0, p0, $mounted
                return-object p0
                :none
                const/4 p0, 0x0
                return-object p0
            """,
        )
    }
}

/** The tree and the root's key there, read while the root builds and its scope still holds. */
private fun sectionHome(holder: String, scope: MethodReference, tree: SectionTree) =
    ImmutableMethod(
        holder, HOME, listOf(ImmutableMethodParameter("Ljava/lang/Object;", null, null)), "[Ljava/lang/Object;",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(3),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                instance-of v0, p0, ${scope.definingClass}
                if-eqz v0, :none
                check-cast p0, ${scope.definingClass}
                invoke-virtual { p0 }, $scope
                move-result-object v0
                if-eqz v0, :none
                invoke-virtual { p0 }, ${tree.find}
                move-result-object v1
                if-eqz v1, :none
                iget-object v0, v0, ${tree.key}
                if-eqz v0, :none
                filled-new-array { v1, v0 }, [Ljava/lang/Object;
                move-result-object v0
                return-object v0
                :none
                const/4 v0, 0x0
                return-object v0
            """,
        )
    }

/** Queue the height on the tree itself. It takes no update once Facebook lets go of the list. */
private fun resizeRequest(holder: String, factory: MethodReference, tree: SectionTree) =
    ImmutableMethod(
        holder, REQUEST, listOf("Ljava/lang/Object;", "Ljava/lang/String;", "I").map { ImmutableMethodParameter(it, null, null) },
        "Z", AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(6),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                instance-of v0, p0, ${tree.owner}
                if-eqz v0, :no
                if-eqz p1, :no
                check-cast p0, ${tree.owner}
                invoke-static { p2 }, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
                move-result-object v1
                filled-new-array { v1 }, [Ljava/lang/Object;
                move-result-object v1
                const/16 v2, $RESIZE_EVENT
                new-instance v0, ${factory.definingClass}
                invoke-direct { v0, v1, v2 }, $factory
                const-string v1, "updateState:WatchDiscoverRootSection.hushfacebookResize"
                invoke-virtual { p0, p1, v0, v1 }, ${tree.update}
                const/4 v0, 0x1
                return v0
                :no
                const/4 v0, 0x0
                return v0
            """,
        )
    }
