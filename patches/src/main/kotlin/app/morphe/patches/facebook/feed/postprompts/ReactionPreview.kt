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
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.treeFieldKey
import app.morphe.patches.facebook.feed.words.COUNT_FIELD
import app.morphe.patches.facebook.feed.words.searchPostBuilders
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.layout.theme.INLINE_REACTIONS
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.reels.watchhistory.callRegisters
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import app.morphe.util.namedRegisters
import app.morphe.util.readOnly
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.util.MethodUtil

/*
 * The reaction preview under a post (#158). Read from 583, 2026-10-18, arm64 and armv7; the
 * obfuscated names here are for reviewers, the code never writes one down.
 *
 * Two drawers paint it, and while the switch is on the facepile returns before painting and the
 * bar skips its reaction segments (#721). The views keep their size and their click handlers, so a
 * tap where the preview was still works.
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
 * the facepile's draw return early and the bar's onDraw skip its reaction segments while the switch
 * is on. Refuses unless each step finds one.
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
    // The bar asks about each segment it paints, so its comment, share and view counts stay (#721).
    val segments = reactionSegments(bar)
        ?: throw PatchException("$PATCH: ${bar.type} fills its segments where the reaction ones can't be told apart")
    val paint = segmentDraw(barDraws.single(), segments)
        ?: throw PatchException("$PATCH: ${bar.type}'s onDraw paints no segment where it can be asked about")

    val factories = component.methods.filter { AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == facepile }
    val factory = factories.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one static method on ${component.type} returning $facepile, found ${factories.size}",
    )

    // Comments draw the same facepile, so it learns which surface it was built for before it can be asked.
    tagCommentFaces(component, classDefBy(facepile), factory)
    // The count beside a comment's faces asks with the same flag (#483).
    hideCommentCounts(component)
    mutableClassDefBy(facepile).methods.single { isDrawMethod(it, "draw") }.skipDrawWhen(facepileAsk(facepile))
    mutableClassDefBy(bar.type).methods.single { isDrawMethod(it, "onDraw") }.askAboutSegmentAt(paint, segments.handed)
}

/*
 * The bling bar's segments (#721). Read from 591 and 589, arm64 and armv7, 2026-12-25. onDraw loops
 * over one array of segments (591 LX/0BQ2) and paints each one the bar shows with the segment's
 * draw(Canvas), moving the canvas by its width around the call. A static method on the bar (591 A01)
 * fills that array in one filled-new-array from ten fields, each checked for null with its name:
 * segmentTokenPile, segmentSocialSentence, segmentReactorsCount, segmentPresenceFacepile,
 * segmentProfileVideoViewsCount, segmentCommentsCount, segmentSharesCount, segmentViewsCount,
 * segmentSeenByCount, segmentFacepileSeenByCount. Returning before the whole onDraw took the
 * comment, share and view counts with the reactions, so only the reaction segments' draw is
 * skipped, each keeping its width and its taps.
 */

/** The names Facebook gives the reaction segments: the icons, the names line and the count. */
internal val REACTION_SEGMENTS = listOf("segmentTokenPile", "segmentSocialSentence", "segmentReactorsCount")

/** The one of [REACTION_SEGMENTS] that holds the count, which Keep the reaction count leaves drawn (#721). */
internal const val COUNT_SEGMENT_NAME = "segmentReactorsCount"

/** Where the count segment's bit starts in the number the extension is handed, above the reaction segments' bits. */
internal const val COUNT_SEGMENT_SHIFT = 16
internal const val BLING_BAR_SEGMENT = "$POST_PROMPTS->blingBarSegment(II)Z"

/**
 * The bling bar's segment type, the bits of its segment array that hold the reaction segments, and the
 * bit of the one holding the count.
 */
internal data class ReactionSegments(val type: String, val mask: Int, val count: Int) {
    /** What [BLING_BAR_SEGMENT] is handed: the reaction segments' bits, and the count's above them. */
    val handed: Int get() = mask or (count shl COUNT_SEGMENT_SHIFT)
}

/**
 * The segment type and the reaction segments' bits in [bar]'s array: bit i for array index i. Null
 * unless exactly one static method names every [REACTION_SEGMENTS] name and fills one array, and
 * each name is the null check's of a register that array is filled from, read once for both.
 */
