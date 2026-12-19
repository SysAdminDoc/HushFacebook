/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.ads.affiliate.writesRegister
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.liveAcrossInjection
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * Show feed reels uncropped (#581). Read from 588 (arm64), 2026-11-25; the obfuscated names here are
 * for reviewers, the code never writes one down.
 *
 * - A reel posted in News Feed is drawn by FbShortsFeedUnitVideoAttachmentComponent (LX/0B1Z), and
 *   its frame's shape, width over height, comes from one static helper in the class whose static
 *   initializer names that spec (LX/0B1d;->A00(FbUserSession, ?, ?, ?, F)F).
 * - Its last parameter is the video's own width over height, and the helper never writes it. The
 *   helper answers with the story's ratio under one test, and otherwise clamps the video's shape
 *   to a minimum and maximum Facebook's server sends, which turns a 9:16 reel into a wider frame and
 *   cuts its sides off. The frame's cover image and the portrait player both take the answer.
 * - The hook goes in front of each of the helper's returns: the extension gets Facebook's answer and
 *   the video's shape and hands back the shape to use.
 */

internal const val FEED_REEL_SHAPE = "$EXTENSION_PACKAGE/reels/FeedReelShape;"

/** Facebook's answer first, then the video's own shape; the answer to return comes back. */
internal const val FEED_REEL_SHAPE_HOOK = "$FEED_REEL_SHAPE->shape(FF)F"

/** Kept literal. The caller context name of the feed reel's video attachment component. */
internal const val FEED_REEL_SPEC = "FbShortsFeedUnitVideoAttachmentComponentSpec"

private const val PATCH = "Clean up Reels"

private const val USER_SESSION = "Lcom/facebook/auth/usersession/FbUserSession;"

private fun refuseShape(detail: String): Nothing = throw PatchException("$PATCH: $detail")

private fun Method.label() = "$definingClass->$name"

/** Whether [method] has the frame helper's shape: static `(FbUserSession, ?, ?, ?, F)F`. */
internal fun isFeedReelShaper(method: Method): Boolean {
    val parameters = method.parameterTypes.map(CharSequence::toString)
    return AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "F" &&
        parameters.size == 5 && parameters.first() == USER_SESSION && parameters.last() == "F"
}

/** The frame helpers among [owners]: the classes that name [FEED_REEL_SPEC]. */
internal fun feedReelShapers(owners: Iterable<ClassDef>): List<Method> =
    owners.filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { owner -> owner.methods.filter(::isFeedReelShaper) }

/**
 * The register holding [helper]'s last parameter, the video's shape, which every return hands to
 * the extension. It has to stay the video's shape to the end. Past v15 the hook copies it down
 * first ([feedReelVideoCopy]). Throws, naming what differs, otherwise.
 */
internal fun feedReelVideoRegister(helper: Method): Int {
    val implementation = helper.implementation ?: refuseShape("${helper.label()} has no body")
    // The parameters fill the top registers, one each since none is wide, so the last is the top one
    // on an instance copy too.
    val video = implementation.registerCount - 1
    val instructions = implementation.instructions.toList()
    if (instructions.any { writesRegister(it, video) }) refuseShape("${helper.label()} overwrites the video's shape in v$video")
    val returns = instructions.filter { it.opcode == Opcode.RETURN }
    if (returns.isEmpty()) refuseShape("${helper.label()} never returns")
    returns.forEach {
        val answer = (it as OneRegisterInstruction).registerA
        if (answer > 15) refuseShape("${helper.label()} returns v$answer, past what a four-bit invoke reaches")
    }
    return video
}

/**
 * The low register a return's hook copies the video's shape into when [video] sits past v15, where
 * a four-bit invoke can't read it: v0, or v1 when the return hands back v0. At a return nothing else
 * is read again, so the copy overwrites nothing Facebook still needs. Null when [video] is low enough.
 * 590's Android 9 build keeps the shape in v19 (`LX/0BVj;->A03`, 20 registers, read 2026-12-13).
 */
internal fun feedReelVideoCopy(video: Int, answer: Int): Int? = if (video <= 15) null else if (answer == 0) 1 else 0

/**
 * Show feed reels uncropped, off by default: every return of the feed reel's frame helper hands
 * Facebook's shape and the video's own to the extension, which answers with the one to draw.
 * Refuses before anything changes.
 */
internal fun BytecodePatchContext.uncropFeedReels() {
    val owners = classDefByStrings(FEED_REEL_SPEC, StringComparisonType.EQUALS)
    val helpers = feedReelShapers(owners)
    val helper = helpers.singleOrNull()
        ?: refuseShape("expected one static (FbUserSession, ?, ?, ?, F)F beside \"$FEED_REEL_SPEC\", found ${helpers.map { it.label() }}")
    val shapers = listOf(helper) + feedReelShaperCopies(owners, helper)
    val videos = shapers.map(::feedReelVideoRegister)
    shapers.zip(videos).forEach { (shaper, video) ->
        val method = mutableClassDefBy(shaper.definingClass).findMutableMethodOf(shaper)
        val returns = method.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN }.map { it.index }
        for (index in returns.asReversed()) {
            val answer = method.getInstruction<OneRegisterInstruction>(index).registerA
            val copy = feedReelVideoCopy(video, answer)
            method.addInstructionsAtControlFlowLabel(
                index,
                if (copy == null) {
                    """
                        invoke-static { v$answer, v$video }, $FEED_REEL_SHAPE_HOOK
                        move-result v$answer
                    """
                } else {
                    """
                        move/from16 v$copy, v$video
                        invoke-static { v$answer, v$copy }, $FEED_REEL_SHAPE_HOOK
                        move-result v$answer
                    """
                },
            )
        }
    }
}

