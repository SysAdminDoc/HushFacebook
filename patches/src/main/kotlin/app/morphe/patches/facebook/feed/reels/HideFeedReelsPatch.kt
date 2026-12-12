/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.fillStoryModelStub
import app.morphe.patches.facebook.feed.hook.feedFilterHookPatch
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.postprompts.findReelsRowHeader
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.shared.FEED_STORY_CATEGORY
import app.morphe.patches.facebook.shared.addNewEdgeToCollection
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.executeBytecode
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/**
 * The story categories Facebook files the feed's rows of reels under, as the extension's
 * `FeedFilter.REELS_CATEGORIES` names them. FeedReelsCategoryTest holds the two lists together.
 */
internal val REELS_CATEGORIES = listOf("FB_SHORTS", "FB_SHORTS_FALLBACK", "END_OF_FEED_REELS")

/**
 * The names an enum's static initializer builds its constants with: GraphQLFeedStoryCategory's,
 * and the showcase story type's.
 */
internal fun categoryNames(category: ClassDef): Set<String> =
    category.methods.filter { it.name == "<clinit>" }.flatMap { method ->
        method.implementation?.instructions?.mapNotNull {
            ((it as? ReferenceInstruction)?.reference as? StringReference)?.string
        } ?: emptyList()
    }.toSet()

/** The extension class that reads a showcase unit's story type, and its accessor this patch fills in. */
internal const val SHOWCASE_TYPE = "$EXTENSION_PACKAGE/feed/ShowcaseType;"
internal const val STORY_TYPE_STUB = "storyType"

/** The extension's switch for the pre-EOF injector's own Reels row. */
internal const val HIDE_PRE_EOF_REELS = "$EXTENSION_PACKAGE/feed/FeedFilter;->hidePreEofReels()Z"

/** The extension's hooks for the title over a row of reels in the feed (#706). */
internal const val REELS_ROW_TITLE = "$EXTENSION_PACKAGE/feed/FeedFilter;->reelsRowTitle(Ljava/lang/String;)Ljava/lang/String;"
internal const val REELS_ROW_ICON = "$EXTENSION_PACKAGE/feed/FeedFilter;->reelsRowIcon(Ljava/lang/Object;)Ljava/lang/Object;"

/**
 * Removes the feed's rows of reels: the "Reels" carousels between posts, and the reels Facebook
 * adds where the feed you follow ends.
 *
 * Each row is a feed edge of its own, filed under a reels story category (a debug log of every
 * edge on a signed-in 580 showed `FB_SHORTS` and `END_OF_FEED_REELS`, both ShowcaseFeedUnit), so
 * the rule lives in the shared feed guard with the others, and `addNewEdgeToCollection` still
 * carries one Hushfacebook guard. The rule matches the categories by name, so the patch holds the
 * build to all of them: a Facebook that renamed one would otherwise leave the switch hiding nothing
 * without a word. A reel a friend posts is an ordinary post and stays. In the default selection
 * with its switch off, like the Stories tray.
 *
 * Two more ways a row of reels reaches the feed are covered here. A showcase row filed under
 * another category is told apart by its story type, which the unit's renamed accessor reads, so
 * the patch fills the extension's stub with it (see Fingerprints.kt for the evidence it's held to).
 * And the pre-EOF injector builds a Reels row of its own and adds it at the tail of the feed
 * without passing `addNewEdgeToCollection`, so it gets a hook of its own at its first instruction:
 * ask the extension, and return before building anything when told to. The patch checks that
 * those two are the only callers of the tail adder, so no third way in goes unseen.
 *
 * The "Reels" title over the rows that stay has a switch of its own ([hideReelsRowTitle], #706). A
 * build whose header it can't read keeps the title and the rest of the patch, with a warning.
 */
