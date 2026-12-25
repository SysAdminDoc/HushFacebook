/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.words.searchPostBuilders
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.layout.theme.INLINE_REACTIONS
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.reels.watchhistory.callRegisters
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.findMutableMethodOf
import app.morphe.util.namedRegisters
import app.morphe.util.readOnly
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * The reaction preview under a post (#158). Read from 583, 2026-10-18, arm64 and armv7; the
 * obfuscated names here are for reviewers, the code never writes one down.
 *
 * Two drawers paint it, and both are made to return before painting while the switch is on. The
 * views keep their size and their click handlers, so a tap where the preview was still works.
 * - The stacked reaction faces at the end of the button row: the Litho component Facebook names
 *   FDSInlineReactions (arm64 LX/3Ec;) has one static factory that returns a Drawable subclass (arm64
 *   LX/3Ed;, the facepile), whose draw(Canvas) paints each face and the ring between them.
 * - The bling bar's reaction icons and count line: PillsBlingBarView, a view whose class name Facebook
 *   keeps. Its onDraw(Canvas) paints the segments and nothing else, as the background is View.draw's.
 * The button numbers are not here (they are the count builder's, PostCounts.kt).
 */

internal const val PILLS_BLING_BAR = "Lcom/facebook/feedback/reactions/ui/PillsBlingBarView;"
internal const val DRAWABLE = "Landroid/graphics/drawable/Drawable;"
internal const val CANVAS = "Landroid/graphics/Canvas;"
internal const val HIDE_REACTION_PREVIEW = "$POST_PROMPTS->hideReactionPreview()Z"

/** Whether [method] is `draw(Canvas)` or `onDraw(Canvas)` returning void. */
internal fun isDrawMethod(method: Method, name: String): Boolean =
    method.name == name && method.returnType == "V" && method.parameterTypes.map(CharSequence::toString) == listOf(CANVAS) &&
        method.implementation != null

/**
 * The types [component]'s static methods return that [isDrawable] accepts: the facepile its factory
 * builds.
 */
internal fun facepileTypes(component: ClassDef, isDrawable: (String) -> Boolean): List<String> =
    component.methods.filter { AccessFlags.STATIC.isSet(it.accessFlags) }
        .map { it.returnType }.filter(isDrawable).distinct()

/**
 * Asks the extension first thing and returns before anything is painted when it says so. At the
 * first instruction no local holds anything yet, so v0 is free there.
 */
internal fun MutableMethod.skipDrawWhen(ask: String) {
    requireLocals(PATCH, 1)
    addInstructions(
        0,
        """
            $ask
            move-result v0
            if-eqz v0, :facebooks_draw
            return-void
        """,
        ExternalLabel("facebooks_draw", getInstruction(0)),
    )
}

/**
 * Finds the facepile through FDSInlineReactions and the bling bar by its kept class name, and has
 * each draw method return early while the switch is on. Refuses unless each step finds one.
 */
internal fun hideReactionPreview() {
    val components = classDefByStrings(INLINE_REACTIONS, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val component = components.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one component named $INLINE_REACTIONS, found ${components.size}",
    )
    val faces = facepileTypes(component) { type ->
        classDefByOrNull(type)?.let { it.superclass == DRAWABLE && it.methods.any { m -> isDrawMethod(m, "draw") } } == true
    }
    val facepile = faces.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one Drawable built by ${component.type}'s static factory, found ${faces.size}",
    )
    val bar = classDefByOrNull(PILLS_BLING_BAR) ?: throw PatchException("$PATCH: $PILLS_BLING_BAR isn't in this build")
    val barDraws = bar.methods.filter { isDrawMethod(it, "onDraw") }
    if (barDraws.size != 1) throw PatchException("$PATCH: expected one onDraw(Canvas) in ${bar.type}, found ${barDraws.size}")

    val factories = component.methods.filter { AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == facepile }
    val factory = factories.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one static method on ${component.type} returning $facepile, found ${factories.size}",
    )

    // Comments draw the same facepile, so it learns which surface it was built for before it can be asked.
    tagCommentFaces(component, classDefBy(facepile), factory)
    // The count beside a comment's faces asks with the same flag (#483).
    hideCommentCounts(component)
    mutableClassDefBy(facepile).methods.single { isDrawMethod(it, "draw") }.skipDrawWhen(facepileAsk(facepile))
    mutableClassDefBy(bar.type).methods.single { isDrawMethod(it, "onDraw") }
        .skipDrawWhen("invoke-static { }, $HIDE_REACTION_PREVIEW")
}