/**
 * The instance copies of the frame [helper] among [owners]: the same parameters and answer, not
 * static, asking the same clamps. 590 keeps one for the feed reel's own render (arm64
 * `LX/0BLF;->A03`, called by `LX/12k8;->render`, read 2026-12-13), while the static helper serves
 * another caller, so both get the hook.
 */
internal fun feedReelShaperCopies(owners: Iterable<ClassDef>, helper: Method): List<Method> {
    val parameters = helper.parameterTypes.map(CharSequence::toString)
    val clamps = shapeClampCalls(helper).map { "${it.definingClass}->${it.name}" }.toSet()
    return owners.filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }.flatMap { owner ->
        owner.methods.filter { method ->
            !AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null &&
                method.returnType == helper.returnType && method.parameterTypes.map(CharSequence::toString) == parameters &&
                shapeClampCalls(method).map { "${it.definingClass}->${it.name}" }.toSet() == clamps
        }
    }
}

/*
 * A tall video posted as a plain feed video (#581, read from 588 arm64, v7, a9 and 589, 2026-12-03).
 * A reporter who hides the feed's reel units still saw reels cut down: those came as ordinary video
 * stories (newsfeed::feed_story), drawn by the rich video attachment (LX/05gL), never by the reel
 * unit above.
 *
 * - Its frame comes from a sizer (LX/05hP): a static (GraphQLStoryAttachment, ?, Z)D beside
 *   "VideoAttachmentStyleInfo" answers a shape held to the same server minimum, or a fixed shape for
 *   a range of shapes, and a static (Point, sizer, GraphQLStoryAttachment, D, Z) builds the
 *   VideoSize (width, height, scaledWidth, scaledHeight, displayHeight). Its height is the width over
 *   that shape, or the video's own height capped at a square, so a 9:16 video's frame is shorter
 *   than the video (its scaledHeight) and the picture is cut to fill it.
 * - The rich video component then takes the frame's shape and holds it to the server minimum again
 *   with a static (DDD)D clamp, (value, least, most), the one the reel unit's helper above asks too.
 *
 * Two hooks, both under Show feed reels uncropped: every VideoSize the framer builds hands its height
 * and the video's height to the extension first, and each clamp answer the rich video component's
 * render takes goes to the extension beside the media's own shape (below).
 * - The clamp itself stays Facebook's (#688, read from 589 arm64, 2026-12-07). It's shared: the
 *   sizer's shape answer (LX/06G2;->A01) asks it too, and every screen that sizes a video through
 *   that sizer goes by it (LX/06G2;->A06, LX/02nM;->A01), the viewer a feed reel opens in among
 *   them. A hook at its returns gave that viewer the feed's shape on one pass and Facebook's on the
 *   next, so a reel opened from the feed filled the screen and then shrank to fit.
 */