@Suppress("unused")
val hideFeedReelsPatch = patch(
    name = "Hide Reels in the feed",
    description = "Removes the rows of reels between posts and the reels Facebook adds where your feed ends, so " +
        "the feed sticks to posts. A reel a friend posts stays. Another switch keeps the rows and takes the Reels " +
        "title off them. Both start off. Turn them on in Hushfacebook settings > News feed.",
) {
    category("Reels")
    dependsOn(settingsPatch)
    dependsOn(feedFilterHookPatch)
    compatibleWith(*AppCompatibilities.facebook())

    executeBytecode {
        val names = categoryNames(classDefBy(FEED_STORY_CATEGORY))
        val missing = REELS_CATEGORIES.filterNot(names::contains)
        if (missing.isNotEmpty()) {
            throw PatchException(
                "GraphQLFeedStoryCategory has no ${missing.joinToString()}, so the feed's reels rows can't be told apart",
            )
        }
        val validators = classDefByStrings(FB_SHORTS_IFU_VALIDATOR, StringComparisonType.EQUALS)
            .flatMap { methodsHolding(it, FB_SHORTS_IFU_VALIDATOR) }
            .filter { it.name == "getName" && it.returnType == "Ljava/lang/String;" && it.parameterTypes.isEmpty() }
        if (validators.isEmpty()) {
            throw PatchException("No validator names itself \"$FB_SHORTS_IFU_VALIDATOR\" any more")
        }

        val accessor = showcaseStoryTypeAccessor()
        val injector = preEofInjector()

        fillStoryModelStub(SHOWCASE_TYPE, STORY_TYPE_STUB, accessor)
        mutableClassDefBy(injector.definingClass).methods.single {
            it.name == injector.name && it.returnType == "V" && it.parameterTypes.isEmpty()
        }.skipWhenPreEofReelsHidden()
        // #706: the "Reels" title over the rows that stay has a switch of its own.
        try {
            hideReelsRowTitle()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so the Reels title over a row of reels in the feed stays.")
        }
        enableStatus("feedReels")
    }
}

/**
 * The showcase unit's story type accessor, held to the evidence the rule rests on: exactly one class
 * answers the showcase type name, it declares exactly one story type accessor, the enum it answers
 * builds every reels story type, and the renderer reads the row's type through it.
 */
private fun BytecodePatchContext.showcaseStoryTypeAccessor(): Method {
    val units = unitClassesNamed(classDefByStrings(SHOWCASE_FEED_UNIT, StringComparisonType.EQUALS), SHOWCASE_FEED_UNIT)
    val unit = units.singleOrNull() ?: throw PatchException(
        "Expected one feed unit class answering getTypeName() with \"$SHOWCASE_FEED_UNIT\", found " +
            units.joinToString { it.type }.ifEmpty { "none" },
    )
    if (!AccessFlags.PUBLIC.isSet(unit.accessFlags)) {
        throw PatchException("${unit.type}, the $SHOWCASE_FEED_UNIT class, isn't public, so the extension can't call it")
    }
    val accessors = showcaseStoryTypeAccessors(unit)
    val accessor = accessors.singleOrNull() ?: throw PatchException(
        "${unit.type} has ${accessors.size} accessors of $SHOWCASE_STORY_TYPE_FIELD, expected one: " +
            accessors.joinToString { it.name },
    )
    val storyType = classDefByOrNull(accessor.returnType)
        ?: throw PatchException("The $SHOWCASE_STORY_TYPE_FIELD accessor answers ${accessor.returnType}, which isn't in this APK")
    val typesMissing = REELS_SHOWCASE_TYPES.filterNot(categoryNames(storyType)::contains)
    if (typesMissing.isNotEmpty()) {
        throw PatchException("The showcase story type has no ${typesMissing.joinToString()}, so its rows of reels can't be told apart")
    }
    val renderers = classDefByStrings(SHOWCASE_NOT_HANDLED, StringComparisonType.EQUALS)
        .flatMap { methodsHolding(it, SHOWCASE_NOT_HANDLED) }
    // 585 reads the type in the renderer's caller and hands the enum over, so a renderer that takes
    // the accessor's enum is held to its callers reading it (rendersByStoryType).
    val takers = renderers.filter { renderer -> renderer.parameterTypes.any { it.toString() == accessor.returnType } }
    val handers = mutableListOf<Method>()
    if (takers.isNotEmpty()) {
        classDefForEachReferencing(types = takers.map { it.definingClass }.distinct()) { classDef ->
            classDef.methods.filterTo(handers) { method -> takers.any { callsMethod(method, it) } }
        }
    }
    if (renderers.none { renderer -> rendersByStoryType(renderer, accessor, handers.filter { callsMethod(it, renderer) }) }) {
        throw PatchException(
            "The showcase renderer (${renderers.size} method(s) holding its complaint) no longer reads the story type " +
                "through ${unit.type}->${accessor.name}()",
        )
    }
    return accessor
}