internal fun reactionSegments(bar: ClassDef): ReactionSegments? {
    val fillers = bar.methods.filter { method ->
        AccessFlags.STATIC.isSet(method.accessFlags) && REACTION_SEGMENTS.all { name ->
            method.implementation?.instructions?.any { it.loadsString(name) } == true
        }
    }
    val filler = fillers.singleOrNull() ?: return null
    val code = filler.implementation!!.instructions.toList()
    val fills = code.indices.filter { code[it].opcode == Opcode.FILLED_NEW_ARRAY || code[it].opcode == Opcode.FILLED_NEW_ARRAY_RANGE }
    val fill = fills.singleOrNull() ?: return null
    val arrayType = ((code[fill] as ReferenceInstruction).reference as? TypeReference)?.type ?: return null
    if (!arrayType.startsWith("[L")) return null
    val registers = code[fill].callRegisters()
    var mask = 0
    var count = 0
    for (name in REACTION_SEGMENTS) {
        val names = code.indices.filter { code[it].loadsString(name) }
        val check = names.singleOrNull()?.minus(1)?.takeIf { it >= 0 && code[it].opcode == Opcode.IF_NEZ } ?: return null
        val register = (code[check] as OneRegisterInstruction).registerA
        val position = registers.indexOf(register)
        if (position < 0 || registers.lastIndexOf(register) != position || position >= COUNT_SEGMENT_SHIFT) return null
        val read = filler.writersReaching(check, register)
        if (read.size != 1 || read.single() < 0 || filler.writersReaching(fill, register) != read) return null
        mask = mask or (1 shl position)
        if (name == COUNT_SEGMENT_NAME) count = 1 shl position
    }
    return ReactionSegments(arrayType.substring(1), mask, count)
}

private fun Instruction.loadsString(value: String): Boolean =
    (opcode == Opcode.CONST_STRING || opcode == Opcode.CONST_STRING_JUMBO) &&
        ((this as ReferenceInstruction).reference as? StringReference)?.string == value

/** Where [draw] paints a segment: the draw call, the register holding the segment's index, a free local. */
internal data class SegmentDraw(val call: Int, val index: Int, val free: Int)

/**
 * The one call in [draw] to a [segments] type method taking a Canvas, or null unless the segment it
 * paints was read from an array in one aget-object, that index is what the call sees, only the
 * instruction before the call leads to it, and a local under v16 is free there.
 */
internal fun segmentDraw(draw: Method, segments: ReactionSegments): SegmentDraw? {
    val code = draw.implementation?.instructions?.toList() ?: return null
    val calls = code.indices.filter { index ->
        code[index].opcode == Opcode.INVOKE_VIRTUAL &&
            ((code[index] as ReferenceInstruction).reference as? MethodReference)?.let {
                it.definingClass == segments.type && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf(CANVAS)
            } == true
    }
    val call = calls.singleOrNull()?.takeIf { it > 0 && it + 1 < code.size } ?: return null
    val flow = ControlFlow.of(draw)
    if (code.indices.any { it != call - 1 && (call in flow.normal[it] || call in flow.exceptional[it]) }) return null
    val segment = code[call].callRegisters().first()
    val reads = draw.writersReaching(call, segment)
    val read = reads.singleOrNull()?.takeIf { it >= 0 && code[it].opcode == Opcode.AGET_OBJECT } ?: return null
    val index = (code[read] as ThreeRegisterInstruction).registerC
    if (index > 15 || draw.writersReaching(call, index) != draw.writersReaching(read, index)) return null
    val parameters = draw.parameterTypes.sumOf { if (it.toString() == "J" || it.toString() == "D") 2 else 1 } +
        if (AccessFlags.STATIC.isSet(draw.accessFlags)) 0 else 1
    val locals = draw.implementation!!.registerCount - parameters
    val live = RegisterLiveness.of(draw).liveInto(call)
    val free = (0 until minOf(locals, 16)).firstOrNull { it !in live && it != index } ?: return null
    return SegmentDraw(call, index, free)
}