/** The frame's height first, then the video's at the same width; the frame's height comes back. */
internal const val FEED_VIDEO_FRAME_HOOK = "$FEED_REEL_SHAPE->frameHeight(II)I"

/** Kept literal. The style info a feed video's sizer reads next to the video's own shape. */
internal const val FEED_VIDEO_STYLE = "VideoAttachmentStyleInfo"

/** Kept literal. How the frame's size object prints itself, its first label. */
internal const val VIDEO_SIZE_PRINT = "VideoSize{width="

/** 16:9 as a double, the widest shape Facebook's clamp allows. */
internal const val WIDEST_SHAPE_BITS = 0x3ffc71c71c71c71cL

private const val STORY_ATTACHMENT = "Lcom/facebook/graphql/model/GraphQLStoryAttachment;"

private const val POINT = "Landroid/graphics/Point;"

private val THREE_DOUBLES = listOf("D", "D", "D")

private val FIVE_INTS = List(5) { "I" }

private fun Method.parameterList() = parameterTypes.map(CharSequence::toString)

/** Whether [method] is Facebook's shape clamp: static (DDD)D holding 16:9 and loading no string. */
internal fun isShapeClamp(method: Method): Boolean {
    if (!AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != "D" || method.parameterList() != THREE_DOUBLES) return false
    val body = method.implementation?.instructions?.toList() ?: return false
    return body.any { (it as? WideLiteralInstruction)?.wideLiteral == WIDEST_SHAPE_BITS } &&
        body.none { it.opcode == Opcode.CONST_STRING || it.opcode == Opcode.CONST_STRING_JUMBO }
}

/** The static (DDD)D methods [helper] calls, as references, each once. */
internal fun shapeClampCalls(helper: Method): List<MethodReference> =
    helper.implementation?.instructions?.toList().orEmpty()
        .filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
        .filter { it.returnType == "D" && it.parameterTypes.map(CharSequence::toString) == THREE_DOUBLES }
        .distinctBy { "${it.definingClass}->${it.name}" }

/** The shape clamps among what [helper] calls, each looked up in its class through [lookup]. */
internal fun shapeClamps(helper: Method, lookup: (String) -> ClassDef?): List<Method> =
    shapeClampCalls(helper).mapNotNull { call -> lookup(call.definingClass)?.let { resolveStatic(it, call) } }.filter(::isShapeClamp)

/** Whether [method] is the sizer's shape answer: static (GraphQLStoryAttachment, ?, Z)D. */
internal fun isFeedVideoShaper(method: Method): Boolean {
    val parameters = method.parameterList()
    return AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "D" &&
        parameters.size == 3 && parameters.first() == STORY_ATTACHMENT && parameters.last() == "Z"
}

/** Whether [method] builds the frame's size: static (Point, [sizer], GraphQLStoryAttachment, D, Z) returning an object. */
internal fun isFeedVideoFramer(method: Method, sizer: String): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType.startsWith("L") &&
        method.parameterList() == listOf(POINT, sizer, STORY_ATTACHMENT, "D", "Z")

/** The frame builders of the feed video sizers among [owners], the classes that load [FEED_VIDEO_STYLE]. */
internal fun feedVideoFramers(owners: Iterable<ClassDef>): List<Method> =
    owners.filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .filter { owner -> owner.methods.any(::isFeedVideoShaper) }
        .flatMap { owner -> owner.methods.filter { isFeedVideoFramer(it, owner.type) } }

/** One VideoSize [framer] builds: the constructor call's index, and the registers of the frame's and the video's height. */
internal data class VideoSizeBuild(val index: Int, val frame: Int, val video: Int)