/*
 * The count beside the faces (#158). Read from 584 arm64, 2026-10-23. The one method naming
 * "feedback_header_button_container" (arm64 LX/Bdb;->render, the reactions summary at the start of
 * the button row) builds the summary's text component from two Strings, the text and what TalkBack
 * reads (arm64 LX/Bde;). Facebook's inline layout hands it String.valueOf(the count), the other
 * layout "Name and 55 others". Neither drawer above reaches it, and neither does Hide counts on
 * posts, whose builder only the buttons call (PostCounts.kt).
 */

internal const val FEEDBACK_HEADER = "feedback_header_button_container"
internal const val REACTION_COUNT = "$POST_PROMPTS->reactionCount(Ljava/lang/String;)Ljava/lang/String;"
private const val STRING = "Ljava/lang/String;"

/**
 * The index of the one constructor call in [render] that takes two Strings, the summary's text and
 * its description, or null unless there is exactly one. Null too unless the object it builds was
 * made by the instruction right before it and nothing reads the text's register after it, so the
 * extension's answer reaches that component and nothing else.
 */
internal fun reactionCountCall(render: Method): Int? {
    val code = render.implementation?.instructions?.toList() ?: return null
    val call = code.indices.filter { index ->
        val call = code[index]
        (call.opcode == Opcode.INVOKE_DIRECT || call.opcode == Opcode.INVOKE_DIRECT_RANGE) &&
            ((call as ReferenceInstruction).reference as? MethodReference)?.let {
                it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == listOf(STRING, STRING)
            } == true
    }.singleOrNull() ?: return null
    val made = code.getOrNull(call - 1)
    val type = ((code[call] as ReferenceInstruction).reference as MethodReference).definingClass
    if (made?.opcode != Opcode.NEW_INSTANCE || (made as ReferenceInstruction).reference.toString() != type) return null
    val text = code[call].callRegisters()[1]
    if (call + 1 < code.size && text in RegisterLiveness.of(render).liveInto(call + 1)) return null
    return call
}

/**
 * Hands the summary's text to the extension right before its component is built and keeps the
 * answer in the same register. The description, so what TalkBack reads, stays Facebook's.
 */
internal fun MutableMethod.askAboutCountAt(call: Int) {
    val text = getInstruction(call).callRegisters()[1]
    addInstructions(
        call,
        """
            invoke-static/range { v$text .. v$text }, $REACTION_COUNT
            move-result-object v$text
        """,
    )
}

/** Finds the summary's text component and has its text asked about. Refuses unless each step finds one. */
internal fun hideReactionCount() {
    val holders = classDefByStrings(FEEDBACK_HEADER, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val renders = holders.flatMap { methodsHolding(it, FEEDBACK_HEADER) }
    val render = renders.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one method naming $FEEDBACK_HEADER, found ${renders.size}",
    )
    val call = reactionCountCall(render) ?: throw PatchException(
        "$PATCH: ${render.definingClass}->${render.name} doesn't build exactly one component from two Strings " +
            "right after making it, with the text read nowhere after",
    )
    mutableClassDefBy(render.definingClass).findMutableMethodOf(render).askAboutCountAt(call)
}

/*
 * The bling bar Facebook draws with FDS (#483), built in the render lambda that holds
 * [FDS_BLING_BAR] (589 LX/04tu;->invoke, made by BlingBarComponent's render). For each of its two
 * layouts it builds the reaction count element (589 LX/04u3;) from the faces, an Integer, the
 * count's text ("15"), what TalkBack reads and an int. The faces are the facepile
 * [hideReactionPreview] keeps from drawing, so with the post switch on the bar showed an empty space
 * and then the count. The comment, share and view counts are other elements with constructors of
 * their own.
 */
