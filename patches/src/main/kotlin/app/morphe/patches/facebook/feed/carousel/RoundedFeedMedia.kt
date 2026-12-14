/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.carousel

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patches.facebook.layout.theme.COMPONENT_HOST
import app.morphe.patches.facebook.layout.theme.isHostDraw

/*
 * Rounded feed photos and videos (#690). Facebook has no rounded look for feed media to turn on, so
 * the extension clips the frame a post's media sits in with a rounded outline. That frame is a Litho
 * host, Litho reuses hosts for every part of a post, and the frame holds no view of its own to hook
 * (a photo is a drawable Litho mounts, a video Facebook's player several hosts down). So every host
 * hands itself over as it draws, and the extension rounds the ones on a post's media frame path.
 *
 * Read from 589.0.0.103.55 and 590.1.0.55.111 (arm64 and armeabi-v7a, 2026-12-14): the hook site is
 * Litho's own ComponentHost and its final dispatchDraw(Canvas), names Redex keeps on every build, so
 * nothing here is a per-build member name. The S22's view trees the extension walks are in its
 * class comment.
 */

/** Gets each Litho host before it draws, for Rounded feed photos and videos. */
internal const val ROUNDED_MEDIA_FRAME = "Lapp/morphe/extension/facebook/feed/RoundedFeedMedia;->frame(Landroid/view/ViewGroup;)V"

/**
 * Hands the host to the extension first thing in its dispatchDraw. The host is p0, untouched at
 * the first instruction, and the call writes no register, so nothing after it changes.
 */
internal fun hookRoundedMedia() {
    val host = mutableClassDefByOrNull(COMPONENT_HOST) ?: throw PatchException("$PATCH: this build has no Litho $COMPONENT_HOST")
    val draws = host.methods.filter(::isHostDraw)
    val draw = draws.singleOrNull()
        ?: throw PatchException("$PATCH: expected $COMPONENT_HOST to declare one dispatchDraw(Canvas), found ${draws.size}")
    draw.addInstructions(0, "invoke-static/range { p0 .. p0 }, $ROUNDED_MEDIA_FRAME")
}
