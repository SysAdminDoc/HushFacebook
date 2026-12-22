/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.pip

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.downloads.reel.moreSheet
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.media.backgroundplay.nextReelBindingPatch
import app.morphe.patches.facebook.media.framestep.VIEW
import app.morphe.patches.facebook.media.framestep.VIEW_GROUP
import app.morphe.patches.facebook.media.framestep.grootAttaches
import app.morphe.patches.facebook.media.framestep.playerViewFields
import app.morphe.patches.facebook.media.resume.safeSeeks
import app.morphe.patches.facebook.media.taptoplay.GROOT_PLAY
import app.morphe.patches.facebook.media.taptoplay.grootPauses
import app.morphe.patches.facebook.media.taptoplay.grootPlays
import app.morphe.patches.facebook.media.taptoplay.innerPause
import app.morphe.patches.facebook.media.taptoplay.playerControlsPatch
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.misc.extension.requireParameterIntact
import app.morphe.patches.facebook.misc.extension.requireThisIntact
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.reels.PlayerRead
import app.morphe.patches.facebook.reels.VIDEO_COMPLETE_ANCHOR
import app.morphe.patches.facebook.reels.playerRead
import app.morphe.patches.facebook.reels.videoCompletes
import app.morphe.patches.facebook.search.branchTarget
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.executeResources
import app.morphe.util.findMutableMethodOf
import app.morphe.util.readOnly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

internal const val PATCH = "Picture-in-picture"

internal fun org.w3c.dom.Document.enableStoryWindow() {
    val activities = getElementsByTagName("activity")
    for (index in 0 until activities.length) {
        val activity = activities.item(index) as org.w3c.dom.Element
        if (activity.getAttribute("android:name") == "com.facebook.stories.viewer.activity.StoryViewerActivity") {
            activity.setAttribute("android:supportsPictureInPicture", "true")
        }
    }
}

private val storyWindowPatch = patch {
    executeResources {
        document("AndroidManifest.xml").use { it.enableStoryWindow() }
    }
}

/** The Reels viewer's picture-in-picture surface. Only ReelsPipUtil loads it, in 577, 580 and 581. */
internal const val PIP_SURFACE = "fb_shorts_viewer_pip"

/** Two player origins the Reels viewer's arming step turns down by name, held together nowhere else. */
internal const val AI_STYLES_DRAFTS = "ai_styles_drafts"
internal const val REELS_VIEWER = "fb_shorts_viewer"

internal const val ACTIVITY = "Landroid/app/Activity;"
internal const val RECT = "Landroid/graphics/Rect;"
internal const val RATIONAL = "Landroid/util/Rational;"
internal const val PIP_PARAMS = "Landroid/app/PictureInPictureParams;"
internal const val PIP_PARAMS_BUILDER = "Landroid/app/PictureInPictureParams\$Builder;"

internal const val PICTURE_IN_PICTURE = "Lapp/morphe/extension/facebook/media/PictureInPicture;"

internal const val ALLOWED = "$PICTURE_IN_PICTURE->allowed($ACTIVITY)Z"

internal const val REFUSED = "$PICTURE_IN_PICTURE->refused()Z"

internal const val SURFACE_ALLOWED = "$PICTURE_IN_PICTURE->surfaceAllowed()Z"

/** The extension's hook first in the Reels viewer's arming step, handed the video id it arms for (#715). */
internal const val ARMING_FOR = "$PICTURE_IN_PICTURE->armingFor(Ljava/lang/String;)V"

/** The extension's answer for the video id the arming step read from the reel's data, null with none (#715). */
internal const val ARMING_VIDEO = "$PICTURE_IN_PICTURE->armingVideo(Ljava/lang/String;)Ljava/lang/String;"

internal const val WIDE_FITS = "$PICTURE_IN_PICTURE->wideFits(I)Z"

internal const val WINDOW_SHAPE = "$PICTURE_IN_PICTURE->window($RATIONAL)$RATIONAL"

/** The float bits of 1000f, which ReelsPipUtil's shape check divides a reel's thousandths by. */
internal const val THOUSAND_FLOAT_BITS = 0x447a0000

internal const val ARMED = "$PICTURE_IN_PICTURE->armed(${ACTIVITY}Ljava/lang/Object;[Ljava/lang/Object;)V"

/** The extension's stub the patch fills with a call of [REARM_HELPER]. */
internal const val REARM_STUB = "rearm"

/** Helpers the patch adds to ReelsPipUtil: one hands the arming's arguments over, one arms again with them. */
internal const val ARMING_HELPER = "hushfacebookPipArming"
internal const val REARM_HELPER = "hushfacebookPipRearm"

/** The window's shape for the next reel's aspect, or null for a shape Facebook arms no window for. */
internal const val SHAPE = "$PICTURE_IN_PICTURE->shape(D)$RATIONAL"

internal const val DISARMED = "$PICTURE_IN_PICTURE->disarmed()V"

internal const val PLAYER_PLAYING = "$PICTURE_IN_PICTURE->playerPlaying(Ljava/lang/Object;)V"

internal const val PLAYER_PAUSED = "$PICTURE_IN_PICTURE->playerPaused(Ljava/lang/Object;)V"
internal const val STORY_INTERRUPTS = "StoryViewerInterruptManager.refreshInterruptState"
internal const val STORY_PAUSE = "$PICTURE_IN_PICTURE->keepStoryPlaying(Ljava/lang/Object;)Z"

internal const val KEEP_PLACE = "$PICTURE_IN_PICTURE->keepPlace(Ljava/lang/Object;Ljava/lang/Object;I)Z"

internal const val PLAYER_ENDED = "$PICTURE_IN_PICTURE->playerEnded(Ljava/lang/Object;)V"

internal const val SET_ASIDE = "$PICTURE_IN_PICTURE->setAside()Z"

/** The window's viewer: the container it opens in, and the config it opens with. */
internal const val VIEWER_CONTAINER = "reels_pip_container"
internal const val VIEWER_CONFIG = "Lcom/facebook/video/reels/pip/ui/ReelsPipViewerConfig;"
internal const val FRAGMENT_ACTIVITY = "Landroidx/fragment/app/FragmentActivity;"
internal const val FRAGMENT = "Landroidx/fragment/app/Fragment;"

/** The tag of the window viewer's fragment, which Facebook looks it up by as the window closes. */
internal const val VIEWER_FRAGMENT = "REELS_PIP_FRAGMENT"
internal const val WINDOW_NEXT_REEL = "Lapp/morphe/extension/facebook/media/WindowNextReel;"
internal const val CLOSE_VIEWER_STUB = "closeViewer"
internal const val OPEN_VIEWER_STUB = "openViewer"
internal const val CLOSE_VIEWER_HELPER = "hushCloseViewer"
internal const val OPEN_VIEWER_HELPER = "hushOpenViewer"
/** The extension's stub the patch fills with a write of ReelsPipUtil's armed player, through [VIEWER_PLAYER_HELPER] (#626). */
internal const val VIEWER_PLAYER_STUB = "viewerPlayer"
internal const val VIEWER_PLAYER_HELPER = "hushViewerPlayer"
/** The extension's stub the patch fills with the player's own sizing of its video (#750). */
internal const val RESIZE_VIDEO_STUB = "resizeVideo"

/** The trace name of the one method that sizes a player's video and moves it to its page's middle, a kept literal. */
internal const val VIDEO_SIZER = "VideoResizeUtils.updateSizeAndTranslation"

internal const val VIEWER_ID = "$PICTURE_IN_PICTURE->viewerId(${ACTIVITY}I)I"

/** The Watch topic feed's fragment is the one class holding this error text, in its engagement-state check. */
internal const val TOPIC_FEED = "isEngagementState(): Topic Params is null"

/** Facebook's MobileConfig reader. The class keeps its name; its methods are renamed, so a call is told by its shape. */
internal const val PIP_MOBILE_CONFIG = "Lcom/facebook/mobileconfig/factory/MobileConfigUnsafeContext;"

internal const val IMMERSIVE_ALLOWED = "$PICTURE_IN_PICTURE->immersiveAllowed(Z)Z"

/**
 * The Video tab's deep-dive surface, named by the one method that arms the window for the Video
 * tab, next to the server flag that lets that surface keep it.
 */
internal const val VIDEO_TAB_SURFACE = "UNIFIED_PLAYER_VDD_IN_WARION"

internal const val HOME_GATE_ALLOWED = "$PICTURE_IN_PICTURE->homeGateAllowed(Z)Z"

internal const val HOME_FLAG_ALLOWED = "$PICTURE_IN_PICTURE->homeFlagAllowed(Z)Z"

internal const val HIDING = "$PICTURE_IN_PICTURE->hiding($VIEW)V"

internal const val SHOWN_AGAIN = "$PICTURE_IN_PICTURE->shownAgain(${VIEW}I)V"

