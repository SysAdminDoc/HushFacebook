/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.ads.affiliate.writesRegister
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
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
 * the extension. It has to stay the video's shape to the end and sit low enough for a plain invoke.
 * Throws, naming what differs, otherwise.
 */
internal fun feedReelVideoRegister(helper: Method): Int {
    val implementation = helper.implementation ?: refuseShape("${helper.label()} has no body")
    // Static, so the parameters fill the top registers, one each since none is wide.
    val video = implementation.registerCount - 1
    if (video > 15) refuseShape("${helper.label()} keeps the video's shape in v$video, past what a four-bit invoke reaches")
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
 * Show feed reels uncropped, off by default: every return of the feed reel's frame helper hands
 * Facebook's shape and the video's own to the extension, which answers with the one to draw.
 * Refuses before anything changes.
 */
internal fun BytecodePatchContext.uncropFeedReels() {
    val helpers = feedReelShapers(classDefByStrings(FEED_REEL_SPEC, StringComparisonType.EQUALS))
    val helper = helpers.singleOrNull()
        ?: refuseShape("expected one static (FbUserSession, ?, ?, ?, F)F beside \"$FEED_REEL_SPEC\", found ${helpers.map { it.label() }}")
    val video = feedReelVideoRegister(helper)
    val method = mutableClassDefBy(helper.definingClass).findMutableMethodOf(helper)
    val returns = method.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN }.map { it.index }
    for (index in returns.asReversed()) {
        val answer = method.getInstruction<OneRegisterInstruction>(index).registerA
        method.addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static { v$answer, v$video }, $FEED_REEL_SHAPE_HOOK
                move-result v$answer
            """,
        )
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
 * Two hooks, both under Show feed reels uncropped: every return of the clamp hands its answer and
 * the value it was given to the extension, and every VideoSize the framer builds hands its height
 * and the video's height to the extension first.
 */

/** The clamp's answer first, then the shape it was given; the shape to return comes back. */
internal const val FEED_VIDEO_CLAMP_HOOK = "$FEED_REEL_SHAPE->clamp(DD)D"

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

/**
 * The register holding [clamp]'s first parameter, the shape it's given, which every return hands to
 * the extension beside its answer. It has to stay that shape to the end and, as a pair, sit low
 * enough for a plain invoke, and so does every answer. Throws, naming what differs, otherwise.
 */
internal fun shapeClampValueRegister(clamp: Method): Int {
    val implementation = clamp.implementation ?: refuseShape("${clamp.label()} has no body")
    // Static with three doubles, so the parameters are the top six registers.
    val value = implementation.registerCount - 6
    if (value < 0 || value + 1 > 15) refuseShape("${clamp.label()} keeps its shape in v$value, past what a four-bit invoke reaches")
    val instructions = implementation.instructions.toList()
    if (instructions.any { writesRegister(it, value) || writesRegister(it, value + 1) }) {
        refuseShape("${clamp.label()} overwrites its shape in v$value")
    }
    val returns = instructions.filter { it.opcode == Opcode.RETURN_WIDE }
    if (returns.isEmpty()) refuseShape("${clamp.label()} never returns a shape")
    returns.forEach {
        val answer = (it as OneRegisterInstruction).registerA
        if (answer + 1 > 15) refuseShape("${clamp.label()} returns v$answer, past what a four-bit invoke reaches")
    }
    return value
}

/**
 * Show feed reels uncropped, for plain feed videos: every return of Facebook's shape clamp, the one
 * the feed reel's frame helper asks, hands the answer and the shape it was given to the extension,
 * which answers with the one to use. Refuses before anything changes.
 */
internal fun BytecodePatchContext.uncropFeedVideoShapes() {
    val helper = feedReelShapers(classDefByStrings(FEED_REEL_SPEC, StringComparisonType.EQUALS)).singleOrNull()
        ?: refuseShape("expected one static (FbUserSession, ?, ?, ?, F)F beside \"$FEED_REEL_SPEC\" to find the shape clamp")
    val clamps = shapeClamps(helper) { classDefByOrNull(it) }
    val clamp = clamps.singleOrNull()
        ?: refuseShape("expected one static (DDD)D holding 16:9 called by ${helper.label()}, found ${clamps.map { it.label() }}")
    val value = shapeClampValueRegister(clamp)
    val method = mutableClassDefBy(clamp.definingClass).findMutableMethodOf(clamp)
    val returns = method.implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_WIDE }.map { it.index }
    for (index in returns.asReversed()) {
        val answer = method.getInstruction<OneRegisterInstruction>(index).registerA
        method.addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static { v$answer, v${answer + 1}, v$value, v${value + 1} }, $FEED_VIDEO_CLAMP_HOOK
                move-result-wide v$answer
            """,
        )
    }
}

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