/** Asks the extension about the segment right before it's painted, and goes past the paint on a yes. */
internal fun MutableMethod.askAboutSegmentAt(at: SegmentDraw, mask: Int) {
    addInstructions(
        at.call,
        """
            const v${at.free}, $mask
            invoke-static { v${at.free}, v${at.index} }, $BLING_BAR_SEGMENT
            move-result v${at.free}
            if-nez v${at.free}, :segment_painted
        """,
        ExternalLabel("segment_painted", getInstruction(at.call + 1)),
    )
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
 * The reaction faces at the top of a post's comments (#721, pass 11 on the S22). Read from 591 arm64
 * and armv7 and 589 arm64, 2026-12-29. On 591 the render naming [FEEDBACK_HEADER] (LX/0D1j) is the
 * comment sheet's header, and its button holds two components: the faces, then the count text
 * [hideReactionCount] blanks. The faces are a component of their own (591 LX/0D1t, 589 LX/0Cck)
 * whose render names [HEADER_FACES]: it constructs the token pile (591 LX/0D1v, 589 LX/0CRD), the
 * Drawable PillsBlingBarView paints its faces with too, and hands it to Litho as an image. Neither
 * drawer above is that Drawable, so with the post switch on the count went and the faces stayed.
 * - A boolean field is added to the pile, and right after the header's render constructs one, an
 *   added static method on the pile sets it.
 * - The pile's draw asks [HIDE_REACTION_PREVIEW] while its field is set and returns before painting
 *   on a yes, so the faces keep their room and the button its width and tap. The bar's own pile
 *   never has the field set and keeps answering to its segments' hook.
 */
internal const val HEADER_FACES = "FEEDBACK_HEADER_REACTIONS_TOKEN_PILE"
internal const val HEADER_FACES_FLAG = "hushHeaderFaces"
internal const val HEADER_FACES_MARK = "hushMarkHeaderFaces"

/** Where the header's faces are built: the pile's type, and the index after each of its constructor calls with the register holding it. */
internal class HeaderFaces(val pile: String, val constructions: List<Pair<Int, Int>>)

/**
 * The Drawable [render] constructs, as [isDrawable] accepts its type, and where. Null unless one type
 * is, and each instruction after its constructor is reached only from that call, so the mark put
 * there runs on every pile built.
 */
internal fun headerFaces(render: Method, isDrawable: (String) -> Boolean): HeaderFaces? {
    val code = render.implementation?.instructions?.toList() ?: return null
    val built = code.mapNotNull { instruction ->
        if (instruction.opcode != Opcode.NEW_INSTANCE) return@mapNotNull null
        ((instruction as ReferenceInstruction).reference as? TypeReference)?.type
    }.distinct().filter(isDrawable)
    val pile = built.singleOrNull() ?: return null
    val constructions = componentConstructions(render, pile)
    if (constructions.isEmpty()) return null
    val flow = ControlFlow.of(render)
    for ((after, _) in constructions) {
        if (after >= code.size || code.indices.any { it != after - 1 && (after in flow.normal[it] || after in flow.exceptional[it]) }) return null
    }
    return HeaderFaces(pile, constructions)
}

/**
 * Has the token pile the comment sheet's header builds ask the post switch before it paints (#721).
 * Refuses unless the header's faces render, its one Drawable and that Drawable's draw are found.
 */
internal fun hideHeaderFaces() {
    val holders = classDefByStrings(HEADER_FACES, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val renders = holders.flatMap { methodsHolding(it, HEADER_FACES) }
    val render = renders.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one method naming $HEADER_FACES, found ${renders.size}",
    )
    val faces = headerFaces(render) { type ->
        classDefByOrNull(type)?.let { it.superclass == DRAWABLE && it.methods.any { m -> isDrawMethod(m, "draw") } } == true
    } ?: throw PatchException(
        "$PATCH: ${render.definingClass}->${render.name} doesn't build one Drawable whose constructor only falls into what follows",
    )
    val pileClass = mutableClassDefBy(faces.pile)
    val draw = pileClass.methods.single { isDrawMethod(it, "draw") }
    // The draw's this, read with a 4-bit iget, sits right after its locals and before the Canvas.
    if (draw.implementation!!.registerCount - 2 > 15) throw PatchException("$PATCH: ${faces.pile}'s draw keeps this past v15")
    if (pileClass.fields.any { it.name == HEADER_FACES_FLAG } || pileClass.methods.any { it.name == HEADER_FACES_MARK }) {
        throw PatchException("$PATCH: ${faces.pile} already has $HEADER_FACES_FLAG")
    }
    draw.requireLocals(PATCH, 1)

    pileClass.instanceFields.add(
        ImmutableField(faces.pile, HEADER_FACES_FLAG, "Z", AccessFlags.PUBLIC.value, null, null, null).toMutable(),
    )
    // One local (v0), then the pile.
    pileClass.methods.add(
        ImmutableMethod(
            faces.pile, HEADER_FACES_MARK, listOf(ImmutableMethodParameter(faces.pile, null, null)), "V",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(2),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    const/4 v0, 0x1
                    iput-boolean v0, p0, ${faces.pile}->$HEADER_FACES_FLAG:Z
                    return-void
                """,
            )
        },
    )
    val renderMethod = mutableClassDefBy(render.definingClass).findMutableMethodOf(render)
    // Later sites first, so the earlier ones stay where they were found.
    for ((after, pile) in faces.constructions.sortedByDescending { it.first }) {
        renderMethod.addInstructions(after, "invoke-static/range { v$pile .. v$pile }, ${faces.pile}->$HEADER_FACES_MARK(${faces.pile})V")
    }
    draw.addInstructions(
        0,
        """
            iget-boolean v0, p0, ${faces.pile}->$HEADER_FACES_FLAG:Z
            if-eqz v0, :facebooks_draw
            invoke-static { }, $HIDE_REACTION_PREVIEW
            move-result v0
            if-eqz v0, :facebooks_draw
            return-void
        """,
        ExternalLabel("facebooks_draw", draw.getInstruction(0)),
    )
}

/*
 * The reaction count under the Like icon down the side of a full-screen feed video (#721, pass 11 on
 * the S22). Read from 591 arm64 and armv7 and 589 arm64, 2026-12-29. The column is built by the
 * static builders that name [SIDE_COLUMN_LIKE] (591 LX/0A8S;->A07 and LX/0A8M;->A00, 589
 * LX/095b;->A07 and LX/09NU;->A09), and Reels build theirs with the same ones. Each reads the post's
 * reaction count from one static method (591 LX/0A8I;->A01, 589 LX/095P;->A01), the last call
 * answering an int before the literal: it reads the post's `count` and adds the reactions made since.
 * Above zero the builder hands the Like button the short count ("5.1K") and TalkBack's "5.1K
 * reactions", which the button draws as a button of its own under the icon. At zero it builds the
 * Like button with neither, as it does for a post whose author hid the count, and the Like tap stays.
 * - Each answer of that method goes to [SIDE_COLUMN_REACTION_COUNT], which answers zero with the post
 *   switch on. Nothing in the column tells a reel from a video, so a reel's Like count goes too.
 * - The comment count the builders read first comes from another method, reading another field.
 */
internal const val SIDE_COLUMN_LIKE = "like_button"
internal const val SIDE_COLUMN_REACTION_COUNT = "$POST_PROMPTS->sideColumnReactionCount(I)I"

/**
 * The methods [holder] reads an int from right before it names [SIDE_COLUMN_LIKE]: for each time it
 * loads the literal, the last static call before it answering an int, when that answer is kept.
 */
internal fun sideColumnCountReads(holder: Method): List<MethodReference> {
    val code = holder.implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.filter { code[it].loadsString(SIDE_COLUMN_LIKE) }.mapNotNull { literal ->
        val call = (literal - 1 downTo 0).firstOrNull { at ->
            (code[at].opcode == Opcode.INVOKE_STATIC || code[at].opcode == Opcode.INVOKE_STATIC_RANGE) &&
                ((code[at] as ReferenceInstruction).reference as MethodReference).returnType == "I"
        } ?: return@mapNotNull null
        if (code.getOrNull(call + 1)?.opcode != Opcode.MOVE_RESULT) return@mapNotNull null
        (code[call] as ReferenceInstruction).reference as MethodReference
    }
}

/**
 * Whether [method] reads a post's reaction count: static, answering an int, with no switch, and
 * reading a tree's `count` with getIntValue.
 */
internal fun isSideColumnCountReader(method: Method): Boolean {
    if (!AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != "I") return false
    val body = method.implementation?.instructions?.toList() ?: return false
    if (body.any { it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH }) return false
    return body.any { (it as? NarrowLiteralInstruction)?.narrowLiteral == treeFieldKey(COUNT_FIELD) } &&
        body.any {
            val call = (it as? ReferenceInstruction)?.reference as? MethodReference
            call?.name == "getIntValue" && call.returnType == "I" && call.parameterTypes.map(CharSequence::toString) == listOf("I")
        }
}

/**
 * Has each answer of the method the side column reads its Like count from go through the extension
 * (#721). Refuses unless the builders naming [SIDE_COLUMN_LIKE] read it from one such method.
 */
internal fun hideSideColumnReactionCount() {
    val holders = classDefByStrings(SIDE_COLUMN_LIKE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val reads = holders.flatMap { methodsHolding(it, SIDE_COLUMN_LIKE) }.flatMap(::sideColumnCountReads)
    val readers = reads.distinctBy { it.toString() }.filter { read ->
        classDefByOrNull(read.definingClass)?.methods
            ?.firstOrNull { MethodUtil.methodSignaturesMatch(it, read) }?.let(::isSideColumnCountReader) == true
    }
    val reader = readers.singleOrNull() ?: throw PatchException(
        "$PATCH: expected the Like builders naming $SIDE_COLUMN_LIKE to read one reaction count, found ${readers.size}",
    )
    val method = mutableClassDefBy(reader.definingClass).findMutableMethodOf(reader)
    val returns = method.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN }.map { it.index }
    for (index in returns.asReversed()) {
        val count = method.getInstruction<OneRegisterInstruction>(index).registerA
        method.addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static/range { v$count .. v$count }, $SIDE_COLUMN_REACTION_COUNT
                move-result v$count
            """,
        )
    }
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

/*
 * The reaction count on the video and reel tiles in search results (#778), the row of them in All
 * among them. Read from 591 and 589 arm64, 2026-12-28. Those tiles are the same card the post
 * builders above build, from a second static builder handed a parsed result instead of a post (591
 * LX/0XhS;->A00, 589 LX/10df;->A00). While the result's reaction count is above zero it puts the
 * icon enum's LIKE, read straight from its field, where the post builder puts the icon it looked up,
 * and the count shortened by the short count formatter ("56K") where the post builder puts the
 * item's text: the same argument of the card's constructor. The card leaves both out when that text
 * is null, as for a result nobody reacted to.
 */

/** Where the search card's arguments go: its type, and which constructor argument takes the item's text and which its icon. */
internal class SearchCardSlots(val card: String, val text: Int, val icon: Int, val iconType: String)

private fun searchMethodKey(method: MethodReference) =
    "${method.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"

/** The index of the one call in [code] to [card]'s constructor, or null. */
private fun cardConstructorAt(code: List<Instruction>, card: String): Int? = code.indices.filter { at ->
    val call = (code[at] as? ReferenceInstruction)?.reference as? MethodReference
    (code[at].opcode == Opcode.INVOKE_DIRECT || code[at].opcode == Opcode.INVOKE_DIRECT_RANGE) &&
        call?.definingClass == card && call.name == "<init>"
}.singleOrNull()

/** The register [call] hands its argument [argument] in, counting from the first after the receiver. */
private fun argumentRegister(call: Instruction, argument: Int): Int? {
    val types = ((call as ReferenceInstruction).reference as MethodReference).parameterTypes.map(CharSequence::toString)
    if (argument !in types.indices) return null
    val word = 1 + types.take(argument).sumOf { if (it == "J" || it == "D") 2 else 1 }
    return call.namedRegisters().getOrNull(word)
}

/**
 * Where the post builder [builder] puts the item it read at [result]: the one String argument of its
 * card's constructor that text reaches, and the one argument of the type its icon name becomes.
 * Null unless each is found once.
 */
internal fun searchCardSlots(builder: Method, result: Int): SearchCardSlots? {
    val view = builder.readOnly()
    val code = view.implementation?.instructions?.toList() ?: return null
    val card = builder.returnType
    val at = cardConstructorAt(code, card) ?: return null
    val types = ((code[at] as ReferenceInstruction).reference as MethodReference).parameterTypes.map(CharSequence::toString)
    val text = types.indices.filter { index ->
        types[index] == STRING && argumentRegister(code[at], index)?.let { result in view.writersReaching(at, it) } == true
    }.singleOrNull() ?: return null
    val iconTypes = code.mapNotNull { instruction ->
        ((instruction as? ReferenceInstruction)?.reference as? MethodReference)?.takeIf(::isEnumValueOf)?.returnType
    }.filter { it in types }.distinct()
    val iconType = iconTypes.singleOrNull() ?: return null
    val icon = types.indices.singleOrNull { types[it] == iconType } ?: return null
    return SearchCardSlots(card, text, icon, iconType)
}

/**
 * When [method] is another static builder of the card [slots] describes, one that puts an icon read
 * from a field of the icon's enum: the indices of the move-result-objects taking a String answer that
 * reach the text argument. Null for any other method.
 */
internal fun searchCardCountResults(method: Method, slots: SearchCardSlots): List<Int>? {
    if (!AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != slots.card) return null
    val view = method.readOnly()
    val code = view.implementation?.instructions?.toList() ?: return null
    val at = cardConstructorAt(code, slots.card) ?: return null
    val icon = argumentRegister(code[at], slots.icon) ?: return null
    val fixedIcon = view.writersReaching(at, icon).any { writer ->
        val field = (code[writer] as? ReferenceInstruction)?.reference as? FieldReference
        code[writer].opcode == Opcode.SGET_OBJECT && field?.definingClass == slots.iconType && field.type == slots.iconType
    }
    if (!fixedIcon) return null
    val text = argumentRegister(code[at], slots.text) ?: return null
    return view.writersReaching(at, text).filter { writer ->
        val call = ((code.getOrNull(writer - 1) as? ReferenceInstruction)?.reference as? MethodReference)
        code[writer].opcode == Opcode.MOVE_RESULT_OBJECT && call?.returnType == STRING
    }.ifEmpty { null }
}

/**
 * Has the count each other builder of the search card puts beside a fixed icon asked about, at the
 * label of the instruction after it so a branch landing there passes the hook too. Refuses unless
 * the post builders agree on where the card takes its item and at least one other builder is found.
 */
internal fun hideSearchCardCount(posts: List<MethodReference> = searchPostBuilders()) {
    if (posts.isEmpty()) throw PatchException("$PATCH: no search results card hands its post to a builder")
    val slots = searchSlotsOf(posts)
        ?: throw PatchException("$PATCH: the search post builders don't agree on where their card takes the item under a post")
    val postKeys = posts.map(::searchMethodKey).toSet()
    val found = mutableListOf<Pair<Method, List<Int>>>()
    classDefForEachReferencing(types = listOf(slots.card)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_PACKAGE)) return@classDefForEachReferencing
        for (method in classDef.methods) {
            if (searchMethodKey(method) in postKeys) continue
            searchCardCountResults(method, slots)?.let { found += method to it }
        }
    }
    if (found.isEmpty()) throw PatchException("$PATCH: no other builder makes ${slots.card} with a fixed icon beside a count")
    for ((method, results) in found) {
        val mutable = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
        results.sortedDescending().forEach { result ->
            val text = mutable.getInstruction<OneRegisterInstruction>(result).registerA
            mutable.addInstructionsAtControlFlowLabel(
                result + 1,
                """
                    invoke-static/range { v$text .. v$text }, $SEARCH_REACTION_COUNT
                    move-result-object v$text
                """,
            )
        }
    }
}