internal const val FDS_BLING_BAR = "BlingBarComponent.render:create_fds_bling_bar"
internal const val BLING_BAR_COUNT = "$POST_PROMPTS->blingBarCount(Ljava/lang/String;)Ljava/lang/String;"

/** A reaction count element's constructor: the faces, an Integer, the count's text, its description and an int. */
private fun isCountElement(reference: MethodReference?): Boolean {
    if (reference == null || reference.name != "<init>" || reference.returnType != "V") return false
    val types = reference.parameterTypes.map(CharSequence::toString)
    return types.size == 5 && types[0].startsWith("L") && !types[0].startsWith("Ljava/") &&
        types.drop(1) == listOf("Ljava/lang/Integer;", STRING, STRING, "I")
}

/**
 * The index of each reaction count element [render] builds, a ranged call to a constructor
 * [isCountElement] takes. Empty unless each one is reached only from the instruction before it and
 * its text's register is read nowhere after it, so the extension's answer reaches that element and
 * nothing else.
 */
internal fun blingBarCountCalls(render: Method): List<Int> {
    val code = render.implementation?.instructions?.toList() ?: return emptyList()
    val calls = code.indices.filter { index ->
        code[index].opcode == Opcode.INVOKE_DIRECT_RANGE &&
            isCountElement((code[index] as ReferenceInstruction).reference as? MethodReference)
    }
    if (calls.isEmpty()) return emptyList()
    val flow = ControlFlow.of(render)
    val liveness = RegisterLiveness.of(render)
    for (call in calls) {
        if (code.indices.any { it != call - 1 && (call in flow.normal[it] || call in flow.exceptional[it]) }) return emptyList()
        val text = code[call].callRegisters()[3]
        if (call + 1 < code.size && text in liveness.liveInto(call + 1)) return emptyList()
    }
    return calls
}

/** Hands a reaction count element's text to the extension right before it's built, the answer in the same register. */
internal fun MutableMethod.askAboutBlingBarCountAt(call: Int) {
    val text = getInstruction(call).callRegisters()[3]
    addInstructions(
        call,
        """
            invoke-static/range { v$text .. v$text }, $BLING_BAR_COUNT
            move-result-object v$text
        """,
    )
}

/** Finds the FDS bling bar's reaction count elements and has each one's text asked about. Refuses unless it finds them. */
internal fun hideBlingBarCount() {
    val holders = classDefByStrings(FDS_BLING_BAR, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val renders = holders.flatMap { methodsHolding(it, FDS_BLING_BAR) }
    val render = renders.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one method naming $FDS_BLING_BAR, found ${renders.size}",
    )
    val calls = blingBarCountCalls(render).ifEmpty {
        throw PatchException(
            "$PATCH: ${render.definingClass}->${render.name} builds no reaction count element whose text can be asked about",
        )
    }
    val method = mutableClassDefBy(render.definingClass).findMutableMethodOf(render)
    calls.asReversed().forEach { method.askAboutBlingBarCountAt(it) }
}

/*
 * The reaction count on a post card in search results (#778). Read from 591 and 589 arm64,
 * 2026-12-25. Search's post cards, in All and Posts, aren't drawn by the feed's story, so nothing
 * above reaches them. The static builder each card hands its post to (searchPostBuilders: 591
 * LX/0EWG;->A01, 589 LX/0D1R;->A00) reads the one item the card shows under the post off an object
 * with two Strings on one interface: the item's text, the count (591 0H1K's Eul, 589 0DrE's EnZ),
 * and its icon's name (EVe, EP3), which the FDS icon enum's valueOf turns into the icon, the
 * thumbs-up LIKE on the reporter's cards. The card leaves the item out, icon and count together,
 * when its text is null, as on a post that has none (591 LX/0EZt's render, in both its layouts).
 */