/**
 * A playing reel keeps going in a small window when you leave Facebook. Facebook ships
 * picture-in-picture for its Reels viewer (ReelsPipUtil: 581 `LX/BB6;`) behind server flags, at two
 * gates. The Reels viewer of the video tab first asks a gate of its own whether its surface has
 * picture-in-picture (581 `LX/Arj;->A01`), then ReelsPipUtil's check whether the activity may use
 * it: Android 12 or later, a server flag or a preference of Facebook's, the phone's feature and a
 * memory check. The patch puts the extension first in both; its yes returns true, and Facebook's
 * own code then sets the window's shape and Android's auto-enter. The activities the viewer plays
 * in already declare picture-in-picture in Facebook's manifest. With the switch off the check says
 * no: Facebook turns the window on by itself for some accounts, from a server flag or a switch in
 * its own Media settings, and every arming asks the check first (#252, #256).
 *
 * The arming step (590 arm64 `LX/06sy;->A02`, its only caller the Reels viewer's fragment) is handed
 * the video id of the reel on screen, looks that reel's data up by it in the viewer's map of the
 * data it loaded (`LX/06Rd;->A00`), and reads the video id back out of the data (`LX/04CJ;->A08`).
 * With no data that read is null and the step disarms, so a reel the viewer has no data for, as a
 * reel shared in a group can open, never floated (#715). The rest of the step already takes a reel
 * with no data: its ad checks answer no and its shape is 9:16. The extension is handed the id first
 * thing in the step and answers the read after it, the step's own id where the read is null
 * ([videoIdRead]), so the player for that id is armed.
 *
 * Facebook arms the window once as the viewer opens, and turns auto-enter off and on as that one
 * player pauses and plays, through a runnable ReelsPipUtil posts (581 `LX/Ciq;`). A swipe pauses
 * that player for good and starts the next reel's without arming again, so after one swipe
 * auto-enter stays off. The extension hears ReelsPipUtil arm and disarm, and FbGrootPlayer play (at
 * its trace, after Tap to play's gate) and pause. While the window is armed, it sets Facebook's
 * runnable aside and turns auto-enter off while the reel on screen, the player that started last,
 * is paused, and back on when a reel plays. A reel other than the armed one gets the window armed
 * again, through a helper the patch adds to ReelsPipUtil, with Facebook's own arguments and that
 * reel's player, so the window plays the reel on screen. Its shape is that reel's own, from the
 * aspect its video params carry (581 `LX/5AT;`, their one double), checked the way the arming step
 * checks the aspect it reads, from 1 by 2.39 up to 2.39 by 1; the extension keeps a reel of another
 * shape out of the window (#126). Facebook's own check of that shape (585 `LX/09OS;->A0B`, the
 * util's static (int) -> boolean dividing the thousandths it gets by 1000f) stops at square, so a
 * landscape reel opened no window at all. The extension goes first in it and says yes up to
 * Android's widest window, 2.39 to one (#418). Every arming and change of auto-enter builds the
 * window's params in one static method of the util (585 `LX/09OS;->A00`, (Rect, Rational, List,
 * boolean) -> PictureInPictureParams), which widened any shape past square to 2.39. A window wider
 * than tall also turns Facebook's screen landscape, and Facebook then opened its video modal (the
 * Watch topic feed, `target_fragment` 562, entry point FEED_INLINE_VIDEO_TAPPED) over the window,
 * a spinner where the reel should be and a black page back full screen. The extension goes first
 * in that builder and hands it a square shape for anything wider, which it keeps.
 *
 * In the window, Facebook's viewer (581 `LX/g7h;`) gives its container a new view id, and its
 * fragment finds the container by that id from the top of the screen. A React Native view can
 * already hold it (Marketplace's root holds 1, the first id Android hands out), and the viewer then
 * opens inside the hidden main screen at no size, which leaves the window black. The extension
 * swaps an id a view holds for a free one.
 *
 * Facebook's full-screen Watch viewer (the Watch topic feed fragment: 581 `LX/Anv;`) arms the same
 * window itself in onResume, behind a server flag of its own, for a video in its engagement state.
 * The flag is the MobileConfig read nearest before that onResume's call of ReelsPipUtil's check (it
 * reads the same in 577, 580 and 581, as the move-result before an if-eqz), and the extension
 * answers it. Facebook's own code then arms the window for the video on screen, and the rest here
 * treats it like any other arming. Its onStop disarm is left behind the same flag, still
 * Facebook's: a screen leaving with the video paused is held by the pause hook, and an immersive
 * screen that closes takes its window arming with it.
 *
 * The Video tab (video_home) arms the window too, as you scroll its videos, in one method of its
 * data controller (581 `LX/84s;->A0J`), the one loading [VIDEO_TAB_SURFACE] that calls
 * ReelsPipUtil's check. Its questions before it arms, in order:
 * - its own copy of the Reels viewer's surface gate, inlined: the same fetch of the surface's
 *   settings (581 `LX/Cr0;->CKK()`) and the same two lambda cases (581 39 and 40, 580 165 and 166,
 *   577 178 and 179), reading one server flag in the Video tab's Reels and another elsewhere. From
 *   586 there are no cases: the gate and its copy call one settings method for the answer. A no
 *   skips the arming. The patch already answers the gate itself, so the extension answers the copy.
 * - Android 12, an activity, ReelsPipUtil's check (answered first by the extension already).
 * - For the deep-dive surface, a flag in the same MobileConfig config as the Reels arming's ad and
 *   live flags (581 0x10107b2 slot 5, 580 0x10107b6 slot 5, 577 0x10107bb slot 5). A no disarms.
 *   The extension answers it. 588 moved the surface's compare and this flag into a method of the
 *   arming's class ([surfaceFlagChecks]), which answers yes for any other surface, so there the
 *   extension answers that method's result.
 * - An ad (one with ad info: disarmed unless it's an affiliate ad, `is_affiliate_ad`, and that
 *   config's slot 12 says yes), a live video (`if_video_broadcast.is_live_streaming` disarms unless
 *   slot 8 says yes), no video id, a shape picture-in-picture can't take. These stay Facebook's,
 *   so ads and live videos still arm no window, the way the Reels viewer leaves them.
 * Facebook's own code then arms the window for the video on screen, and the rest here treats that
 * arming like any other: a paused video is held by the pause hook.
 *
 * The window's viewer hides every view of the screen but its own container as it opens, and back
 * from the window Facebook's picture-in-picture handler (583 `LX/kNn;->A09`) shows every one of
 * them again, whatever it was before. Among them are the spots for views Facebook builds only once
 * shown (ViewStubs), and showing one builds it: the reel viewer got Facebook Flex's switcher bar,
 * a purple button over the top right of the reel, and four more views it never shows (#126). The
 * extension hears each view hidden and keeps how it showed, and the handler's call that shows it
 * again goes through the extension, which puts that back.
 *
 * The handler opens that viewer around the armed player's video view (588 `LX/05mn;->FjY()`, the
 * one View it asks the player for) and opens nothing when there's none, leaving the whole screen,
 * comment bar and all, squeezed into the window. A video opened full screen from the feed or a
 * Page's reels grid plays in a player of its own there, but Facebook arms the window for the player
 * it played in before, which let go of its view: the Watch viewer arms Facebook's front player as it
 * resumes, and the step scheduling each arming (588 `LX/0DYo;->A07`, updatePiPParams) then skips
 * every later ask for the same video. A moment after each arming the extension asks the armed
 * player for its view the handler's way, and when there's none it arms the window again for the
 * player that last played, if that one has a view on the armed screen (#495).
 *
 * A reel floating from the full-screen viewer has the viewer at the root of the window's task, and a
 * link opened from another app starts that viewer for its page: Android only brought the reel back.
 * A link that builds Facebook's main screen under its page cleared the window's task instead. The
 * extension looks at each start first thing in Facebook's launch step (583 `LX/0Oe;->A01`), the
 * static method every start passes with its context and intent, and gives those two kinds a task of
 * their own (#126).
 *
 * A reel's More sheet gets a Picture-in-picture row while the window is armed on its screen, and
 * its tap opens the window at once (#44). A second switch, Only from a reel's More menu, keeps
 * auto-enter off so that row is the only way in; the extension does that part.
 *
 * In the default selection with its switch off: it changes what leaving Facebook does.
 */
@Suppress("unused")
val pictureInPicturePatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Picture-in-picture",
    description = "Keeps reels and videos from the Reels and Video tabs, or full screen, playing in a small " +
        "window when you leave Facebook, so you can watch while using another app. Needs Android 12 or later. " +
        "Starts off. Turn it on in Hushfacebook settings > Video and audio.",
) {
    category("Playback")
    dependsOn(settingsPatch, nextReelBindingPatch, playerControlsPatch, storyWindowPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        val check = findPipCheck()
        val step = findArmingStep(check)
        val gate = findSurfaceGate(step)
        val player = findPlayer()
        val playerEnd = findPlayerEnd(player)
        val storyInterrupt = classDefByStrings(STORY_INTERRUPTS, StringComparisonType.EQUALS)
            .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
            .flatMap(::storyInterrupts).singleOrNull() ?: refuse("expected one Story interruption manager")
        val arming = findArming(check, player.play.definingClass)
        val videoParams = videoParamsCall(step, arming, player.play.definingClass)
            ?: refuse("${step.definingClass}->${step.name} asks the player for none of ${arming.name}'s arguments")
        val disarms = findDisarms(check)
        val stateChange = findStateChange(check)
        val opening = findViewerOpening()
        val topic = findTopicFlag(check)
        val home = findHome(check, gate, disarms)
        applyPipCheck(check)
        applySurfaceGate(gate)
        // A reel the viewer has no data for, like one shared in a group, arms by its video id (#715).
        try {
            applyArmingVideo(step, videoIdRead(step, disarms) ?: refuse("${step.definingClass}->${step.name} reads no video id on its way to a disarm"))
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a reel the Reels viewer has no data for, like one shared in a group, opens no window.")
        }
        // Landscape reels in a square window (#418); without both hooks they open none, as Facebook
        // has them, since a wide window brings Facebook's video modal up over it.
        try {
            val shape = findShapeCheck(check, step)
            applyWindowShape(findParamsBuilder(check))
            applyShapeCheck(shape)
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so landscape reels open no window.")
        }
        applyArming(arming, player.play.definingClass, videoParams)
        // Arming for the player that played once the armed one has no video view (#495); the window opens without it.
        try {
            fillVideoView(player.play.definingClass, findVideoViewCall(player.play.definingClass))
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a video opened full screen from the feed may put the whole screen in the window.")
        }
        disarms.forEach { applyDisarm(it) }
        applyPlayer(player)
        applyStoryInterrupt(storyInterrupt)
        applyPlayerEnd(playerEnd)
        // Without the view, every player that plays is the reel on screen, as before (#126).
        try {
            fillPlayerView(playerViewField(player))
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so the window may follow the reel Facebook readies next to the one on screen.")
        }
        applyStateChange(stateChange)
        applyViewerId(opening)
        applyTopicFlag(topic)
        applyHome(home)
        // Found once: the restore below changes the show it's found by.
        val restore = try {
            findScreenRestore(opening)
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a reel back from the window may show Facebook's switcher button " +
                "and a reel in the window can't go on to the next one.")
            null
        }
        // Showing the screen back from the window as it was (#126); the window works without it.
        if (restore != null) try {
            applyScreenRestore(restore)
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a reel back from the window may show Facebook's switcher button.")
        }
        // The window going on to the next reel (#578); without it a reel in the window plays over and over, as Facebook has it.
        if (restore != null) try {
            fillWindowViewer(findWindowViewerClose(restore.shower), opening)
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a reel in the window can't go on to the next one.")
        }
        // The next reel's video in the window's viewer (#626); without it the window keeps the reel that ended, which plays again.
        try {
            fillViewerPlayer(findArmedPlayerField(arming, player.play.definingClass))
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a reel in the window can't go on to the next one.")
        }
        // The window's reels sized for their full page once it closes (#750); without it one keeps the size of a page behind the window till a swipe.
        try {
            fillVideoResize(findVideoResize(player.play.definingClass))
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a reel back from the window may show at the top of the screen until you swipe.")
        }
        // A page started while a reel floats gets a task of its own (#126); the window works without it.
        try {
            applyOwnTask(findLaunchStep())
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a link opened while a reel floats may bring the reel back instead of its page.")
        }
        // The More sheet row (#44). The fixture tests hold it on every declared build; on another
        // one, leaving Facebook still opens the window, so a miss here is a warning.
        try {
            addPictureInPictureRow(moreSheet(PATCH))
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so reels get no Picture-in-picture row in their More sheet.")
        }
        enableStatus("pictureInPicture")
    }
}

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

private fun Method.calls(): List<MethodReference> = implementation?.instructions?.toList().orEmpty().mapNotNull { instruction ->
    if (!instruction.opcode.name.startsWith("invoke")) null
    else (instruction as? ReferenceInstruction)?.reference as? MethodReference
}

private fun MethodReference.parameterList(): List<String> = parameterTypes.map(CharSequence::toString)

/**
 * Whether [method] is ReelsPipUtil's check: the activity first, a boolean back, asking for the
 * phone's feature. Up to 586 it takes the activity alone; 587 (0CrA.A0Q) adds the session and a
 * Function0, and its (Activity) methods read the arming flag (A0P) or a cached feature answer (A0R).
 */
internal fun isPipCheck(method: Method): Boolean =
    method.returnType == "Z" && method.parameterTypes.firstOrNull()?.toString() == ACTIVITY &&
        method.calls().any { it.name == "hasSystemFeature" && it.definingClass == "Landroid/content/pm/PackageManager;" }

/** Whether [call] is a call of ReelsPipUtil's [check]. */
private fun callsCheck(call: MethodReference, check: Method): Boolean =
    call.definingClass == check.definingClass && call.name == check.name && call.returnType == "Z" &&
        call.parameterList() == check.parameterTypes.map(CharSequence::toString)