/*
 * The thumbs-up count over the video tiles in "You may also like" in All (#778, the second S22 pass,
 * 2026-12-28). Read from 591 and 589 arm64. Those tiles aren't the search card above: each is drawn
 * by a lambda of the result list that holds the parsed result (591 LX/0WOV, 589 LX/0g1c) and builds
 * the tile's overlay (591 LX/0Ea8, 589 LX/0D2d) from the result's reaction count as a plain int
 * beside a thumbs-up drawable, so there's no text for the hooks above to clear. The count is the int
 * field of the result the fixed-icon builder above shortens beside LIKE (591 LX/0YNI;->A01). The
 * tile (591 LX/0Ea0, 589 LX/0D21) leaves the overlay out when it's null, as its other builders hand
 * it for a post nobody reacted to, so the overlay goes to the extension right after it's built and
 * the answer is cast back into the same register.
 */
internal const val SEARCH_TILE_COUNT = "$POST_PROMPTS->searchTileCount(Ljava/lang/Object;)Ljava/lang/Object;"

/** Where the search post builders' card takes the item under a post, or null unless they agree. */
internal fun searchSlotsOf(posts: List<MethodReference>): SearchCardSlots? = posts.mapNotNull { post ->
    val method = classDefByOrNull(post.definingClass)?.methods?.singleOrNull {
        searchMethodKey(it) == searchMethodKey(post)
    } ?: return@mapNotNull null
    searchCountTextResult(method)?.let { searchCardSlots(method, it) }
}.distinctBy { "${it.card} ${it.text} ${it.icon}" }.singleOrNull()