/** Every `VideoSize.<init>(IIIII)` [framer] calls, which takes width, height, scaledWidth, scaledHeight, displayHeight. */
internal fun videoSizeBuilds(framer: Method): List<VideoSizeBuild> =
    framer.implementation?.instructions?.toList().orEmpty().withIndex().mapNotNull { (index, instruction) ->
        if (instruction.opcode != Opcode.INVOKE_DIRECT && instruction.opcode != Opcode.INVOKE_DIRECT_RANGE) return@mapNotNull null
        val called = (instruction as ReferenceInstruction).reference as? MethodReference ?: return@mapNotNull null
        if (called.definingClass != framer.returnType || called.name != "<init>" ||
            called.parameterTypes.map(CharSequence::toString) != FIVE_INTS
        ) return@mapNotNull null
        val registers = when (instruction) {
            is RegisterRangeInstruction -> List(instruction.registerCount) { instruction.startRegister + it }
            is FiveRegisterInstruction -> listOf(instruction.registerC, instruction.registerD, instruction.registerE,
                instruction.registerF, instruction.registerG).take(instruction.registerCount)
            else -> return@mapNotNull null
        }
        // The object itself, then width, height, scaledWidth, scaledHeight, displayHeight.
        VideoSizeBuild(index, registers[2], registers[4])
    }

/**
 * Show feed reels uncropped, for plain feed videos: right before the feed video sizer builds a
 * VideoSize, the extension gets the frame's height and the video's and answers the frame's. Refuses
 * before anything changes.
 */
internal fun BytecodePatchContext.uncropFeedVideoFrames() {
    val framers = feedVideoFramers(classDefByStrings(FEED_VIDEO_STYLE, StringComparisonType.EQUALS))
    val framer = framers.singleOrNull()
        ?: refuseShape("expected one static (Point, sizer, GraphQLStoryAttachment, D, Z) beside \"$FEED_VIDEO_STYLE\", found ${framers.map { it.label() }}")
    val size = classDefByOrNull(framer.returnType)
    if (size == null || size.methods.none { holdsString(it, VIDEO_SIZE_PRINT) }) {
        refuseShape("${framer.label()} returns ${framer.returnType}, which doesn't print \"$VIDEO_SIZE_PRINT\"")
    }
    val builds = videoSizeBuilds(framer)
    if (builds.isEmpty()) refuseShape("${framer.label()} never builds a ${framer.returnType}")
    builds.forEach {
        if (it.frame > 15 || it.video > 15) refuseShape("${framer.label()} keeps a height past what a four-bit invoke reaches")
    }
    val method = mutableClassDefBy(framer.definingClass).findMutableMethodOf(framer)
    for (build in builds.asReversed()) {
        method.addInstructionsAtControlFlowLabel(
            build.index,
            """
                invoke-static { v${build.frame}, v${build.video} }, $FEED_VIDEO_FRAME_HOOK
                move-result v${build.frame}
            """,
        )
    }
}

/*
 * The rich video component's own clamp (#581, still cut down on 0.27.0, 12-06; read from the 589
 * arm64 and armv7 fixtures, 2026-12-07: LX/06F0;->A18, the render of the class that loads
 * FEED_VIDEO_STYLE beside the sizer).
 *
 * - The render reads the video's own shape from its media first (a static (GraphQLMedia)D, LX/06GG;
 *   ->A00, width over height, 0 when either is missing) into a wide pair.
 * - With the story's style info, it clamps that very shape.
 * - Without, it clamps a shape it settled on elsewhere: the component's own float, else the sizer's
 *   VideoSize, replaced by a crop shape from the media's playback info when that gives one
 *   (LX/06GI;->A02's two Doubles). For a 9:16 reel that value can already be 4:5, the server's
 *   minimum, so comparing the clamp's answer with the value it was given found nothing to undo and
 *   the frame stayed 4:5.
 * - On that path the render reuses the media shape's pair for the server's minimum before the clamp
 *   (an earlier 589 download kept it), so the hook reads the shape again from the media object, a
 *   register the render still holds unchanged at every clamp answer it takes.
 * - The hook goes right after each such answer: the extension gets the answer and the media's shape,
 *   and answers the taller within the room. Both pairs go through four locals nothing reads there,
 *   side by side for the range call.
 */

/**
 * Show feed reels uncropped for tall plain feed videos, each hook that can't be placed handed to
 * [warn] with what it leaves as Facebook has it.
 */
internal fun BytecodePatchContext.uncropFeedVideos(warn: (String) -> Unit) {
    try {
        uncropFeedVideoFrames()
    } catch (exception: PatchException) {
        warn("${exception.message}, so Show feed reels uncropped leaves tall feed videos in Facebook's frame.")
    }
    try {
        uncropFeedVideoRender(warn)
    } catch (exception: PatchException) {
        warn("${exception.message}, so Show feed reels uncropped leaves tall feed videos at a shape Facebook settled on.")
    }
}