/**
 * The pre-EOF injector, held to the evidence its hook rests on: exactly one method has its kept
 * name, it holds the adapter's name and calls the feed's tail adder, and the only other caller of
 * the tail adder is `addNewEdgeToCollection`, which the feed guard covers, or from 583 on the body
 * it only wraps (a static method on 583, a private instance one on 585).
 */
private fun BytecodePatchContext.preEofInjector(): Method {
    val adders = classDefByStrings(ADD_ELEMENT_AT_TAIL, StringComparisonType.EQUALS).flatMap(::tailAdders)
    val adder = adders.singleOrNull() ?: throw PatchException(
        "Expected one (GraphQLFeedUnitEdge)Z method holding \"$ADD_ELEMENT_AT_TAIL\", found ${adders.size}",
    )

    // The injectors by name, which reads no code, then every caller of the adder, which names its class.
    val injectors = mutableListOf<Method>()
    val callers = mutableListOf<Method>()
    classDefForEach { classDef -> classDef.methods.filterTo(injectors, ::isPreEofInjector) }
    classDefForEachReferencing(types = listOf(adder.definingClass)) { classDef ->
        classDef.methods.filterTo(callers) { callsMethod(it, adder) }
    }
    val injector = injectors.singleOrNull() ?: throw PatchException(
        "Expected one $PRE_EOF_INJECTOR_PREFIX*()V method, found " +
            injectors.joinToString { "${it.definingClass}->${it.name}" }.ifEmpty { "none" },
    )
    if (!holdsString(injector, PRE_EOF_ADAPTER)) {
        throw PatchException("${injector.definingClass}->${injector.name} no longer holds \"$PRE_EOF_ADAPTER\"")
    }
    if (!callsMethod(injector, adder)) {
        throw PatchException("${injector.definingClass}->${injector.name} no longer adds its row with the feed's tail adder")
    }
    // The funnel, or the body it only wraps: a static method on 583, a private instance one on 585
    // that the batch add calls too, so the funnel by name no longer calls the adder itself.
    val funnel = addNewEdgeToCollection()
    val bodies = funnelHandOffs(funnel, classDefBy(funnel.definingClass)).map(::signatureOf)
    tailCallerProblem(callers, injector) { signatureOf(it) in bodies }?.let { throw PatchException(it) }
    return injector
}

/**
 * Returns from the pre-EOF injector before it builds anything when the extension says the row is
 * hidden. At the first instruction no local holds anything, so v0 is free, and the method is void.
 */
private fun MutableMethod.skipWhenPreEofReelsHidden() {
    requireLocals("Hide Reels in the feed", 1)
    addInstructionsWithLabels(
        0,
        """
            invoke-static { }, $HIDE_PRE_EOF_REELS
            move-result v0
            if-eqz v0, :keep
            return-void
        """,
        ExternalLabel("keep", getInstruction(0)),
    )
}