/** Whether [instruction] calls Integer.valueOf(int). */
private fun boxesInt(instruction: Instruction?): Boolean {
    val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    return instruction.opcode == Opcode.INVOKE_STATIC && call.definingClass == "Ljava/lang/Integer;" &&
        call.name == "valueOf" && call.parameterTypes.map(CharSequence::toString) == listOf("I")
}

private fun sameField(one: FieldReference, other: FieldReference) =
    one.definingClass == other.definingClass && one.name == other.name && one.type == other.type

private val REGISTER_COPIES = setOf(
    Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16, Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16,
)

/**
 * The instructions whose value reaches [register] at [at] in [code], following plain copies between
 * registers. The method's start (a parameter, or nothing written) is left out.
 */
private fun Method.valueWriters(code: List<Instruction>, at: Int, register: Int, depth: Int = 0): List<Int> =
    writersReaching(at, register).filter { it >= 0 }.flatMap { writer ->
        val copy = code[writer]
        if (depth < 4 && copy.opcode in REGISTER_COPIES) {
            valueWriters(code, writer, (copy as TwoRegisterInstruction).registerB, depth + 1)
        } else {
            listOf(writer)
        }
    }

/**
 * The result's reaction count: the int field the fixed-icon builder [builder] of the card [slots]
 * describes reads, boxes and hands to the formatter whose answer becomes the card's text. Null
 * unless it's one field.
 */