internal const val SEARCH_REACTION_COUNT = "$POST_PROMPTS->searchReactionCount(Ljava/lang/String;)Ljava/lang/String;"

/** Whether [reference] has an enum's valueOf shape: one String in, its own class out. */
private fun isEnumValueOf(reference: MethodReference) =
    reference.name == "valueOf" && reference.returnType == reference.definingClass &&
        reference.parameterTypes.map(CharSequence::toString) == listOf(STRING)

/** The interface call at [index] of [code] when it takes no arguments and answers a String, or null. */
private fun stringGetterAt(code: List<Instruction>, index: Int): MethodReference? {
    val call = code.getOrNull(index) ?: return null
    if (call.opcode != Opcode.INVOKE_INTERFACE && call.opcode != Opcode.INVOKE_INTERFACE_RANGE) return null
    val reference = (call as ReferenceInstruction).reference as? MethodReference ?: return null
    return reference.takeIf { it.parameterTypes.isEmpty() && it.returnType == STRING }
}

/**
 * The index of the move-result-object that takes the text of the item under a search post's card in
 * [builder], or null unless there is exactly one. The icon's name reaches an enum's valueOf from a
 * String getter with no arguments, taken by the move-result-object right after it (a null moved in
 * on the way past a post without the item is let be), and the text is the one other String getter
 * with no arguments on that getter's interface, its answer taken the same way.
 */
internal fun searchCountTextResult(builder: Method): Int? {
    val view = builder.readOnly()
    val code = view.implementation?.instructions?.toList() ?: return null
    val icons = code.indices.flatMap { at ->
        val call = code[at]
        if (call.opcode != Opcode.INVOKE_STATIC && call.opcode != Opcode.INVOKE_STATIC_RANGE) return@flatMap emptyList()
        val reference = (call as ReferenceInstruction).reference as? MethodReference
        if (reference == null || !isEnumValueOf(reference)) return@flatMap emptyList()
        view.writersReaching(at, call.namedRegisters().single()).mapNotNull { writer ->
            if (writer < 1 || code[writer].opcode != Opcode.MOVE_RESULT_OBJECT) null else stringGetterAt(code, writer - 1)
        }
    }.distinctBy { it.toString() }
    val icon = icons.singleOrNull() ?: return null
    val texts = code.indices.filter { at ->
        stringGetterAt(code, at)?.let { it.definingClass == icon.definingClass && it.name != icon.name } == true &&
            code.getOrNull(at + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT
    }
    return texts.singleOrNull()?.plus(1)
}

/** Hands the item's text to the extension right after [result] takes it, the answer in the same register. */
internal fun MutableMethod.askAboutSearchCountAt(result: Int) {
    val text = getInstruction<OneRegisterInstruction>(result).registerA
    addInstructions(
        result + 1,
        """
            invoke-static/range { v$text .. v$text }, $SEARCH_REACTION_COUNT
            move-result-object v$text
        """,
    )
}

/** Finds each search post builder and has the text of its item asked about. Refuses unless each holds one. */
internal fun hideSearchReactionCount() {
    val builders = searchPostBuilders().ifEmpty {
        throw PatchException("$PATCH: no search results card hands its post to a builder that reads the post's words")
    }
    for (builder in builders) {
        val method = classDefByOrNull(builder.definingClass)?.methods?.singleOrNull {
            it.name == builder.name && it.returnType == builder.returnType &&
                it.parameterTypes.map(CharSequence::toString) == builder.parameterTypes.map(CharSequence::toString)
        } ?: throw PatchException("$PATCH: ${builder.definingClass}->${builder.name}, a search post builder, has no body")
        val result = searchCountTextResult(method) ?: throw PatchException(
            "$PATCH: ${builder.definingClass}->${builder.name} reads no one text beside an icon's name for the item under a search post",
        )
        mutableClassDefBy(builder.definingClass).findMutableMethodOf(method).askAboutSearchCountAt(result)
    }
}