/** ReelsPipUtil, the one class loading [PIP_SURFACE], and its one check. Changes nothing. */
internal fun findPipCheck(): Method {
    val utils = classDefByStrings(PIP_SURFACE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    val util = utils.singleOrNull() ?: refuse("expected one class loading \"$PIP_SURFACE\", found ${utils.size}")
    val checks = util.methods.filter(::isPipCheck)
    return checks.singleOrNull()
        ?: refuse("${util.type} has ${checks.size} (Activity) -> boolean checks asking for the phone's feature, expected 1")
}

/** Whether [method] is the Reels viewer's arming step: both origins' names, and a call of [check]. */
internal fun isArmingStep(method: Method, check: Method): Boolean =
    holdsString(method, AI_STYLES_DRAFTS) && holdsString(method, REELS_VIEWER) &&
        method.calls().any { callsCheck(it, check) }

/**
 * The surface gate: the arming step's first static call of a method of its own class that takes
 * one of the step's own arguments and answers a boolean. Changes nothing.
 */
internal fun surfaceGateCall(arming: Method): MethodReference? {
    val arguments = arming.parameterTypes.map(CharSequence::toString).filter { it.startsWith("L") && it != ACTIVITY }
    return arming.implementation?.instructions?.toList().orEmpty().firstNotNullOfOrNull { instruction ->
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        call?.takeIf {
            instruction.opcode.name.startsWith("invoke-static") && it.definingClass == arming.definingClass &&
                it.returnType == "Z" && it.parameterList().size == 1 && it.parameterList()[0] in arguments
        }
    }
}

/** The Reels viewer's one arming step. Changes nothing. */
internal fun findArmingStep(check: Method): Method {
    val steps = classDefByStrings(AI_STYLES_DRAFTS, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { holder -> holder.methods.filter { isArmingStep(it, check) } }
    return steps.singleOrNull()
        ?: refuse("expected one step loading \"$AI_STYLES_DRAFTS\" and \"$REELS_VIEWER\" that calls the check, found ${steps.size}")
}

/** The Reels viewer's surface gate, found from its arming step. Changes nothing. */
internal fun findSurfaceGate(arming: Method): Method {
    val call = surfaceGateCall(arming)
        ?: refuse("${arming.definingClass}->${arming.name} calls no gate of its own class on one of its arguments")
    val holder: ClassDef = classDefBy(call.definingClass)
    return holder.methods.singleOrNull {
        it.name == call.name && it.parameterTypes.map(CharSequence::toString) == call.parameterList() &&
            it.returnType == "Z" && AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null
    } ?: refuse("${call.definingClass}->${call.name} isn't a static gate with a body")
}

/**
 * The extension goes first in the check, handed the activity through the range form, which names
 * any register. Its yes returns true from v0, free at the method's start. Otherwise it's asked
 * again, and with the switch off its yes returns false: Facebook turns this window on by itself for
 * some accounts, and every one of its armings asks this check first (#252, #256). Anything else
 * runs Facebook's check as it was.
 */
internal fun applyPipCheck(check: Method) {
    val method = mutableClassDefBy(check.definingClass).findMutableMethodOf(check)
    method.requireLocals(PATCH, 1)
    val activity = if (AccessFlags.STATIC.isSet(method.accessFlags)) "p0" else "p1"
    method.addInstructions(
        0,
        """
            invoke-static/range { $activity .. $activity }, $ALLOWED
            move-result v0
            if-eqz v0, :refused
            const/4 v0, 0x1
            return v0
            :refused
            invoke-static { }, $REFUSED
            move-result v0
            if-eqz v0, :facebook
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("facebook", method.getInstruction(0)),
    )
}

/** The extension goes first in the surface gate the same way. Its yes, already 1 in v0, returns. */
internal fun applySurfaceGate(gate: Method) {
    val method = mutableClassDefBy(gate.definingClass).findMutableMethodOf(gate)
    method.requireLocals(PATCH, 1)
    method.addInstructions(
        0,
        """
            invoke-static { }, $SURFACE_ALLOWED
            move-result v0
            if-eqz v0, :facebook
            return v0
        """,
        ExternalLabel("facebook", method.getInstruction(0)),
    )
}

/**
 * The arming step's read of the reel's video id from the reel's data (590 arm64 `LX/04CJ;->A08`,
 * index 47), whose null turns the window off: [at] is the static call taking one object and
 * answering a String, its move-result-object right after puts it in [register], and an if-eqz of
 * that register right after jumps, past constant loads, to a call of one of [disarms].
 * [parameter] is the step's one String parameter, the video id it looked the data up by.
 */
internal class VideoIdRead(val at: Int, val register: Int, val parameter: Int)

/** The arming step's [VideoIdRead], or null when the step has no such read or no one String parameter. Changes nothing. */
internal fun videoIdRead(step: Method, disarms: List<Method>): VideoIdRead? {
    val parameter = step.parameterTypes.map(CharSequence::toString).withIndex()
        .filter { it.value == "Ljava/lang/String;" }.singleOrNull()?.index ?: return null
    val code = step.implementation?.instructions?.toList().orEmpty()
    fun disarmsAt(index: Int): Boolean {
        val landing = (index until code.size).firstOrNull { code[it].opcode !in CONSTANT_LOADS } ?: return false
        val call = (code[landing] as? ReferenceInstruction)?.reference as? MethodReference ?: return false
        return disarms.any { it.definingClass == call.definingClass && it.name == call.name && it.shape() == call.parameterList() }
    }
    val reads = code.indices.filter { index ->
        val call = (code[index] as? ReferenceInstruction)?.reference as? MethodReference
        call != null && code[index].opcode in STATIC_CALLS && call.returnType == "Ljava/lang/String;" &&
            call.parameterList().size == 1 && call.parameterList()[0].startsWith("L") &&
            index + 2 < code.size && code[index + 1].opcode == Opcode.MOVE_RESULT_OBJECT &&
            code[index + 2].opcode == Opcode.IF_EQZ &&
            (code[index + 2] as OneRegisterInstruction).registerA == (code[index + 1] as OneRegisterInstruction).registerA &&
            branchTarget(code, index + 2)?.let(::disarmsAt) == true
    }
    val at = reads.singleOrNull() ?: return null
    return VideoIdRead(at, (code[at + 1] as OneRegisterInstruction).registerA, parameter)
}

private val CONSTANT_LOADS = setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST)
private val STATIC_CALLS = setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)

/**
 * The step hands the extension its video id first thing, and its read of the id from the reel's
 * data goes through the extension, whose answer goes back into the same register before Facebook's
 * null test (#715). The id is read at the step's start, before anything can reuse its register.
 * Refuses when a jump lands on the step's start or on the null test, where the hooks go in.
 */
internal fun applyArmingVideo(step: Method, read: VideoIdRead) {
    val method = mutableClassDefBy(step.definingClass).findMutableMethodOf(step)
    val test = method.implementation!!.instructions[read.at + 2] as BuilderInstruction
    if (test.location.labels.isNotEmpty()) refuse("${step.definingClass}->${step.name} jumps onto its video id's null test")
    if ((method.implementation!!.instructions[0] as BuilderInstruction).location.labels.isNotEmpty()) {
        refuse("${step.definingClass}->${step.name} has a jump back to its start")
    }
    val answer = if (read.register < 16) "invoke-static { v${read.register} }, $ARMING_VIDEO"
    else "invoke-static/range { v${read.register} .. v${read.register} }, $ARMING_VIDEO"
    method.addInstructions(
        read.at + 2,
        """
            $answer
            move-result-object v${read.register}
        """,
    )
    val id = step.parameterRegister(read.parameter)
    method.addInstructions(0, "invoke-static/range { $id .. $id }, $ARMING_FOR")
}

/** Whether [method] is ReelsPipUtil's shape check: static (int) -> boolean, dividing by 1000f. */
internal fun isShapeCheck(method: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Z" &&
        method.parameterTypes.map(CharSequence::toString) == listOf("I") &&
        method.implementation?.instructions?.any { (it as? NarrowLiteralInstruction)?.narrowLiteral == THOUSAND_FLOAT_BITS } == true

/**
 * ReelsPipUtil's shape check, the one [isShapeCheck] of [check]'s class, which the arming [step]
 * asks with the reel's thousandths before it arms. Changes nothing.
 */
internal fun findShapeCheck(check: Method, step: Method): Method {
    val util = classDefBy(check.definingClass)
    val shapes = util.methods.filter(::isShapeCheck)
    val shape = shapes.singleOrNull()
        ?: refuse("${util.type} has ${shapes.size} static (int) -> boolean checks dividing by a thousand, expected 1")
    val asked = step.calls().any {
        it.definingClass == shape.definingClass && it.name == shape.name && it.parameterList() == listOf("I") && it.returnType == "Z"
    }
    if (!asked) refuse("${step.definingClass}->${step.name} doesn't ask ${shape.definingClass}->${shape.name} for the reel's shape")
    return shape
}

/**
 * The extension goes first in the shape check, handed the reel's thousandths. Its yes, for a reel
 * wider than square that Android's window still takes, returns true from v0, free at the method's
 * start. Anything else runs Facebook's check as it was (#418).
 */
internal fun applyShapeCheck(shape: Method) {
    val method = mutableClassDefBy(shape.definingClass).findMutableMethodOf(shape)
    method.requireLocals(PATCH, 1)
    method.addInstructions(
        0,
        """
            invoke-static/range { p0 .. p0 }, $WIDE_FITS
            move-result v0
            if-eqz v0, :facebook
            const/4 v0, 0x1
            return v0
        """,
        ExternalLabel("facebook", method.getInstruction(0)),
    )
}

/**
 * Whether [method] is ReelsPipUtil's builder of the window's params: static (Rect, Rational, List,
 * boolean) -> PictureInPictureParams, setting the builder's aspect ratio.
 */
internal fun isParamsBuilder(method: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == PIP_PARAMS &&
        method.shape() == listOf(RECT, RATIONAL, "Ljava/util/List;", "Z") &&
        method.calls().any { it.definingClass == PIP_PARAMS_BUILDER && it.name == "setAspectRatio" }

/** ReelsPipUtil's one params builder, in [check]'s class. Changes nothing. */
internal fun findParamsBuilder(check: Method): Method {
    val util = classDefBy(check.definingClass)
    val builders = util.methods.filter(::isParamsBuilder)
    return builders.singleOrNull()
        ?: refuse("${util.type} has ${builders.size} static (Rect, Rational, List, boolean) params builders, expected 1")
}

/**
 * The extension goes first in the params builder, handed the window's shape, and the builder goes
 * on with the shape it hands back: square for anything wider (#418).
 */
internal fun applyWindowShape(builder: Method) {
    val method = mutableClassDefBy(builder.definingClass).findMutableMethodOf(builder)
    method.addInstructions(
        0,
        """
            invoke-static/range { p1 .. p1 }, $WINDOW_SHAPE
            move-result-object p1
        """,
    )
}

/**
 * FbGrootPlayer's play and the pause every other pause hands on to, the two Tap to play gates, and
 * the seek every seek goes through.
 */
internal class Player(val play: Method, val pause: Method, val seek: Method)

/** FbGrootPlayer's play, inner pause and static seek. Changes nothing. */
internal fun findPlayer(): Player {
    val plays = classDefByStrings(GROOT_PLAY, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap(::grootPlays)
    val play = plays.singleOrNull() ?: refuse("expected one player play holding \"$GROOT_PLAY\", found ${plays.size}")
    val owner = classDefBy(play.definingClass)
    val pauses = grootPauses(owner, play.parameterTypes.single().toString())
    val pause = innerPause(pauses)
        ?: refuse("expected one pause in ${owner.type} that every other one hands on to, found ${pauses.size} pauses")
    val seeks = safeSeeks(owner, play.parameterTypes.single().toString())
    val seek = seeks.singleOrNull() ?: refuse("expected one static seek in ${owner.type}, found ${seeks.size}")
    return Player(play, pause, seek)
}

private fun Method.shape() = parameterTypes.map(CharSequence::toString)

private val DISARM_SHAPES = setOf(listOf(ACTIVITY), listOf(ACTIVITY, "Z"))

/**
 * Whether [method] is ReelsPipUtil's arming: it takes an activity, the window's place and its shape
 * first, [player] among the rest, and hands a PictureInPictureParams on. The step that only
 * schedules it takes the same arguments and hands none on.
 */
internal fun isArming(method: Method, player: String): Boolean =
    method.shape().take(3) == listOf(ACTIVITY, RECT, RATIONAL) && player in method.shape() &&
        method.calls().any { PIP_PARAMS in it.parameterList() }

/** ReelsPipUtil's one arming, in the class of [check]. Changes nothing. */
internal fun findArming(check: Method, player: String): Method {
    val armings = classDefBy(check.definingClass).methods.filter { isArming(it, player) }
    return armings.singleOrNull()
        ?: refuse("${check.definingClass} has ${armings.size} armings handing on a window's parameters, expected 1")
}

/**
 * Whether [method] is one of ReelsPipUtil's disarms: (Activity) -> void, building auto-enter params
 * of its own. 587 gave one of them a boolean after the activity (0CrA.A0O on arm64).
 */
internal fun isDisarm(method: Method): Boolean =
    method.returnType == "V" && method.shape() in DISARM_SHAPES &&
        method.calls().any { it.definingClass == PIP_PARAMS_BUILDER && it.name == "setAutoEnterEnabled" }

/** ReelsPipUtil's disarms, at least one. Changes nothing. */
internal fun findDisarms(check: Method): List<Method> =
    classDefBy(check.definingClass).methods.filter(::isDisarm).ifEmpty { refuse("${check.definingClass} has no disarm") }

/**
 * The call by which the arming step asks the player for the video's own arguments to the arming
 * (581 `LX/5EG;->C1z()LX/4sv;`): no arguments, on [player], answering one of [arming]'s other
 * argument types. Changes nothing.
 */
internal fun videoParamsCall(step: Method, arming: Method, player: String): VideoParams? {
    val others = arming.shape().filter { it != player }
    val calls = step.implementation?.instructions?.toList().orEmpty().mapNotNull { instruction ->
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        call?.takeIf {
            instruction.opcode.name.startsWith("invoke-virtual") || instruction.opcode.name.startsWith("invoke-interface")
        }?.takeIf { it.definingClass == player && it.parameterTypes.isEmpty() && it.returnType in others }
            ?.let { VideoParams(it, if (instruction.opcode.name.startsWith("invoke-interface")) "interface" else "virtual") }
    }
    return calls.distinctBy { it.call.toString() }.singleOrNull()
}

/** The player's call answering the video's own arguments to the arming, and how it's invoked. */
internal class VideoParams(val call: MethodReference, val kind: String)

/** How a capture boxes and a replay unboxes the arguments the arming takes that aren't objects. */
private val boxes = mapOf("I" to ("Ljava/lang/Integer;" to "intValue"), "Z" to ("Ljava/lang/Boolean;" to "booleanValue"))

/**
 * The aspect the video params of type [params] carry: the class's one instance double, the video's
 * width to its height. Null without exactly one.
 */
internal fun aspectField(params: ClassDef): FieldReference? =
    params.fields.filter { it.type == "D" && !AccessFlags.STATIC.isSet(it.accessFlags) }.singleOrNull()

/**
 * Only a successful setPictureInPictureParams publishes both the activity and the player. The
 * reference itself is new on every arm, even if the same player was already in the static field.
 */
private fun inlineOwnerFields(arming: Method, player: String): Pair<FieldReference, FieldReference>? {
    val code = arming.implementation?.instructions?.toList() ?: return null
    fun call(at: Int) = (code[at] as? ReferenceInstruction)?.reference as? MethodReference
    fun write(type: String) = code.indices.singleOrNull { at ->
        val op = code[at]
        op.opcode == Opcode.SPUT_OBJECT && ((op as ReferenceInstruction).reference as? FieldReference)?.let {
            it.definingClass == arming.definingClass && it.type == type
        } == true
    }
    val weak = "Ljava/lang/ref/WeakReference;"
    val screenAt = write(weak) ?: return null
    val ownerAt = write(player) ?: return null
    if (screenAt < 5 || ownerAt <= screenAt ||
        (code[ownerAt] as OneRegisterInstruction).registerA != arming.parameterRegisterNumber(4)) return null
    val setAt = (0 until screenAt - 2).singleOrNull { at ->
        call(at)?.let { it.definingClass == arming.definingClass &&
            it.parameterList() == listOf(ACTIVITY, PIP_PARAMS) && it.returnType == "Z" } == true
    } ?: return null
    val setter = code[setAt] as? FiveRegisterInstruction ?: return null
    // The activity's weak reference comes from a helper through 589, and is made here on 591.
    val screen = if (code[screenAt - 1].opcode == Opcode.INVOKE_DIRECT) {
        val made = code[screenAt - 1] as FiveRegisterInstruction
        made.registerD.takeIf {
            call(screenAt - 1)?.toString() == "$weak-><init>(Ljava/lang/Object;)V" &&
                made.registerC == (code[screenAt] as OneRegisterInstruction).registerA
        }
    } else {
        (code[screenAt - 2] as? FiveRegisterInstruction)?.registerC?.takeIf {
            code[screenAt - 1].opcode == Opcode.MOVE_RESULT_OBJECT && call(screenAt - 2)?.returnType == weak
        }
    } ?: return null
    if (code[setAt + 1].opcode != Opcode.MOVE_RESULT || code[setAt + 2].opcode != Opcode.IF_EQZ ||
        setter.registerC != screen) return null
    val failure = code[setAt + 2] as OffsetInstruction
    if (failure.codeOffset < (setAt + 2..ownerAt).sumOf { code[it].codeUnits }) return null
    fun field(at: Int) = (code[at] as ReferenceInstruction).reference as FieldReference
    return field(ownerAt) to field(screenAt)
}

private fun fillInlineOwner(owner: FieldReference, screen: FieldReference) {
    val name = "hushfacebookPipInlineOwner"
    val read = """
        sget-object v0, $owner
        if-ne v0, p0, :missing
        sget-object v0, $screen
        return-object v0
        :missing
        const/4 v0, 0x0
        return-object v0
    """
    mutableClassDefBy(owner.definingClass).methods.add(helper(owner.definingClass, name, listOf(OBJECT_TYPE), 2, read, OBJECT_TYPE))
    val stub = mutableClassDefBy(PICTURE_IN_PICTURE).methods.single {
        it.name == "inlineOwner" && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.shape() == listOf(OBJECT_TYPE) && it.returnType == OBJECT_TYPE
    }
    stub.addInstructions(
        0,
        """
            invoke-static { p0 }, ${owner.definingClass}->$name($OBJECT_TYPE)$OBJECT_TYPE
            move-result-object p0
            return-object p0
        """,
    )
}

/**
 * The arming first hands its activity, its player and all its arguments to the extension, through
 * a helper with registers of its own. A second helper arms again with those arguments for another
 * player, that player's own video arguments and the shape the extension's [SHAPE] gives for that
 * video's aspect, answering whether it armed: a shape Facebook arms no window for arms nothing. The
 * extension's [REARM_STUB] calls it and answers the same.
 */
internal fun applyArming(arming: Method, player: String, video: VideoParams) {
    if (!AccessFlags.STATIC.isSet(arming.accessFlags)) refuse("${arming.definingClass}->${arming.name} isn't static")
    val shape = arming.shape()
    shape.filter { !it.startsWith("L") && !it.startsWith("[") && it !in boxes }.forEach {
        refuse("${arming.definingClass}->${arming.name} takes a $it, which the capture has no box for")
    }
    val playerAt = shape.indexOf(player)
    val paramsAt = shape.indexOf(video.call.returnType)
    val rationalAt = shape.indexOf(RATIONAL)
    val kind = video.kind
    val videoParams = video.call
    val params = classDefBy(video.call.returnType)
    val sessionType = "Lcom/facebook/auth/usersession/FbUserSession;"
    val session = params.fields.singleOrNull {
        it.type == sessionType && !AccessFlags.STATIC.isSet(it.accessFlags) && AccessFlags.PUBLIC.isSet(it.accessFlags)
    }
    val window = listOf(ACTIVITY, RECT, RATIONAL, sessionType, player, params.type, "Ljava/lang/Integer;",
        "Ljava/lang/Long;", "Ljava/lang/String;", "Ljava/util/List;", "I")
    val published = if (shape == window) inlineOwnerFields(arming, player) else null
    if (session != null && published != null) {
        fillInlineOwner(published.first, published.second)
        val reader = mutableClassDefBy(PICTURE_IN_PICTURE).methods.single {
            it.name == "inlineSession" && AccessFlags.STATIC.isSet(it.accessFlags) &&
                it.shape() == listOf("Ljava/lang/Object;") && it.returnType == "Ljava/lang/Object;"
        }
        reader.addInstructions(
            0,
            """
                check-cast p0, $player
                invoke-$kind { p0 }, $videoParams
                move-result-object p0
                if-eqz p0, :empty
                iget-object p0, p0, $session
                :empty
                return-object p0
            """,
        )
    } else {
        patchLog.warning("$PATCH: the Watch window changed, so a feed or story video keeps its usual behavior")
    }
    val aspect = aspectField(params)
        ?: refuse("${video.call.returnType} doesn't hold one aspect double")
    // The replay's aspect takes the two registers after the arguments, and its reads take 4-bit registers.
    if (shape.size + 1 > 15) refuse("${arming.definingClass}->${arming.name} takes ${shape.size} arguments, too many to replay")
    val util = mutableClassDefBy(arming.definingClass)
    val parameters = shape.joinToString("")

    // Locals v0 (the array), v1 (an index) and v2 (a boxed value), then the arming's arguments.
    val capture = buildString {
        appendLine("const/16 v1, ${shape.size}")
        appendLine("new-array v0, v1, [Ljava/lang/Object;")
        shape.forEachIndexed { at, type ->
            appendLine("const/16 v1, $at")
            val box = boxes[type]
            if (box == null) {
                appendLine("aput-object p$at, v0, v1")
            } else {
                appendLine("invoke-static/range { p$at .. p$at }, ${box.first}->valueOf($type)${box.first}")
                appendLine("move-result-object v2")
                appendLine("aput-object v2, v0, v1")
            }
        }
        appendLine("move-object/from16 v1, p0")
        appendLine("move-object/from16 v2, p$playerAt")
        appendLine("invoke-static { v1, v2, v0 }, $ARMED")
        appendLine("return-void")
    }
    util.methods.add(helper(arming.definingClass, ARMING_HELPER, shape, 3 + shape.size, capture))
    util.findMutableMethodOf(arming).addInstruction(
        0,
        "invoke-static/range { p0 .. p${shape.size - 1} }, ${arming.definingClass}->$ARMING_HELPER($parameters)V",
    )

    // Locals v0 to v(n-1) (the arguments), then vn (an index) and vn, vn+1 (the aspect, once the index
    // is done with); p0 the captured arguments, p1 the player.
    val index = "v${shape.size}"
    val wide = shape.size
    val replay = buildString {
        shape.forEachIndexed { at, type ->
            when (at) {
                playerAt -> {
                    appendLine("move-object/from16 v$at, p1")
                    appendLine("check-cast v$at, $type")
                }
                paramsAt, rationalAt -> Unit
                else -> {
                    appendLine("const/16 $index, $at")
                    appendLine("aget-object v$at, p0, $index")
                    val box = boxes[type]
                    if (box == null) {
                        appendLine("check-cast v$at, $type")
                    } else {
                        appendLine("check-cast v$at, ${box.first}")
                        appendLine("invoke-virtual/range { v$at .. v$at }, ${box.first}->${box.second}()$type")
                        appendLine("move-result v$at")
                    }
                }
            }
        }
        appendLine("invoke-$kind/range { v$playerAt .. v$playerAt }, $videoParams")
        appendLine("move-result-object v$paramsAt")
        appendLine("iget-wide v$wide, v$paramsAt, $aspect")
        appendLine("invoke-static/range { v$wide .. v${wide + 1} }, $SHAPE")
        appendLine("move-result-object v$rationalAt")
        appendLine("if-eqz v$rationalAt, :unfit")
        appendLine("invoke-static/range { v0 .. v${shape.size - 1} }, ${arming.definingClass}->${arming.name}($parameters)V")
        appendLine("const/4 v$wide, 0x1")
        appendLine("return v$wide")
        appendLine(":unfit")
        appendLine("const/4 v$wide, 0x0")
        appendLine("return v$wide")
    }
    val replayShape = listOf("[Ljava/lang/Object;", "Ljava/lang/Object;")
    util.methods.add(helper(arming.definingClass, REARM_HELPER, replayShape, shape.size + 4, replay, "Z"))

    val stub = mutableClassDefBy(PICTURE_IN_PICTURE).methods.singleOrNull {
        it.name == REARM_STUB && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Z" && it.shape() == replayShape
    } ?: refuse("$PICTURE_IN_PICTURE has no static boolean $REARM_STUB(Object[], Object)")
    // d8 gives the stub no locals of its own, so the answer goes back in p0, used by then.
    stub.addInstructions(
        0,
        """
            invoke-static { p0, p1 }, ${arming.definingClass}->$REARM_HELPER([Ljava/lang/Object;Ljava/lang/Object;)Z
            move-result p0
            return p0
        """,
    )
}

/** A public static helper on [owner] answering [returns], with [registers] registers in all, running [smali]. */
private fun helper(
    owner: String,
    name: String,
    parameters: List<String>,
    registers: Int,
    smali: String,
    returns: String = "V",
) = ImmutableMethod(
    owner,
    name,
    parameters.map { ImmutableMethodParameter(it, null, null) },
    returns,
    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(registers),
).toMutable().apply { addInstructions(0, smali) }

/** The extension's stub the patch fills with the handler's own call for the armed player's view. */
internal const val VIDEO_VIEW_STUB = "videoView"

/**
 * The calls [holders] make on [player] that take nothing and answer a View. In the classes loading
 * [VIEWER_CONTAINER] that's the one call by which Facebook's window handler asks the armed player
 * for the view its video shows in (588 `LX/05mn;->FjY()`), returning with no viewer opened when
 * there's none.
 */
internal fun videoViewCalls(holders: List<ClassDef>, player: String): List<MethodReference> = holders
    .flatMap { it.methods }
    .flatMap { it.calls() }
    .filter { it.definingClass == player && it.parameterTypes.isEmpty() && it.returnType == VIEW }
    .distinctBy { it.toString() }

/** The handler's one call for the armed player's view. Changes nothing. */
internal fun findVideoViewCall(player: String): MethodReference {
    val holders = classDefByStrings(VIEWER_CONTAINER, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    val calls = videoViewCalls(holders, player)
    return calls.singleOrNull()
        ?: refuse("expected the classes loading \"$VIEWER_CONTAINER\" to ask $player for one view, found ${calls.map { it.name }}")
}

/**
 * Fills the extension's video view stub with [call]: a moment after each arming, the extension asks
 * the armed player for its video view as the handler will, and arms the window again for the player
 * that last played when there's none (#495).
 */
internal fun fillVideoView(player: String, call: MethodReference) {
    val stub = mutableClassDefBy(PICTURE_IN_PICTURE).methods.singleOrNull {
        it.name == VIDEO_VIEW_STUB && it.returnType == VIEW && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.shape() == listOf("Ljava/lang/Object;")
    } ?: refuse("$PICTURE_IN_PICTURE has no static $VIEW $VIDEO_VIEW_STUB(Object)")
    val kind = if (AccessFlags.INTERFACE.isSet(classDefBy(player).accessFlags)) "interface" else "virtual"
    stub.addInstructions(
        0,
        """
            check-cast p0, $player
            invoke-$kind { p0 }, $call
            move-result-object p0
            return-object p0
        """,
    )
}

/** Each disarm tells the extension first. */
internal fun applyDisarm(disarm: Method) {
    mutableClassDefBy(disarm.definingClass).findMutableMethodOf(disarm).addInstruction(0, "invoke-static { }, $DISARMED")
}

/** Where the Story viewer adds a reason to its set of interruptions and tells the player. */
internal fun storyInterrupts(owner: ClassDef): List<Method> = owner.methods.filter { method ->
    !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
        method.shape().singleOrNull()?.startsWith("L") == true && method.calls().any {
            it.name == "add" && it.definingClass.startsWith("Ljava/util/") &&
                it.parameterList() == listOf("Ljava/lang/Object;") && it.returnType == "Z"
        } && method.calls().any { call ->
            call.definingClass == owner.type && owner.methods.any {
                it.name == call.name && it.shape() == call.parameterList() && holdsString(it, STORY_INTERRUPTS)
            }
        }
}

internal fun applyStoryInterrupt(method: Method) {
    val interrupt = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
    interrupt.requireLocals(PATCH, 1)
    interrupt.addInstructions(
        0,
        """
            invoke-static/range { p1 .. p1 }, $STORY_PAUSE
            move-result v0
            if-eqz v0, :facebook
            return-void
        """,
        ExternalLabel("facebook", interrupt.getInstruction(0)),
    )
}

/**
 * The pause tells the extension first. The play tells it right after its trace, behind anything a
 * patch put in front, so a start Tap to play holds back isn't heard as playing. The seek asks it
 * first, and a yes drops the seek.
 */
internal fun applyPlayer(player: Player) {
    val owner = mutableClassDefBy(player.play.definingClass)
    owner.findMutableMethodOf(player.pause).addInstruction(0, "invoke-static/range { p0 .. p0 }, $PLAYER_PAUSED")
    val seek = owner.findMutableMethodOf(player.seek)
    seek.requireLocals(PATCH, 1)
    seek.addInstructions(
        0,
        """
            invoke-static/range { p0 .. p2 }, $KEEP_PLACE
            move-result v0
            if-eqz v0, :facebook
            return-void
        """,
        ExternalLabel("facebook", seek.getInstruction(0)),
    )
    val play = owner.findMutableMethodOf(player.play)
    val trace = play.implementation!!.instructions.indexOfFirst {
        ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == GROOT_PLAY
    }
    if (trace < 0) refuse("${play.definingClass}->${play.name} no longer loads \"$GROOT_PLAY\"")
    play.requireThisIntact(PATCH, listOf(trace + 1))
    play.addInstruction(trace + 1, "invoke-static/range { p0 .. p0 }, $PLAYER_PLAYING")
}

/** Facebook's end-of-video step and its read of the player, as the reel binding finds them. */
internal class PlayerEnd(val step: Method, val read: PlayerRead)

/**
 * The end-of-video step (585 `LX/05iS;->Ina`) of [player]. A reel's loop puts it back at its start
 * by the same seek the seek hook drops as the screen returns, and comes from inside this step, so
 * the seek hook can't go in without it.
 */
internal fun findPlayerEnd(player: Player): PlayerEnd {
    val holders = classDefByStrings(VIDEO_COMPLETE_ANCHOR, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val step = videoCompletes(holders).singleOrNull()
        ?: refuse("expected one method holding \"$VIDEO_COMPLETE_ANCHOR\", found ${videoCompletes(holders).size}")
    val read = playerRead(holders.single { it.type == step.definingClass }, step)
        ?: refuse("${step.definingClass} keeps no single player that ${step.name} reads from this")
    if (read.field.type != player.play.definingClass) {
        refuse("${step.definingClass}->${step.name} reads a ${read.field.type}, not the player ${player.play.definingClass}")
    }
    return PlayerEnd(step, read)
}

/** The end-of-video step hands the extension its player right after reading it. Changes nothing else. */
internal fun applyPlayerEnd(end: PlayerEnd) {
    val register = end.read.register
    mutableClassDefBy(end.step.definingClass).findMutableMethodOf(end.step)
        .addInstruction(end.read.at + 1, "invoke-static/range { v$register .. v$register }, $PLAYER_ENDED")
}

/** The extension's stub the patch fills with a read of the player's view. */
internal const val PLAYER_VIEW_STUB = "playerView"

/**
 * The view FbGrootPlayer's video is attached to (582 `LX/58B;->A04`), as Frame step finds it: the
 * one public ViewGroup field of the player that its static attach holding
 * "FbGrootPlayer.attachPlayerViewInternal" writes. Changes nothing.
 */
internal fun playerViewField(player: Player): FieldReference {
    val owner = classDefBy(player.play.definingClass)
    val attach = grootAttaches(owner).singleOrNull()
        ?: refuse("expected one static attach in ${owner.type} holding the attach trace, found ${grootAttaches(owner).size}")
    val fields = playerViewFields(owner, attach)
    val field = fields.singleOrNull()
        ?: refuse("expected the attach to write one $VIEW_GROUP field of ${owner.type}, found ${fields.map { it.name }}")
    if (!AccessFlags.PUBLIC.isSet(owner.accessFlags) ||
        owner.fields.none { it.name == field.name && AccessFlags.PUBLIC.isSet(it.accessFlags) }
    ) {
        refuse("${owner.type}->${field.name} isn't public, so the extension can't read it")
    }
    return field
}

/**
 * Fills the extension's view stub with a read of [field]: a play from a player whose video is off
 * screen, the reel Facebook readies next to the one on screen, then leaves the window alone (#126).
 */
internal fun fillPlayerView(field: FieldReference) {
    val stub = mutableClassDefBy(PICTURE_IN_PICTURE).methods.singleOrNull {
        it.name == PLAYER_VIEW_STUB && it.returnType == VIEW_GROUP && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")
    } ?: refuse("$PICTURE_IN_PICTURE has no static $VIEW_GROUP $PLAYER_VIEW_STUB(Object)")
    stub.addInstructions(
        0,
        """
            check-cast p0, ${field.definingClass}
            iget-object p0, p0, ${field.definingClass}->${field.name}:$VIEW_GROUP
            return-object p0
        """,
    )
}

/** The types ReelsPipUtil builds from an activity and a boolean: the runnable its state change posts. */
internal fun stateRunnables(util: ClassDef): Set<String> = util.methods.flatMap { method ->
    method.calls().filter { it.name == "<init>" && it.parameterList() == listOf(ACTIVITY, "Z") }.map { it.definingClass }
}.toSet()

/** Whether [method] is a run() handing the window's parameters to ReelsPipUtil's setter in [util]. */
internal fun isStateChange(method: Method, util: String): Boolean =
    method.name == "run" && method.parameterTypes.isEmpty() && method.returnType == "V" &&
        method.calls().any { it.definingClass == util && it.parameterList() == listOf(ACTIVITY, PIP_PARAMS) }

/** The run() of the one runnable ReelsPipUtil posts when its player's state turns auto-enter off or on. Changes nothing. */
internal fun findStateChange(check: Method): Method {
    val types = stateRunnables(classDefBy(check.definingClass))
    val type = types.singleOrNull() ?: refuse("${check.definingClass} builds ${types.size} (Activity, boolean) objects, expected 1")
    val runs = classDefBy(type).methods.filter { isStateChange(it, check.definingClass) }
    return runs.singleOrNull() ?: refuse("$type has ${runs.size} run() handing the window's parameters on, expected 1")
}

/** The runnable asks the extension first. Its yes returns before Facebook sets anything. */
internal fun applyStateChange(run: Method) {
    val method = mutableClassDefBy(run.definingClass).findMutableMethodOf(run)
    method.requireLocals(PATCH, 1)
    method.addInstructions(
        0,
        """
            invoke-static { }, $SET_ASIDE
            move-result v0
            if-eqz v0, :facebook
            return-void
        """,
        ExternalLabel("facebook", method.getInstruction(0)),
    )
}

/** Whether [call] is View.generateViewId(). */
private fun isNewViewId(call: MethodReference?): Boolean =
    call != null && call.definingClass == "Landroid/view/View;" && call.name == "generateViewId" && call.parameterTypes.isEmpty()

/** Whether [method] opens the window's viewer: (FragmentActivity, ReelsPipViewerConfig), giving its container a new view id. */
internal fun isViewerOpening(method: Method): Boolean =
    method.returnType == "V" && method.parameterTypes.map(CharSequence::toString) == listOf(FRAGMENT_ACTIVITY, VIEWER_CONFIG) &&
        method.calls().any(::isNewViewId)

/** The one opening of the window's viewer, in the class loading [VIEWER_CONTAINER] (581 `LX/g7h;`). Changes nothing. */
internal fun findViewerOpening(): Method {
    val openings = classDefByStrings(VIEWER_CONTAINER, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { holder -> holder.methods.filter(::isViewerOpening) }
    return openings.singleOrNull()
        ?: refuse("expected one (FragmentActivity, ReelsPipViewerConfig) opening loading \"$VIEWER_CONTAINER\", found ${openings.size}")
}

/**
 * The viewer's new view id goes through the extension before its container takes it. The viewer's
 * fragment finds its container by that id from the top of the screen, and a React Native view
 * already holding it wins, which puts the viewer inside the hidden main screen at no size.
 */
internal fun applyViewerId(opening: Method) {
    val method = mutableClassDefBy(opening.definingClass).findMutableMethodOf(opening)
    val instructions = method.implementation!!.instructions.toList()
    val call = instructions.indexOfFirst { isNewViewId((it as? ReferenceInstruction)?.reference as? MethodReference) }
    val result = instructions.getOrNull(call + 1)
    if (result?.opcode != Opcode.MOVE_RESULT) refuse("${method.definingClass}->${method.name} doesn't keep its new view id")
    val id = (result as OneRegisterInstruction).registerA
    val activity = method.parameterRegisterNumber(0)
    if (id > 15 || activity > 15) refuse("${method.definingClass}->${method.name} keeps its activity or new view id past v15")
    method.requireParameterIntact(PATCH, 0, listOf(call + 2))
    method.addInstructions(
        call + 2,
        """
            invoke-static { v$activity, v$id }, $VIEWER_ID
            move-result v$id
        """,
    )
}

/**
 * Where the Watch topic feed's onResume asks its picture-in-picture flag: the index of the
 * move-result of the last MobileConfig boolean read before its call of [check], when an if-eqz
 * follows it. 581 read it through the reader's static (Object, long) helper, 582 calls the
 * reader's (long) method on the context itself, and 591 asks it through a helper [resolve] finds
 * ([isFlagRead]), so each form counts. Changes nothing.
 */
internal fun topicFlagAt(onResume: Method, check: Method, resolve: (MethodReference) -> Method? = ::flagHelper): Int {
    val code = onResume.implementation?.instructions?.toList().orEmpty()
    val asked = code.indexOfFirst { instruction ->
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        call != null && instruction.opcode.name.startsWith("invoke") && call.definingClass == check.definingClass &&
            callsCheck(call, check)
    }
    if (asked < 0) return -1
    val read = (asked - 1 downTo 0).firstOrNull { isFlagRead(code[it], resolve) } ?: return -1
    val result = code.getOrNull(read + 1)
    if (result?.opcode != Opcode.MOVE_RESULT || code.getOrNull(read + 2)?.opcode != Opcode.IF_EQZ) return -1
    return read + 1
}

/** The Watch topic feed's onResume and the move-result of its flag. Changes nothing. */
internal class TopicFlag(val onResume: Method, val result: Int)

/** The one Watch topic feed fragment's onResume, found by the text of its engagement-state check. Changes nothing. */
internal fun findTopicFlag(check: Method): TopicFlag {
    val topics = classDefByStrings(TOPIC_FEED, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    val topic = topics.singleOrNull() ?: refuse("expected one class holding \"$TOPIC_FEED\", found ${topics.size}")
    val resumes = topic.methods.filter { it.name == "onResume" && it.parameterTypes.isEmpty() && it.returnType == "V" }
    val resume = resumes.singleOrNull() ?: refuse("${topic.type} has ${resumes.size} onResume(), expected 1")
    val at = topicFlagAt(resume, check)
    if (at < 0) refuse("${topic.type}->onResume reads no MobileConfig flag in front of if-eqz before it asks ${check.name}")
    return TopicFlag(resume, at)
}

/**
 * The flag's answer goes through the extension before the branch reads it, so the viewer arms its
 * window for the video on screen with Facebook's own code. The register is the move-result's own,
 * a local, and the range form names it wherever it is.
 */
internal fun applyTopicFlag(topic: TopicFlag) {
    val method = mutableClassDefBy(topic.onResume.definingClass).findMutableMethodOf(topic.onResume)
    val result = method.implementation!!.instructions.toList()[topic.result] as OneRegisterInstruction
    val register = result.registerA
    if (register >= method.localRegisterCount()) refuse("${method.definingClass}->${method.name} reads its flag into a parameter register")
    method.addInstructions(
        topic.result + 1,
        """
            invoke-static/range { v$register .. v$register }, $IMMERSIVE_ALLOWED
            move-result v$register
        """,
    )
}

/** Whether [instruction] calls ReelsPipUtil's [check]. */
private fun asksCheck(instruction: Instruction, check: Method): Boolean {
    val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    return instruction.opcode.name.startsWith("invoke") && call.definingClass == check.definingClass &&
        callsCheck(call, check)
}

/** The static a flag read names, for [isFlagRead]. */
private fun flagHelper(call: MethodReference): Method? = classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) }

/**
 * Whether [helper] only casts its first parameter to Facebook's reader and answers the reader's
 * (long) -> boolean call on it, as 591's outlined read does (arm64 `LX/01Br;->A1a`).
 */
private fun readsFlagOnly(helper: Method): Boolean {
    val body = helper.implementation?.instructions?.toList() ?: return false
    if (body.map { it.opcode.name.removeSuffix("/range") } != listOf("check-cast", "invoke-interface", "move-result", "return")) return false
    return ((body[0] as ReferenceInstruction).reference as? TypeReference)?.type == PIP_MOBILE_CONFIG && isFlagRead(body[1])
}

/**
 * Whether [instruction] reads a MobileConfig boolean, in any form a build compiles one to: a
 * static (Object, long) -> boolean call on Facebook's reader, a (long) -> boolean call on the
 * reader itself, or a static of another class that does only that call ([readsFlagOnly]), which
 * [resolve] finds.
 */
internal fun isFlagRead(instruction: Instruction, resolve: (MethodReference) -> Method? = { null }): Boolean {
    val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    if (call.returnType != "Z") return false
    if (call.definingClass != PIP_MOBILE_CONFIG) {
        return (instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE) &&
            call.parameterList() == listOf("Ljava/lang/Object;", "J") && resolve(call)?.let(::readsFlagOnly) == true
    }
    return when (instruction.opcode) {
        Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE -> call.parameterList() == listOf("Ljava/lang/Object;", "J")
        Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE, Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE ->
            call.parameterList() == listOf("J")
        else -> false
    }
}

private val literalLoads = setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST)

/**
 * From after [from], the index of the first call answering a boolean, and the numbers loaded on the
 * way there: where a surface gate reads its answer, and the cases of the lambdas it reads it
 * through. The index is -1 without such a call.
 */
internal fun gateRead(code: List<Instruction>, from: Int): Pair<Int, List<Int>> {
    val cases = mutableListOf<Int>()
    for (at in from + 1 until code.size) {
        val instruction = code[at]
        if (instruction.opcode in literalLoads) cases += (instruction as NarrowLiteralInstruction).narrowLiteral
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        if (instruction.opcode.name.startsWith("invoke") && call?.returnType == "Z") return at to cases
    }
    return -1 to cases
}

/**
 * Where the Reels viewer's surface [gate] fetches its surface's settings: its first interface call,
 * taking nothing, on the one argument it takes (581 `LX/Cr0;->CKK()`). -1 without one.
 */
internal fun settingsFetchAt(gate: Method): Int {
    val argument = gate.shape().singleOrNull() ?: return -1
    return gate.implementation?.instructions?.toList().orEmpty().indexOfFirst { instruction ->
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        instruction.opcode.name.startsWith("invoke-interface") && call?.definingClass == argument && call.parameterTypes.isEmpty()
    }
}

/**
 * Where the Video tab's arming [home] answers its own copy of the surface [gate], inlined: the
 * move-result of the first boolean answer after its last fetch of the gate's settings before it asks
 * [check], when the numbers loaded on the way are the gate's own lambda cases. From 586 the gate
 * reads its answer straight off the settings (`LX/09vD;->A01` calls `LX/05XG;->A1D()Z`, no cases),
 * so with no cases the copy's answer must call that same method. -1 otherwise. Changes nothing.
 */
internal fun homeGateAt(home: Method, gate: Method, check: Method): Int {
    val gateCode = gate.implementation?.instructions?.toList().orEmpty()
    val fetch = settingsFetchAt(gate)
    if (fetch < 0) return -1
    val settings = ((gateCode[fetch] as ReferenceInstruction).reference as MethodReference).toString()
    val (gateAnswer, cases) = gateRead(gateCode, fetch)
    if (gateAnswer < 0) return -1
    val gateAsks = called(gateCode[gateAnswer])?.toString() ?: return -1
    val code = home.implementation?.instructions?.toList().orEmpty()
    val asked = code.indexOfFirst { asksCheck(it, check) }
    if (asked < 0) return -1
    val fetched = (asked - 1 downTo 0).firstOrNull { at ->
        code[at].opcode.name.startsWith("invoke") &&
            ((code[at] as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == settings
    } ?: return -1
    val (answer, homeCases) = gateRead(code, fetched)
    if (answer < 0 || answer >= asked || homeCases != cases) return -1
    if (cases.isEmpty() && called(code[answer])?.toString() != gateAsks) return -1
    return if (code.getOrNull(answer + 1)?.opcode == Opcode.MOVE_RESULT) answer + 1 else -1
}

/**
 * The methods of [holder] answering the Video tab's flag for a surface: each loads
 * [VIDEO_TAB_SURFACE], reads a MobileConfig boolean and answers a boolean, yes for any other surface.
 * 588 moved the compare and the flag out of the arming into one (`shouldEnablePipForCurrentSurface`).
 */
internal fun surfaceFlagChecks(holder: ClassDef): List<Method> = holder.methods.filter { method ->
    method.returnType == "Z" && method.readOnly().let { scan ->
        holdsString(scan, VIDEO_TAB_SURFACE) && scan.implementation?.instructions?.any { isFlagRead(it) } == true
    }
}

/** Whether [instruction] calls one of [surfaceChecks]. */
private fun asksSurfaceCheck(instruction: Instruction, surfaceChecks: List<Method>): Boolean =
    called(instruction)?.let { call -> surfaceChecks.any { callsCheck(call, it) } } == true

/**
 * Where the Video tab's arming [home] reads its flag for [VIDEO_TAB_SURFACE]: the move-result of the
 * first MobileConfig boolean read after it loads that name, or where it loads none, of its first
 * call of one of [surfaceChecks], when an if-nez on it follows and a no falls through into one of
 * ReelsPipUtil's [disarms]. 587 (09Ha.A08 on arm64) loads constants into other registers first and
 * tests with an if-eqz, so its no is the jump, which reaches the disarm past more constant loads.
 * -1 otherwise. Changes nothing.
 */
internal fun homeFlagAt(home: Method, disarms: List<Method>, surfaceChecks: List<Method>): Int {
    val code = home.implementation?.instructions?.toList().orEmpty()
    val named = code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == VIDEO_TAB_SURFACE }
    val read = if (named >= 0) {
        (named + 1 until code.size).firstOrNull { isFlagRead(code[it]) }
    } else {
        code.indices.firstOrNull { asksSurfaceCheck(code[it], surfaceChecks) }
    } ?: return -1
    val result = code.getOrNull(read + 1)
    if (result?.opcode != Opcode.MOVE_RESULT) return -1
    val flag = (result as OneRegisterInstruction).registerA
    val branchAt = (read + 2 until code.size).firstOrNull { code[it].opcode !in literalLoads } ?: return -1
    if ((read + 2 until branchAt).any { (code[it] as OneRegisterInstruction).registerA == flag }) return -1
    val branch = code[branchAt]
    if (branch.opcode != Opcode.IF_NEZ && branch.opcode != Opcode.IF_EQZ) return -1
    if ((branch as OneRegisterInstruction).registerA != flag) return -1
    val no = if (branch.opcode == Opcode.IF_NEZ) branchAt + 1 else branchTarget(code, branchAt) ?: return -1
    val callAt = (no until code.size).firstOrNull { code[it].opcode !in literalLoads } ?: return -1
    val next = code[callAt]
    val disarm = (next as? ReferenceInstruction)?.reference as? MethodReference ?: return -1
    if (!next.opcode.name.startsWith("invoke")) return -1
    val disarming = disarms.any {
        it.definingClass == disarm.definingClass && it.name == disarm.name && it.shape() == disarm.parameterList() &&
            disarm.returnType == "V"
    }
    return if (disarming) read + 1 else -1
}

/**
 * Whether [method] is the Video tab's arming: it asks ReelsPipUtil's [check] and loads
 * [VIDEO_TAB_SURFACE] or calls one of [surfaceChecks], its class's methods holding that name.
 */
internal fun isHome(method: Method, check: Method, surfaceChecks: List<Method>): Boolean {
    val scan = method.readOnly()
    val code = scan.implementation?.instructions?.toList() ?: return false
    return code.any { asksCheck(it, check) } &&
        (holdsString(scan, VIDEO_TAB_SURFACE) || code.any { asksSurfaceCheck(it, surfaceChecks) })
}

/** The Video tab's arming and the move-results of its copy of the gate and of its flag. */
internal class Home(val method: Method, val gate: Int, val flag: Int)

/** The one Video tab arming, with both answers found, each in a local. Changes nothing. */
internal fun findHome(check: Method, gate: Method, disarms: List<Method>): Home {
    val homes = classDefByStrings(VIDEO_TAB_SURFACE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { holder ->
            val surfaceChecks = surfaceFlagChecks(holder)
            holder.methods.filter { isHome(it, check, surfaceChecks) }.map { it to surfaceChecks }
        }
    val (home, surfaceChecks) = homes.singleOrNull()
        ?: refuse("expected one method naming \"$VIDEO_TAB_SURFACE\" that calls the check, found ${homes.size}")
    val where = "${home.definingClass}->${home.name}"
    val gateAt = homeGateAt(home, gate, check)
    if (gateAt < 0) refuse("$where has no copy of ${gate.definingClass}->${gate.name} before it asks ${check.name}")
    val flagAt = homeFlagAt(home, disarms, surfaceChecks)
    if (flagAt < 0) refuse("$where reads no MobileConfig flag after \"$VIDEO_TAB_SURFACE\" whose no disarms")
    val code = home.implementation!!.instructions.toList()
    for (at in listOf(gateAt, flagAt)) {
        if ((code[at] as OneRegisterInstruction).registerA >= home.localRegisterCount()) {
            refuse("$where reads an answer into a parameter register")
        }
    }
    return Home(home, gateAt, flagAt)
}

/**
 * Both answers go through the extension before the branch reads them, the later one first so the
 * earlier index still holds. Each register is the move-result's own, a local, and the range form
 * names it wherever it is.
 */
internal fun applyHome(home: Home) {
    val method = mutableClassDefBy(home.method.definingClass).findMutableMethodOf(home.method)
    val code = method.implementation!!.instructions.toList()
    for ((at, hook) in listOf(home.flag to HOME_FLAG_ALLOWED, home.gate to HOME_GATE_ALLOWED).sortedByDescending { it.first }) {
        val register = (code[at] as OneRegisterInstruction).registerA
        method.addInstructions(
            at + 1,
            """
                invoke-static/range { v$register .. v$register }, $hook
                move-result v$register
            """,
        )
    }
}

private const val GET_CHILD_AT = "Landroid/view/ViewGroup;->getChildAt(I)$VIEW"
private const val SET_VISIBILITY = "$VIEW->setVisibility(I)V"

/** The method [instruction] calls, or null when it calls none. */
private fun called(instruction: Instruction): MethodReference? =
    if (instruction.opcode.name.startsWith("invoke")) (instruction as? ReferenceInstruction)?.reference as? MethodReference else null

/**
 * Whether [register] holds a child of a view group at [at] in [code]: the last write to it before
 * there is the move-result-object of a getChildAt call.
 */
internal fun holdsChild(code: List<Instruction>, at: Int, register: Int): Boolean {
    val write = (at - 1 downTo 0).firstOrNull {
        code[it].opcode.setsRegister() && (code[it] as? OneRegisterInstruction)?.registerA == register
    } ?: return false
    return code[write].opcode == Opcode.MOVE_RESULT_OBJECT && code.getOrNull(write - 1)?.let(::called)?.toString() == GET_CHILD_AT
}

/**
 * Where the window's viewer opening [code] hides a view of the screen: its first call that takes a
 * child of a view group alone and returns nothing (583 `LX/4Ap;->A19`, which sets it gone), or a
 * setVisibility of one. -1 without one.
 */
internal fun hideAt(code: List<Instruction>): Int = code.indices.firstOrNull { at ->
    val call = called(code[at])
    val registers = code[at] as? FiveRegisterInstruction
    val hides = call != null && registers != null && when {
        call.toString() == SET_VISIBILITY -> registers.registerCount == 2
        code[at].opcode == Opcode.INVOKE_STATIC -> registers.registerCount == 1 && call.parameterList() == listOf(VIEW) && call.returnType == "V"
        else -> false
    }
    hides && holdsChild(code, at, registers!!.registerC)
} ?: -1

/**
 * Where [code] shows a view of the screen again: each setVisibility of a child of a view group. Up to
 * 589 there's one; 590's handler (arm64 `LX/0YSI;->A05`, read 2026-12-13) puts back the visibilities
 * it kept itself, child by child, and shows every child in a second loop when it kept none.
 */
internal fun showsAt(code: List<Instruction>): List<Int> = code.indices.filter { at ->
    val registers = code[at] as? FiveRegisterInstruction
    called(code[at])?.toString() == SET_VISIBILITY && registers != null && holdsChild(code, at, registers.registerC)
}

/** The window's viewer opening, which hides the screen, and the method that shows it again. */
internal class ScreenRestore(val opening: Method, val shower: Method)

/**
 * The viewer [opening]'s hide, and the one method in a class loading [VIEWER_CONTAINER] that shows
 * the screen again (583 `LX/kNn;->A09`, Facebook's picture-in-picture handler). Changes nothing.
 */
internal fun findScreenRestore(opening: Method): ScreenRestore {
    if (hideAt(opening.implementation?.instructions?.toList().orEmpty()) < 0) {
        refuse("${opening.definingClass}->${opening.name} hides no view of the screen")
    }
    val showers = classDefByStrings(VIEWER_CONTAINER, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { holder -> holder.methods.filter { !isViewerOpening(it) && showsAt(it.implementation?.instructions?.toList().orEmpty()).isNotEmpty() } }
    val shower = showers.singleOrNull()
        ?: refuse("expected one method loading \"$VIEWER_CONTAINER\" that shows the screen again, found ${showers.size}")
    return ScreenRestore(opening, shower)
}

/**
 * The extension hears each view the viewer hides before it's hidden, and each call that shows one
 * again goes to the extension with the same view and visibility. The opening already took its
 * view id hook, so its hide is found again in the code as it is now.
 */
internal fun applyScreenRestore(restore: ScreenRestore) {
    val opening = mutableClassDefBy(restore.opening.definingClass).findMutableMethodOf(restore.opening)
    val hide = hideAt(opening.implementation!!.instructions.toList())
    val child = (opening.getInstruction(hide) as FiveRegisterInstruction).registerC
    opening.addInstructions(hide, "invoke-static/range { v$child .. v$child }, $HIDING")

    val shower = mutableClassDefBy(restore.shower.definingClass).findMutableMethodOf(restore.shower)
    val shows = showsAt(shower.implementation!!.instructions.toList())
    val registers = shows.map { shower.getInstruction(it) as FiveRegisterInstruction }
    if (registers.any { it.registerC > 15 || it.registerD > 15 }) {
        refuse("${shower.definingClass}->${shower.name} shows a view from past v15")
    }
    // Each show is replaced in place, so no index moves.
    shows.zip(registers).forEach { (show, view) ->
        shower.replaceInstruction(show, "invoke-static { v${view.registerC}, v${view.registerD} }, $SHOWN_AGAIN")
    }
}

/**
 * Facebook's close of the window viewer as the window closes, in [owner]: the screen's fragment
 * manager, its look-up of the fragment tagged [VIEWER_FRAGMENT] and the call the fragment found is
 * removed by. 588: `getSupportFragmentManager()LX/00aq;`, `LX/00aq;->A0R(String)`, `LX/07cy;->A0x`.
 */
internal class ViewerClose(val owner: String, val manager: MethodReference, val find: MethodReference, val remove: MethodReference)

private val INVOKES = setOf(
    Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE, Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE,
    Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE, Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE,
)

/**
 * In [shower], the method that shows the screen again as the window closes (588 `LX/0dvf;->A07`),
 * the fragment manager it asks the screen for before looking up [VIEWER_FRAGMENT], that look-up, and
 * the static call after it taking the fragment and the manager. Changes nothing.
 */
internal fun findWindowViewerClose(shower: Method): ViewerClose {
    val code = shower.implementation?.instructions?.toList().orEmpty()
    val tag = code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == VIEWER_FRAGMENT }
    val where = "${shower.definingClass}->${shower.name}"
    if (tag < 0) refuse("$where doesn't look up \"$VIEWER_FRAGMENT\"")
    fun callAt(at: Int): MethodReference? =
        if (code[at].opcode in INVOKES) (code[at] as ReferenceInstruction).reference as? MethodReference else null
    val manager = (tag - 1 downTo 0).firstNotNullOfOrNull { at ->
        callAt(at)?.takeIf { it.definingClass == FRAGMENT_ACTIVITY && it.name == "getSupportFragmentManager" && it.parameterTypes.isEmpty() }
    } ?: refuse("$where asks the screen for no fragment manager before looking up \"$VIEWER_FRAGMENT\"")
    val findAt = (tag + 1 until code.size).firstOrNull { at ->
        callAt(at)?.let { it.definingClass == manager.returnType && it.parameterList() == listOf(STRING_TYPE) && it.returnType == FRAGMENT } == true
    } ?: refuse("$where looks \"$VIEWER_FRAGMENT\" up in no (String) Fragment call of ${manager.returnType}")
    if (code[findAt].opcode != Opcode.INVOKE_VIRTUAL) refuse("$where looks \"$VIEWER_FRAGMENT\" up by ${code[findAt].opcode}")
    val remove = (findAt + 1 until code.size).firstNotNullOfOrNull { at ->
        callAt(at)?.takeIf {
            code[at].opcode == Opcode.INVOKE_STATIC && it.parameterList() == listOf(FRAGMENT, manager.returnType) && it.returnType == "V"
        }
    } ?: refuse("$where removes the fragment it found through no static (Fragment, ${manager.returnType}) call")
    return ViewerClose(shower.definingClass, manager, callAt(findAt)!!, remove)
}

/**
 * Fills the extension's window viewer stubs. [CLOSE_VIEWER_STUB] closes the viewer as Facebook does as
 * the window closes, through a helper on [close]'s class, true when there was one; [OPEN_VIEWER_STUB]
 * opens it with a config the extension makes, through [opening] and a helper on its class. Both
 * helpers sit in Facebook's own classes, so the calls are theirs to make (#578).
 */
internal fun fillWindowViewer(close: ViewerClose, opening: Method) {
    if (!AccessFlags.STATIC.isSet(opening.accessFlags)) refuse("${opening.definingClass}->${opening.name} isn't static")
    val closing = """
        check-cast p0, $FRAGMENT_ACTIVITY
        invoke-virtual { p0 }, ${close.manager}
        move-result-object v0
        const-string v1, "$VIEWER_FRAGMENT"
        invoke-virtual { v0, v1 }, ${close.find}
        move-result-object v1
        if-eqz v1, :none
        invoke-static { v1, v0 }, ${close.remove}
        const/4 v0, 0x1
        return v0
        :none
        const/4 v0, 0x0
        return v0
    """
    mutableClassDefBy(close.owner).methods.add(helper(close.owner, CLOSE_VIEWER_HELPER, listOf(ACTIVITY), 3, closing, "Z"))
    val opens = """
        check-cast p0, $FRAGMENT_ACTIVITY
        check-cast p1, $VIEWER_CONFIG
        invoke-static { p0, p1 }, ${opening.definingClass}->${opening.name}($FRAGMENT_ACTIVITY$VIEWER_CONFIG)V
        const/4 p0, 0x1
        return p0
    """
    mutableClassDefBy(opening.definingClass).methods.add(
        helper(opening.definingClass, OPEN_VIEWER_HELPER, listOf(ACTIVITY, OBJECT_TYPE), 2, opens, "Z"),
    )
    val stubs = mutableClassDefBy(WINDOW_NEXT_REEL).methods
    val closeStub = stubs.singleOrNull {
        it.name == CLOSE_VIEWER_STUB && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Z" && it.shape() == listOf(ACTIVITY)
    } ?: refuse("$WINDOW_NEXT_REEL has no static boolean $CLOSE_VIEWER_STUB(Activity)")
    val openStub = stubs.singleOrNull {
        it.name == OPEN_VIEWER_STUB && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Z" &&
            it.shape() == listOf(ACTIVITY, OBJECT_TYPE)
    } ?: refuse("$WINDOW_NEXT_REEL has no static boolean $OPEN_VIEWER_STUB(Activity, Object)")
    // The answer goes back in p0, which the stub has handed over by then.
    closeStub.addInstructions(
        0,
        """
            invoke-static { p0 }, ${close.owner}->$CLOSE_VIEWER_HELPER($ACTIVITY)Z
            move-result p0
            return p0
        """,
    )
    openStub.addInstructions(
        0,
        """
            invoke-static { p0, p1 }, ${opening.definingClass}->$OPEN_VIEWER_HELPER($ACTIVITY$OBJECT_TYPE)Z
            move-result p0
            return p0
        """,
    )
}

/**
 * The static field ReelsPipUtil's [arming] keeps its [player] in, the one the window's classes
 * among [viewers] read as the viewer opens and moves that player's video in (588 `LX/0DYo;->A06`):
 * the one static of the player's type in the arming's own class that the arming writes, when a
 * viewer class reads it. Null otherwise. Changes nothing.
 */
internal fun armedPlayerField(arming: Method, player: String, viewers: List<ClassDef>): FieldReference? {
    fun fields(method: Method, opcode: Opcode) = method.implementation?.instructions?.toList().orEmpty()
        .filter { it.opcode == opcode }
        .mapNotNull { (it as ReferenceInstruction).reference as? FieldReference }
        .filter { it.definingClass == arming.definingClass && it.type == player }
    val written = fields(arming, Opcode.SPUT_OBJECT).distinctBy(FieldReference::toString).singleOrNull() ?: return null
    val read = viewers.any { viewer -> viewer.methods.any { method -> fields(method, Opcode.SGET_OBJECT).any { it.toString() == written.toString() } } }
    return written.takeIf { read }
}

/** ReelsPipUtil's armed player field, as [armedPlayerField] finds it. Changes nothing. */
internal fun findArmedPlayerField(arming: Method, player: String): FieldReference {
    val viewers = classDefByStrings(VIEWER_CONTAINER, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    return armedPlayerField(arming, player, viewers)
        ?: refuse("${arming.definingClass}->${arming.name} keeps its player in no one static the window's viewer reads")
}

/**
 * Fills the extension's [VIEWER_PLAYER_STUB]: it writes the player it's handed into ReelsPipUtil's
 * armed player [field], through a helper in ReelsPipUtil, and answers true. The window's viewer moves
 * in the video of that player as it opens, and ReelsPipUtil's own arming writes it only while no
 * window is open, so a viewer opened again for the next reel took the one that ended (#626).
 */
internal fun fillViewerPlayer(field: FieldReference) {
    val hands = """
        check-cast p0, ${field.type}
        sput-object p0, $field
        const/4 p0, 0x1
        return p0
    """
    mutableClassDefBy(field.definingClass).methods.add(helper(field.definingClass, VIEWER_PLAYER_HELPER, listOf(OBJECT_TYPE), 1, hands, "Z"))
    val stub = mutableClassDefBy(WINDOW_NEXT_REEL).methods.singleOrNull {
        it.name == VIEWER_PLAYER_STUB && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Z" && it.shape() == listOf(OBJECT_TYPE)
    } ?: refuse("$WINDOW_NEXT_REEL has no static boolean $VIEWER_PLAYER_STUB(Object)")
    // The answer goes back in p0, which the stub has handed over by then.
    stub.addInstructions(
        0,
        """
            invoke-static { p0 }, ${field.definingClass}->$VIEWER_PLAYER_HELPER($OBJECT_TYPE)Z
            move-result p0
            return p0
        """,
    )
}

/**
 * The ways [player] has its video sized for a page of a given height and width (589 `LX/05n2;->A1p`,
 * 591 `LX/05Eq;->A21`): its public methods of two Integers handing the player, its video's holder and
 * both as ints to a static step that calls one of [sizers]. [resolve] finds the step. Changes nothing.
 */
internal fun videoResizes(player: ClassDef, sizers: Set<String>, resolve: (MethodReference) -> Method?): List<Method> =
    player.methods.filter { method ->
        AccessFlags.PUBLIC.isSet(method.accessFlags) && !AccessFlags.STATIC.isSet(method.accessFlags) &&
            method.returnType == "V" && method.shape() == listOf(INTEGER_TYPE, INTEGER_TYPE) &&
            method.calls().any { step ->
                val takes = step.parameterList()
                step.returnType == "V" && takes.size == 4 && takes[0] == player.type && takes.drop(2) == listOf("I", "I") &&
                    resolve(step)?.calls().orEmpty().any { it.toString() in sizers }
            }
    }

/** The [player]'s one sizing of its video, as [videoResizes] finds it. Changes nothing. */
internal fun findVideoResize(player: String): Method {
    val sizers = classDefByStrings(VIDEO_SIZER, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { it.methods }.filter { holdsString(it, VIDEO_SIZER) }.map { it.toString() }.toSet()
    val owner = classDefBy(player)
    if (!AccessFlags.PUBLIC.isSet(owner.accessFlags)) refuse("$player isn't public, so the extension can't have it size its video")
    val resizes = videoResizes(owner, sizers, ::flagHelper)
    return resizes.singleOrNull()
        ?: refuse("expected $player to have one sizing of its video through \"$VIDEO_SIZER\", found ${resizes.map { it.name }}")
}

/**
 * Fills the extension's [RESIZE_VIDEO_STUB] with a call of [resize] on the player it's handed, true
 * once it ran. Facebook sizes a reel's video as its page binds and never again, and a page bound
 * behind the window is the window's height (#750).
 */
internal fun fillVideoResize(resize: Method) {
    val stub = mutableClassDefBy(WINDOW_NEXT_REEL).methods.singleOrNull {
        it.name == RESIZE_VIDEO_STUB && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Z" &&
            it.shape() == listOf(OBJECT_TYPE, INTEGER_TYPE, INTEGER_TYPE)
    } ?: refuse("$WINDOW_NEXT_REEL has no static boolean $RESIZE_VIDEO_STUB(Object, Integer, Integer)")
    // The answer goes back in p0, which the stub has handed over by then.
    stub.addInstructions(
        0,
        """
            check-cast p0, ${resize.definingClass}
            invoke-virtual { p0, p1, p2 }, ${resize.definingClass}->${resize.name}($INTEGER_TYPE$INTEGER_TYPE)V
            const/4 p0, 0x1
            return p0
        """,
    )
}

private const val STRING_TYPE = "Ljava/lang/String;"
private const val OBJECT_TYPE = "Ljava/lang/Object;"
private const val INTEGER_TYPE = "Ljava/lang/Integer;"

private const val ANDROID_CONTEXT = "Landroid/content/Context;"
private const val ANDROID_INTENT = "Landroid/content/Intent;"

/**
 * What Facebook logs when it adds FLAG_ACTIVITY_NEW_TASK to a start from no activity, in its
 * launcher class's starts (583 `LX/0Oe;`) and the link handler's task stack (583 `LX/7y4;->A0A`).
 */
internal const val LAUNCH_WARNING = "Warning: launching intent with a non-Activity Context requires FLAG_ACTIVITY_NEW_TASK, " +
    "or the Android Runtime will throw a AndroidRuntimeException. Adding the flag to prevent a crash. This might lead to " +
    "unexpected behavior with the back button. Please pass in an Activity Context."

/** The extension's look at each start's context and intent. */
internal const val OWN_TASK = "$PICTURE_IN_PICTURE->ownTask($ANDROID_CONTEXT$ANDROID_INTENT)V"

/** Whether [method] is a static (Context, Intent, its own class, Integer) -> Intent method with code. */
internal fun isLaunchStep(method: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == ANDROID_INTENT && method.implementation != null &&
        method.parameterTypes.map(CharSequence::toString) ==
        listOf(ANDROID_CONTEXT, ANDROID_INTENT, method.definingClass, "Ljava/lang/Integer;")

/**
 * Facebook's launch step (583 `LX/0Oe;->A01`), the one launch step in a class logging
 * [LAUNCH_WARNING]. Every start of a Facebook screen passes it with the context it starts from and
 * the intent: startActivity, the starts for a result, startActivities and the link handler's task
 * stack. It runs Facebook's interceptors on the intent and returns the one to start. Changes nothing.
 */
internal fun findLaunchStep(): Method {
    val steps = classDefByStrings(LAUNCH_WARNING, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { holder -> holder.methods.filter(::isLaunchStep) }
    return steps.singleOrNull()
        ?: refuse("expected one launch step in a class logging Facebook's NEW_TASK warning, found ${steps.size}")
}

/** The extension sees each start's context and intent first, and may give the intent a task of its own (#126). */
internal fun applyOwnTask(step: Method) {
    mutableClassDefBy(step.definingClass).findMutableMethodOf(step).addInstructions(0, "invoke-static { p0, p1 }, $OWN_TASK")
}