internal fun searchReactionField(builder: Method, slots: SearchCardSlots): FieldReference? {
    val results = searchCardCountResults(builder, slots) ?: return null
    val view = builder.readOnly()
    val code = view.implementation?.instructions?.toList() ?: return null
    val fields = results.flatMap { result ->
        val formatter = code[result - 1]
        formatter.namedRegisters().flatMap { view.valueWriters(code, result - 1, it) }.filter { writer ->
            code[writer].opcode == Opcode.MOVE_RESULT_OBJECT && boxesInt(code.getOrNull(writer - 1))
        }.flatMap { boxed ->
            view.valueWriters(code, boxed - 1, code[boxed - 1].namedRegisters().single())
        }.mapNotNull { writer ->
            ((code[writer] as? ReferenceInstruction)?.reference as? FieldReference)
                ?.takeIf { code[writer].opcode == Opcode.IGET && it.type == "I" }
        }
    }
    return fields.distinctBy { "${it.definingClass}->${it.name}:${it.type}" }.singleOrNull()
}

/**
 * Where [method] builds a tile's overlay from the result's reaction count [count]: each constructor
 * call taking an int read from that field, of a type other than the result's, whose object is then
 * handed to another constructor, the tile's. Each as the call's index and the type it builds. Only a
 * method of a class holding the result in a field of its own is read, the way the tile lambda does.
 */