/*
 * The "Reels" title over a row of reels in the feed (#706). Read from 589 (arm64), 2026-12-09; the
 * obfuscated names are for reviewers only.
 *
 * - The row's header is the class Hide post prompts finds for the row's X (589 `LX/06Hy`, 590
 *   `LX/06Mw`), through the main component that builds it. Its render reads the title off the showcase
 *   model it was built with (589 `LX/05su;->A03`, the one String it reads off a constructor parameter's
 *   type), makes it the row's accessibility label, and checks it isn't null.
 * - A server flag then picks one of two layouts. The newer one hands the title to a title slot
 *   (589 `LX/05ur`, 590 `LX/061m`, built (icon, *, title, Z)) beside an icon, a static enum value read
 *   right before. The slot's renderer (589 `LX/05uv;->A09`, 590 `LX/061q;->A09`) draws the icon only
 *   when it isn't null. The older one builds an icon (`LX/08Ti`, whose built `LX/08Th` goes into the
 *   row only when it isn't null) and a text with the title.
 * - The title goes through the extension right after the null check, so either layout gets the empty
 *   one and the accessibility label keeps "Reels". The older layout's icon goes through it as it's
 *   read, and a null skips Facebook's own add. The newer layout's icon goes through it right before
 *   the slot is made, cast back to the icon type, and a null leaves the slot without one.
 */

/**
 * Where the Reels row's header reads its title ([title], hooked before [hookAt]), the older layout's
 * icon read ([icon]) that a null check and an add follow, and the newer layout's slot construction
 * ([slot], the invoke-direct whose first argument after the slot is the icon) when the render has them.
 */
internal class ReelsRowTitle(val render: Method, val title: Int, val hookAt: Int, val icon: Int?, val slot: Int? = null)

/** The Reels row header's title and icon reads. Changes nothing. */
internal fun BytecodePatchContext.findReelsRowTitle(): ReelsRowTitle {
    val header = findReelsRowHeader()
    val models = header.methods.filter { it.name == "<init>" }
        .flatMap { init -> init.parameterTypes.map(CharSequence::toString) }.toSet()
    val reads = header.methods.flatMap { method ->
        method.implementation?.instructions?.toList().orEmpty().withIndex().filter { (_, instruction) ->
            instruction.opcode == Opcode.IGET_OBJECT &&
                ((instruction as ReferenceInstruction).reference as FieldReference).let {
                    it.type == "Ljava/lang/String;" && it.definingClass in models
                }
        }.map { method to it.index }
    }
    val (render, title) = reads.singleOrNull()
        ?: throw PatchException("expected ${header.type} to read one String off its model, found ${reads.size}")
    val code = render.implementation!!.instructions.toList()
    val register = (code[title] as TwoRegisterInstruction).registerA
    // Kotlin's null check, an (Object)V static call on the title alone, comes a few instructions on.
    val check = (title + 1..minOf(title + 4, code.size - 1)).firstOrNull { index ->
        val instruction = code[index]
        instruction.opcode == Opcode.INVOKE_STATIC && (instruction as FiveRegisterInstruction).registerCount == 1 &&
            instruction.registerC == register &&
            ((instruction as ReferenceInstruction).reference as MethodReference).let {
                it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")
            }
    }
    val hookAt = (check ?: title) + 1
    if ((title + 1 until hookAt).any { code[it].opcode.setsRegister() && (code[it] as OneRegisterInstruction).registerA == register }) {
        throw PatchException("${header.type} writes over its title before checking it")
    }
    if (landsOn(render, hookAt)) throw PatchException("${header.type} branches onto the instruction after its title check")
    val icons = code.indices.filter { index ->
        index + 2 < code.size && code[index].opcode == Opcode.IGET_OBJECT &&
            (code[index] as TwoRegisterInstruction).registerA.let { icon ->
                code[index + 1].opcode == Opcode.IF_EQZ && (code[index + 1] as OneRegisterInstruction).registerA == icon &&
                    code[index + 2].opcode == Opcode.INVOKE_VIRTUAL &&
                    ((code[index + 2] as ReferenceInstruction).reference as MethodReference).name == "add" &&
                    (code[index + 2] as FiveRegisterInstruction).let { it.registerCount == 2 && it.registerD == icon }
            }
    }
    if (icons.size > 1) throw PatchException("${header.type} adds ${icons.size} checked reads to its row, expected one icon")
    val icon = icons.singleOrNull()
    if (icon != null && landsOn(render, icon + 1)) throw PatchException("${header.type} branches onto its icon's null check")
    return ReelsRowTitle(render, title, hookAt, icon, findTitleSlot(header.type, render, code, register))
}