/** The clamp's answer first, then the media's own shape; the shape to use comes back. */
internal const val FEED_VIDEO_WHOLE_HOOK = "$FEED_REEL_SHAPE->videoShape(DD)D"

internal const val FEED_VIDEO_PREVIEW_HOOK = "$FEED_REEL_SHAPE->previewShape(FD)F"

private const val GRAPHQL_MEDIA = "Lcom/facebook/graphql/model/GraphQLMedia;"

/** Whether [call] reads a media's shape: static (GraphQLMedia)D. */
internal fun isMediaShape(call: MethodReference): Boolean =
    call.returnType == "D" && call.parameterTypes.map(CharSequence::toString) == listOf(GRAPHQL_MEDIA)

/**
 * A shape clamp's answer, moved into [register] at [answer], with the media object the render read
 * the video's own shape from still in [media], and that read, [shape], to ask again.
 */
internal data class MediaClamp(val answer: Int, val register: Int, val media: Int, val shape: MethodReference)

private fun isStaticCall(instruction: Instruction) =
    instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE

/**
 * Each answer of a shape clamp ([isClamp]) in [render] that the media's own shape can be read again
 * beside: [render] asks one static (GraphQLMedia)D and keeps its answer, and the register it handed
 * the media in holds what it held there on every way into the clamp's answer. Nothing may branch to
 * the instruction after the answer, where the hook goes.
 */
internal fun mediaClamps(render: Method, isClamp: (MethodReference) -> Boolean): List<MediaClamp> {
    val code = render.implementation?.instructions?.toList() ?: return emptyList()
    fun called(at: Int) = (code[at] as ReferenceInstruction).reference as? MethodReference
    val shapes = code.indices.filter { at ->
        isStaticCall(code[at]) && called(at)?.let(::isMediaShape) == true && code.getOrNull(at + 1)?.opcode == Opcode.MOVE_RESULT_WIDE
    }
    val shape = shapes.singleOrNull() ?: return emptyList()
    val media = when (val read = code[shape]) {
        is RegisterRangeInstruction -> read.startRegister
        is FiveRegisterInstruction -> read.registerC
        else -> return emptyList()
    }
    val source = render.writersReaching(shape, media)
    val targets = branchTargets(code)
    return code.indices.mapNotNull { at ->
        if (!isStaticCall(code[at]) || called(at)?.let(isClamp) != true) return@mapNotNull null
        if (code.getOrNull(at + 1)?.opcode != Opcode.MOVE_RESULT_WIDE || at + 2 >= code.size || at + 2 in targets) return@mapNotNull null
        if (render.writersReaching(at + 1, media) != source) return@mapNotNull null
        MediaClamp(at + 1, (code[at + 1] as OneRegisterInstruction).registerA, media, called(shape)!!)
    }
}

/** Whether [call] resolves to a shape clamp ([isShapeClamp]). */
private fun BytecodePatchContext.callsShapeClamp(call: MethodReference): Boolean =
    classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) }?.let(::isShapeClamp) == true