internal fun searchTileOverlays(owner: ClassDef, method: Method, count: FieldReference): List<Pair<Int, String>> {
    if (owner.fields.none { it.type == count.definingClass && !AccessFlags.STATIC.isSet(it.accessFlags) }) return emptyList()
    val view = method.readOnly()
    val code = view.implementation?.instructions?.toList() ?: return emptyList()
    fun constructed(at: Int): MethodReference? {
        val call = (code[at] as? ReferenceInstruction)?.reference as? MethodReference ?: return null
        val direct = code[at].opcode == Opcode.INVOKE_DIRECT || code[at].opcode == Opcode.INVOKE_DIRECT_RANGE
        return call.takeIf { direct && it.name == "<init>" }
    }
    return code.indices.mapNotNull { at ->
        val call = constructed(at) ?: return@mapNotNull null
        if (call.definingClass == count.definingClass) return@mapNotNull null
        val types = call.parameterTypes.map(CharSequence::toString)
        val fromCount = types.indices.any { index ->
            types[index] == "I" && argumentRegister(code[at], index)?.let { register ->
                view.valueWriters(code, at, register).any { writer ->
                    val field = (code[writer] as? ReferenceInstruction)?.reference as? FieldReference
                    code[writer].opcode == Opcode.IGET && field != null && sameField(field, count)
                }
            } == true
        }
        if (!fromCount) return@mapNotNull null
        // The new-instance the constructor fills, then a later constructor of another type taking it.
        val made = view.writersReaching(at, code[at].namedRegisters().first()).filter { it >= 0 }.toSet()
        val handedOn = made.isNotEmpty() && (at + 1 until code.size).any { later ->
            val tile = constructed(later) ?: return@any false
            val tileTypes = tile.parameterTypes.map(CharSequence::toString)
            tile.definingClass != call.definingClass && tileTypes.indices.any { index ->
                tileTypes[index] == call.definingClass &&
                    argumentRegister(code[later], index)?.let { register -> view.valueWriters(code, later, register).any { it in made } } == true
            }
        }
        if (handedOn) at to call.definingClass else null
    }
}