/**
 * The newer layout's title slot in [render]: the one invoke-direct of a constructor taking (icon,
 * *, String, Z) that is handed the title's [register], right after its new-instance, with the icon
 * in a register nothing reads after the slot is made. Null when the render has no such slot.
 */
private fun findTitleSlot(header: String, render: Method, code: List<Instruction>, register: Int): Int? {
    val slots = code.indices.filter { index ->
        val call = code[index]
        call.opcode == Opcode.INVOKE_DIRECT && (call as FiveRegisterInstruction).registerCount == 5 &&
            call.registerF == register &&
            ((call as ReferenceInstruction).reference as MethodReference).let { ctor ->
                val types = ctor.parameterTypes.map(CharSequence::toString)
                ctor.name == "<init>" && types.size == 4 && types[0].startsWith("L") &&
                    types[2] == "Ljava/lang/String;" && types[3] == "Z"
            }
    }
    if (slots.size > 1) throw PatchException("$header hands its title to ${slots.size} slots, expected one")
    val slot = slots.singleOrNull() ?: return null
    val call = code[slot] as FiveRegisterInstruction
    val made = code.getOrNull(slot - 1)
    if (made?.opcode != Opcode.NEW_INSTANCE || (made as OneRegisterInstruction).registerA != call.registerC) {
        throw PatchException("$header's title slot isn't made right before it's built")
    }
    if (call.registerD == call.registerC) throw PatchException("$header's title slot is built on its own icon register")
    if (landsOn(render, slot - 1)) throw PatchException("$header branches onto its title slot")
    if (call.registerD in RegisterLiveness.of(render).liveInto(slot + 1)) {
        throw PatchException("$header reads its title slot's icon again after the slot")
    }
    return slot
}

/** Whether anything but the instruction before [at] in [method] can go on to it: a branch, a switch arm or a handler. */
private fun landsOn(method: Method, at: Int): Boolean {
    val flow = ControlFlow.of(method)
    return flow.normal.indices.any { from -> from != at - 1 && at in flow.normal[from] } ||
        flow.exceptional.any { at in it }
}

/**
 * Sends the Reels row header's title, and either layout's icon, through the extension (#706), the
 * later index first so the earlier ones still hold. The newer layout's icon is cast back to the
 * slot's icon type, since the extension hands back an Object.
 */
internal fun BytecodePatchContext.hideReelsRowTitle() {
    val row = findReelsRowTitle()
    val render = mutableClassDefBy(row.render.definingClass).findMutableMethodOf(row.render)
    val hooks = mutableListOf(row.hookAt to Triple(render.getInstruction<TwoRegisterInstruction>(row.title).registerA, REELS_ROW_TITLE, null as String?))
    row.icon?.let { at -> hooks += at + 1 to Triple(render.getInstruction<TwoRegisterInstruction>(at).registerA, REELS_ROW_ICON, null) }
    row.slot?.let { at ->
        val call = render.getInstruction<FiveRegisterInstruction>(at)
        val iconType = (render.getInstruction<ReferenceInstruction>(at).reference as MethodReference).parameterTypes[0].toString()
        hooks += at - 1 to Triple(call.registerD, REELS_ROW_ICON, iconType)
    }
    for ((at, hook) in hooks.sortedByDescending { it.first }) {
        val (register, method, cast) = hook
        render.addInstructions(
            at,
            """
                invoke-static/range { v$register .. v$register }, $method
                move-result-object v$register
            """ + (cast?.let { "\ncheck-cast v$register, $it" } ?: ""),
        )
    }
}