/** The methods beside [FEED_VIDEO_STYLE] with a [mediaClamps] answer, each with its owner. */
internal fun BytecodePatchContext.feedVideoRenders(): List<Pair<String, Method>> =
    classDefByStrings(FEED_VIDEO_STYLE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { owner ->
            owner.methods.filter { holdsString(it, FEED_VIDEO_STYLE) && mediaClamps(it) { call -> callsShapeClamp(call) }.isNotEmpty() }
                .map { owner.type to it }
        }

/**
 * The early feed cover (#581). On 589 through 591 the render can build a preview and return
 * before reaching either player clamp. It passes an explicit ratio when supplied, even a square
 * for a tall video. The only preview constructor starts with a Uri and ends in the ratio and
 * two flags. Borrow three adjacent locals only if the player reads the same media object.
 */
private fun feedPreview(render: Method, clamp: MediaClamp): Pair<Int, String>? {
    val code = render.implementation?.instructions?.toList() ?: return null
    val at = (0 until clamp.answer).singleOrNull { index ->
        if (code[index].opcode != Opcode.INVOKE_DIRECT_RANGE) return@singleOrNull false
        val call = (code[index] as ReferenceInstruction).reference as? MethodReference ?: return@singleOrNull false
        val parameters = call.parameterTypes.map(CharSequence::toString)
        call.name == "<init>" && parameters.firstOrNull() == "Landroid/net/Uri;" &&
            parameters.takeLast(3) == listOf("F", "Z", "Z")
    } ?: return null
    val constructor = code[at] as RegisterRangeInstruction
    val ratio = constructor.startRegister + constructor.registerCount - 3
    if (ratio > 0xFF || at in branchTargets(code) ||
        render.writersReaching(at, clamp.media) != render.writersReaching(clamp.answer, clamp.media)
    ) return null
    val busy = render.liveAcrossInjection(at) + setOf(ratio, clamp.media)
    val start = (0..minOf(0xFF - 2, render.localRegisterCount() - 3)).firstOrNull { first ->
        (first..first + 2).none { it in busy }
    } ?: return null
    return at to """
        invoke-static/range { v${clamp.media} .. v${clamp.media} }, ${described(clamp.shape)}
        move-result-wide v${start + 1}
        move/from16 v$start, v$ratio
        invoke-static/range { v$start .. v${start + 2} }, $FEED_VIDEO_PREVIEW_HOOK
        move-result v$ratio
    """
}

/**
 * Show feed reels uncropped, for the rich video component: after each clamp answer its render can
 * read the media's own shape again beside, the extension gets both and answers the shape to use.
 * The two wide pairs go through four locals nothing reads from there on, side by side for the range
 * call. Refuses before anything changes.
 */
internal fun BytecodePatchContext.uncropFeedVideoRender(warn: (String) -> Unit = { throw PatchException(it) }) {
    val renders = feedVideoRenders()
    if (renders.size != 1) {
        refuseShape("expected one method beside \"$FEED_VIDEO_STYLE\" clamping a shape next to the media's own, found ${renders.map { it.second.label() }}")
    }
    val (owner, render) = renders.single()
    val method = mutableClassDefBy(owner).findMutableMethodOf(render)
    val clamps = mediaClamps(method) { call -> callsShapeClamp(call) }
    val preview = feedPreview(method, clamps.firstOrNull() ?: refuseShape("${render.label()} lost its video shape clamp"))
    val locals = method.localRegisterCount()
    val borrowed = clamps.map { clamp ->
        val busy = method.liveAcrossInjection(clamp.answer + 1) + setOf(clamp.register, clamp.register + 1, clamp.media)
        (0..minOf(0xFF - 3, locals - 4)).firstOrNull { start -> (start..start + 3).none { it in busy } }
            ?: refuseShape("${render.label()} has no four free locals beside the clamp answer at ${clamp.answer}")
    }
    for ((clamp, start) in clamps.zip(borrowed).asReversed()) {
        method.addInstructions(
            clamp.answer + 1,
            """
                invoke-static/range { v${clamp.media} .. v${clamp.media} }, ${described(clamp.shape)}
                move-result-wide v${start + 2}
                move-wide/from16 v$start, v${clamp.register}
                invoke-static/range { v$start .. v${start + 3} }, $FEED_VIDEO_WHOLE_HOOK
                move-result-wide v${clamp.register}
            """,
        )
    }
    if (preview == null) {
        warn("${render.label()} has no matching feed preview. Its cover keeps Facebook's shape.")
    } else {
        method.addInstructions(preview.first, preview.second)
    }
}

/*
 * The viewer a feed reel opens in (#688). Read from 589 arm64 (LX/0854;->A00), 590 arm64
 * (LX/082g;->A00) and 590 armv7, 2026-12-12, the same code on all three.
 *
 * - One static helper, traced as UPDATE_SIZE_AND_TRANSLATION, sizes and places every player view
 *   Facebook's video resizer handles. It gets the video's size and its container's from the size
 *   helper Fill the screen with reels hooks, asks where the video goes (DERIVE_TRANSLATION, a pair
 *   of Floats it unboxes), sets the view's layout height to the video's, and hands the second Float
 *   to View.setTranslationY (or animates translationY to it).
 * - In the viewer a feed reel opens in, the page starts at the window's top under the status bar and
 *   ends at the comment box, so the status bar covers most of the black over a centered video (75 of
 *   113 pixels on the S22) and the video looks low.
 * - The hook goes right after that distance is unboxed, so both the plain and the animated way take
 *   the answer: the extension gets the view, the distance and the video's height and answers the
 *   distance to use. Everything else stays Facebook's.
 */

/** Kept literal. How the player resizer traces the pass that sizes and places a player view. */
internal const val UPDATE_SIZE_AND_TRANSLATION = "VideoResizeUtils.updateSizeAndTranslation"

/** The player view, how far down its container Facebook puts it and the video's height; the distance to use comes back. */
internal const val FEED_REEL_VIEWER_HOOK = "$FEED_REEL_SHAPE->viewerTop(Landroid/view/View;FI)F"

private const val VIEW = "Landroid/view/View;"

private const val LAYOUT_PARAMS = "Landroid/view/ViewGroup\$LayoutParams;"

/**
 * Where the viewer hook goes in the resizer: at [at], right after the distance is read into [y],
 * with the player view in [view] and the video's height, the one the resizer gives the view's
 * layout, in [height].
 */
internal data class ViewerPlacement(val at: Int, val view: Int, val y: Int, val height: Int)

/**
 * The viewer hook's place in [method]: its one View.setTranslationY(F), whose distance a single
 * move-result writes on every way there, and its one write of a layout's height. The view and the
 * height have to hold, right after that move-result, what they hold where the resizer uses them,
 * nothing may branch onto the hook's place, and every register has to sit low enough for a plain
 * invoke. Null otherwise.
 */
internal fun viewerPlacement(method: Method): ViewerPlacement? {
    val code = method.implementation?.instructions?.toList() ?: return null
    fun reference(at: Int) = (code[at] as? ReferenceInstruction)?.reference
    val sets = code.indices.filter { at ->
        code[at].opcode == Opcode.INVOKE_VIRTUAL && (reference(at) as? MethodReference)?.let {
            it.definingClass == VIEW && it.name == "setTranslationY" && it.returnType == "V" &&
                it.parameterTypes.map(CharSequence::toString) == listOf("F")
        } == true
    }
    val set = sets.singleOrNull() ?: return null
    val call = code[set] as FiveRegisterInstruction
    val view = call.registerC
    val y = call.registerD
    val read = method.writersReaching(set, y).singleOrNull()?.takeIf { it >= 0 && code[it].opcode == Opcode.MOVE_RESULT } ?: return null
    val at = read + 1
    if (at >= code.size || at in branchTargets(code)) return null
    val heights = code.indices.filter { at ->
        code[at].opcode == Opcode.IPUT && (reference(at) as? FieldReference)?.let {
            it.definingClass == LAYOUT_PARAMS && it.name == "height" && it.type == "I"
        } == true
    }
    val heightSet = heights.singleOrNull() ?: return null
    val height = (code[heightSet] as TwoRegisterInstruction).registerA
    if (method.writersReaching(at, height).toSet() != method.writersReaching(heightSet, height).toSet()) return null
    if (method.writersReaching(at, view).toSet() != method.writersReaching(set, view).toSet()) return null
    if (listOf(view, y, height).any { it > 15 }) return null
    return ViewerPlacement(at, view, y, height)
}

/**
 * Show feed reels uncropped, for the viewer a feed reel opens in: right after the player resizer
 * reads how far down a video goes, the extension gets the view, that distance and the video's height
 * and answers the distance to use. Refuses before anything changes.
 */
internal fun BytecodePatchContext.evenFeedReelViewer() {
    val resizers = classDefByStrings(UPDATE_SIZE_AND_TRANSLATION, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { owner -> owner.methods.filter { holdsString(it, UPDATE_SIZE_AND_TRANSLATION) } }
    val resizer = resizers.singleOrNull()
        ?: refuseShape("expected one method holding \"$UPDATE_SIZE_AND_TRANSLATION\", found ${resizers.map { it.label() }}")
    val place = viewerPlacement(resizer)
        ?: refuseShape("${resizer.label()} doesn't read the distance it hands View.setTranslationY where the view and the video's height can go with it")
    val method = mutableClassDefBy(resizer.definingClass).findMutableMethodOf(resizer)
    method.addInstructions(
        place.at,
        """
            invoke-static { v${place.view}, v${place.y}, v${place.height} }, $FEED_REEL_VIEWER_HOOK
            move-result v${place.y}
        """,
    )
}