/**
 * Has each tile overlay built from a search result's reaction count asked about right after it's
 * built (#778). Run before [hideSearchCardCount], which moves the fixed-icon builder's text past a
 * call this reads past. Refuses unless the count field and at least one overlay are found.
 */
internal fun hideSearchTileCount(posts: List<MethodReference> = searchPostBuilders()) {
    if (posts.isEmpty()) throw PatchException("$PATCH: no search results card hands its post to a builder")
    val slots = searchSlotsOf(posts)
        ?: throw PatchException("$PATCH: the search post builders don't agree on where their card takes the item under a post")
    val postKeys = posts.map(::searchMethodKey).toSet()
    val counts = mutableListOf<FieldReference>()
    classDefForEachReferencing(types = listOf(slots.card)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_PACKAGE)) return@classDefForEachReferencing
        for (method in classDef.methods) {
            if (searchMethodKey(method) in postKeys) continue
            searchReactionField(method, slots)?.let { counts += it }
        }
    }
    val count = counts.distinctBy { "${it.definingClass}->${it.name}:${it.type}" }.singleOrNull()
        ?: throw PatchException("$PATCH: no one reaction count field of a search result found beside a fixed icon")
    val found = mutableListOf<Pair<Method, List<Pair<Int, String>>>>()
    classDefForEachReferencing(types = listOf(count.definingClass)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_PACKAGE)) return@classDefForEachReferencing
        for (method in classDef.methods) {
            searchTileOverlays(classDef, method, count).takeIf { it.isNotEmpty() }?.let { found += method to it }
        }
    }
    if (found.isEmpty()) throw PatchException("$PATCH: nothing builds a tile's overlay from a search result's reaction count")
    for ((method, overlays) in found) {
        val mutable = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
        overlays.sortedByDescending { it.first }.forEach { (at, type) ->
            val overlay = mutable.getInstruction(at).namedRegisters().first()
            mutable.addInstructionsAtControlFlowLabel(
                at + 1,
                """
                    invoke-static/range { v$overlay .. v$overlay }, $SEARCH_TILE_COUNT
                    move-result-object v$overlay
                    check-cast v$overlay, $type
                """,
            )
        }
    }
}
