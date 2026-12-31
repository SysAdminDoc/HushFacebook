/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.progressbar

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.downloads.video.GRAPHQL_MEDIA
import app.morphe.patches.facebook.downloads.video.GRAPHQL_STORY_ATTACHMENT
import app.morphe.patches.facebook.feed.BASE_MODEL_WITH_TREE
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.media.pip.VIEWER_CONTAINER
import app.morphe.patches.facebook.media.resume.VIDEO_PLAYER_PARAMS
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebook.misc.extension.liveAcrossInjection
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.search.branchTarget
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.ControlFlow
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.RegisterLiveness
import app.morphe.util.readOnly
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val PATCH = "Keep the progress bar"

/** The name the Reels viewer's bottom progress bar plugin gives itself, a kept literal. */
internal const val REEL_SEEK_BAR_PLUGIN = "FbShortsViewerBottomSeekBarPlugin"

/**
 * The trace names the unified video scrubber (the Reels viewer's bar on 581) gives its two looks:
 * full size, with the thumb showing, and the thin passive line. Kept literals, one per method.
 */
internal const val SCRUBBER_ACTIVE = "VDDScrubberPlugin.updateToActiveScrubber"
internal const val SCRUBBER_PASSIVE = "VDDScrubberPlugin.updateToPassiveScrubber"

/** The trace name of the scrubber base's progress update, a kept literal. */
internal const val SCRUBBER_UPDATE = "UDDScrubberBasePlugin.updateProgress"

/** The trace name of the scrubber base's light mount, run as it takes each video, a kept literal. */
internal const val SCRUBBER_LIGHT_MOUNT = "UDDScrubberBasePlugin.onLightMount"

/** The trace name of the scrubber base's load, run as its player gives it a reel, a kept literal. */
internal const val SCRUBBER_LOAD = "UDDScrubberBasePlugin.onLoad"

/** The surface name both of the scrubber's length checks compare first, a kept literal. */
internal const val LENGTH_CHECK_SURFACE = "ai_styles_drafts"

/** The names of the Reels footer's seek bar status values, kept enum literals (582 `LX/AGw;`). */
internal const val STATUS_HIDDEN = "HIDDEN"
internal const val STATUS_VISIBLE = "VISIBLE"
internal const val STATUS_DRAGGING = "DRAGGING"

internal const val FUNCTION1 = "Lkotlin/jvm/functions/Function1;"
internal const val FUNCTION1_INVOKE = "$FUNCTION1->invoke(Ljava/lang/Object;)Ljava/lang/Object;"

/** The four looks of a reel's footer (585 `LX/0B73;`). Seeking clears the name, the caption and the buttons. */
internal const val FOOTER_SHOWN = "SHOW_FOOTER"
internal const val FOOTER_SEEKING = "SHOW_VIDEO_SETTINGS"
internal const val FOOTER_HIDDEN = "HIDE_FOOTER"
internal const val FOOTER_CLEAR = "CLEAR_MODE"

internal const val TEXT_VIEW_SET_TEXT = "Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V"

/** A kept class whose superclass is the full-screen video controls every such player builds on. */
internal const val FULLSCREEN_CONTROLS = "Lcom/facebook/feed/video/fullscreen/orion/FeedFullscreenVideoControlsPlugin;"

/**
 * The parameters of a reel's bar info constructor, sorted: has a bar, scrubbable and faded, the three
 * booleans in that order, then the length and the video id. 582 (`LX/AGr;`) and 583 take them as
 * `(ZZZILjava/lang/String;)V`, 584 (`LX/9UZ;`) as `(Ljava/lang/String;IZZZ)V`.
 */
internal val BAR_INFO_PARAMETERS = listOf("I", "Ljava/lang/String;", "Z", "Z", "Z")

internal const val SEEK_BAR = "Landroid/widget/SeekBar;"
internal const val GET_PROGRESS = "Landroid/widget/ProgressBar;->getProgress()I"
internal const val SET_PROGRESS = "Landroid/widget/ProgressBar;->setProgress(I)V"
internal const val SET_ALPHA = "Landroid/graphics/drawable/Drawable;->setAlpha(I)V"
internal const val SET_ENABLED = "Landroid/view/View;->setEnabled(Z)V"
internal const val SEND_DELAYED = "Landroid/os/Handler;->sendEmptyMessageDelayed(IJ)Z"
internal const val REMOVE_MESSAGES = "Landroid/os/Handler;->removeMessages(I)V"

/** The name the newer player's video controls extension gives itself, a kept literal. */
internal const val CONTROLS_EXTENSION = "VideoControlsExtension"
internal const val POST_DELAYED = "Landroid/os/Handler;->postDelayed(Ljava/lang/Runnable;J)Z"
internal const val REMOVE_CALLBACKS = "Landroid/os/Handler;->removeCallbacksAndMessages(Ljava/lang/Object;)V"
internal const val RUNNABLE = "Ljava/lang/Runnable;"
internal const val PLAYER_CONTROL_UPDATE = "updateState:FbShortsVideoControlComponent.updatePlayerControl"

internal const val PROGRESS_BAR = "$EXTENSION_PACKAGE/media/ProgressBar;"
internal const val KEEPS_REEL_BAR = "$PROGRESS_BAR->keepsReelBar()Z"
internal const val CLEARS_LAST_REEL = "$PROGRESS_BAR->clearsLastReel()Z"
internal const val LIST_CLEAR = "Ljava/util/List;->clear()V"
internal const val SET_VISIBILITY = "Landroid/view/View;->setVisibility(I)V"
internal const val SET_VIEW_ALPHA = "Landroid/view/View;->setAlpha(F)V"
/** 1.0f's bits, the `const/high16` an alpha back to full loads. */
internal const val FULL_ALPHA = 0x3f800000
internal const val KEEPS_CONTROLS = "$PROGRESS_BAR->keepsControls()Z"
internal const val POSTS_CONTROLS_HIDE = "$PROGRESS_BAR->postsControlsHide(Landroid/os/Handler;Ljava/lang/Runnable;J)Z"
internal const val HIDE_TIME_LABEL = "$PROGRESS_BAR->hideTimeLabel(Landroid/view/ViewGroup;)V"
internal const val BARS_EVERY_REEL = "$PROGRESS_BAR->barsEveryReel()Z"
internal const val HAS_BAR = "$PROGRESS_BAR->hasBar(ZI)Z"
internal const val REFRESHES_TIME = "$PROGRESS_BAR->refreshesTime(Landroid/view/ViewGroup;Landroid/view/View;)Z"
internal const val NEXT_REEL = "$PROGRESS_BAR->nextReel(Landroid/view/ViewGroup;Landroid/view/View;)V"
internal const val SMOOTHS_BAR = "$PROGRESS_BAR->smoothsBar()Z"
internal const val BAR_WAIT_MS = "$PROGRESS_BAR->barWaitMs()J"
internal const val LIFTS_FOOTER = "$PROGRESS_BAR->liftsFooter()Z"
internal const val FOOTER_MADE = "$PROGRESS_BAR->footerMade(Ljava/lang/Object;)V"
internal const val FOOTER_STATUS = "$PROGRESS_BAR->footerStatus(Ljava/lang/Object;)V"
internal const val PLAYING_ROOM = "$PROGRESS_BAR->playingRoom(F)F"

/** The extension's stub the patch fills with a call to [FOOTER_LIFT_HELPER]. */
internal const val LIFT_FOOTER_STUB = "liftFooter"

/** The helper the patch adds to the footer's status holder, which the stub calls. */
internal const val FOOTER_LIFT_HELPER = "hushfacebookLiftFooter"
internal const val NO_FADED_BAR = "$PROGRESS_BAR->noFadedBar()Z"
internal const val COUNTS_LOOK = "$PROGRESS_BAR->look(Ljava/lang/Integer;)V"
internal const val REPLACES_PARKED = "$PROGRESS_BAR->replacesParkedLook(Ljava/lang/Integer;Ljava/lang/Integer;)Z"
private const val PARKED_WRITTEN = "$PROGRESS_BAR->parkedLookWritten(Ljava/lang/Integer;Ljava/lang/Integer;Ljava/lang/Integer;)V"
internal const val HANDS_OVER =
    "$PROGRESS_BAR->handsOver(Landroid/view/ViewGroup;Landroid/view/View;Ljava/lang/String;Ljava/lang/String;)V"
internal const val LEFT_ON_LAST_REEL = "$PROGRESS_BAR->leftOnLastReel()V"
internal const val REGISTRY_ASKS = "$PROGRESS_BAR->registryAsks(ZLjava/lang/Integer;)V"
internal const val NO_SCRUBBER = "$PROGRESS_BAR->noScrubber()V"
internal const val MISSES_HAND_OVER = "$PROGRESS_BAR->missesHandOver(" +
    "Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;" +
    "Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Integer;I)V"
internal const val ASKS_HAND_OVER = "$PROGRESS_BAR->asksHandOver(" +
    "Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;" +
    "Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Integer;I)V"
internal const val REGISTRY_NO_PLAYER = "$PROGRESS_BAR->registryNoPlayer()V"
internal const val REGISTRY_NO_ID = "$PROGRESS_BAR->registryNoId()V"
internal const val PLAYER_ORIGIN = "Lcom/facebook/video/common/playerorigin/PlayerOrigin;"

/** The extension's stub the patch fills with a call of the registry's hand-over. */
internal const val HAND_OVER_AGAIN_STUB = "handOverAgain"

/** The extension's stub the patch fills with a read of the scrubber's bar info. */
internal const val HELD_BAR_INFO_STUB = "heldBarInfo"

/** The extension's stub the patch fills with a write of the scrubber's bar info. */
internal const val SET_BAR_INFO_STUB = "setBarInfo"
internal const val MOUNTS = "$PROGRESS_BAR->mounts(Landroid/view/ViewGroup;Ljava/lang/Object;)V"
internal const val LOADS = "$PROGRESS_BAR->loads(Landroid/view/ViewGroup;Ljava/lang/Object;Ljava/lang/String;)V"
internal const val KEEPS_DEFAULT_HOLDER = "$PROGRESS_BAR->keepsDefaultHolder(Ljava/lang/Object;Ljava/lang/Object;)Z"
internal const val KEEPS_OVERLAY = "$PROGRESS_BAR->keepsOverlayWhileSeeking()Z"

/** The extension's stub the patch fills with a call to the scrubber base's progress update. */
internal const val UPDATE_AGAIN_STUB = "updateAgain"

/** The extension's stub the patch fills with Facebook's own end of a scroll, run on a scrubber still marked as scrolling. */
internal const val END_SCROLL_STUB = "endScroll"

/** The helper the patch adds to the scrubber base, which [END_SCROLL_STUB] calls. */
internal const val END_SCROLL_HELPER = "hushfacebookEndScroll"

/** The extension's stub the patch fills with the registry's hand-over of the reel a scrubber holds (#632). */
internal const val HAND_OVER_HELD_STUB = "handOverHeld"

/** The helper the patch adds to the scrubber base, which [HAND_OVER_HELD_STUB] calls. */
internal const val HAND_OVER_HELD_HELPER = "hushfacebookHandOverHeld"
internal const val BAR_RELEASED = "$PROGRESS_BAR->barReleased(Ljava/lang/Object;Landroid/view/View;)V"
internal const val SEEK_BAR_LISTENER = "Landroid/widget/SeekBar\$OnSeekBarChangeListener;"
internal const val ON_START_TRACKING = "onStartTrackingTouch(Landroid/widget/SeekBar;)V"
internal const val ON_PROGRESS_CHANGED = "onProgressChanged(Landroid/widget/SeekBar;IZ)V"
internal const val ON_STOP_TRACKING = "onStopTrackingTouch(Landroid/widget/SeekBar;)V"
internal const val LOOK_FOR = "$PROGRESS_BAR->lookFor(Landroid/view/ViewGroup;Ljava/lang/Integer;)Ljava/lang/Integer;"
internal const val LOOKS_AGAIN = "$PROGRESS_BAR->looksAgain(Landroid/view/ViewGroup;)Z"

/** The trace name of the Reels scrubber registry's hand-over as a new reel shows, a kept literal. */
internal const val NEW_REELS_UNIT_SHOWN = ".onNewReelsUnitShown"

/** The trace name of the Reels scrubber render's check for a missing video, a kept literal. */
internal const val SCRUBBER_RENDER = "PersistentScrubberUtils.isAnySFVVideoDataNull"
/** The video params map key the Reels scrubber render checks for position 0 (#575, #715), a kept literal. */
internal const val REELS_VIEW_STATE_POSITION = "ReelsViewStatePosition"
internal const val DEFER_FIRST_REEL_BAR = "$PROGRESS_BAR->deferFirstReelBar(Z)Z"
internal const val IMMUTABLE_SET = "Lcom/google/common/collect/ImmutableSet;"
internal const val BORROWS_VIDEO = "$PROGRESS_BAR->borrowsVideo(Ljava/lang/String;)Z"

internal const val LENT = "$PROGRESS_BAR->lent(Ljava/lang/Object;)V"
internal const val SCRUBBER_KEY = "$PROGRESS_BAR->scrubberKey(Ljava/lang/Object;)Ljava/lang/String;"

/** Litho's component key setter, a kept name. */
internal const val SET_KEY = "setKey(Ljava/lang/String;)V"

/** The helper the patch adds to the scrubber's render class, which hands the render another player's video. */
internal const val REEL_VIDEO_HELPER = "hushfacebookReelVideo"

/** The helper the patch adds to the scrubber's render class, which keys a bar drawn on another player's video apart. */
internal const val REEL_KEY_HELPER = "hushfacebookKeyReel"
private const val MAP_ENTRY = "Ljava/util/Map\$Entry;"
internal const val PLAYER_SEEK = "HeroServicePlayer.seekToInternal"
internal const val EXACT_SEEK = "$PROGRESS_BAR->exactSeek(Ljava/lang/String;JZ)Z"
internal const val TAKES_TOUCH =
    "Lapp/morphe/extension/facebook/media/TapToSeek;->takesTouch(${SEEK_BAR}Landroid/view/MotionEvent;)Z"
internal const val TAKES_ACTION =
    "Lapp/morphe/extension/facebook/media/TapToSeek;->takesAction(${SEEK_BAR}ILandroid/os/Bundle;)Z"
internal const val ON_ACTION = "performAccessibilityAction(ILandroid/os/Bundle;)Z"
internal const val STEP_TARGET = "Lapp/morphe/extension/facebook/media/TapToSeek;->stepTarget(I)I"

/** An accessibility delegate's answer to an action, a kept name. */
internal const val ON_DELEGATE_ACTION = "performAccessibilityAction(Landroid/view/View;ILandroid/os/Bundle;)Z"
internal const val VIEW_GROUP = "Landroid/view/ViewGroup;"

internal const val ON_TOUCH = "onTouchEvent(Landroid/view/MotionEvent;)Z"
internal const val ON_DRAW = "onDraw(Landroid/graphics/Canvas;)V"
internal const val INVALIDATE = "Landroid/view/View;->invalidate()V"

/**
 * Keeps a video's progress bar on screen, in the players that hide theirs a few seconds in.
 *
 * The unified video scrubber, which is the bar of 581's Reels viewer, has an "active" look (full
 * height track, thumb at full alpha) and a "passive" one (a 2 dp line, thumb hidden) that Facebook
 * switches to before a touch and again about a second after a drag ends. Both are `()V` methods
 * that begin by tracing their own name, [SCRUBBER_ACTIVE] and [SCRUBBER_PASSIVE] (582 `LX/9d9;`
 * `A19` and `A1B`, 581 `LX/RV4;` `A18` and `A19`, 580 `LX/Rln;` `A15` and `A16`, 577 `LX/SHD;` `A18` and `A19`). The extension
 * goes first in the passive one, and while the switch is on it runs the active one instead, then
 * hides the scrubber's time label and returns. The passive look hides that label (a ViewGroup
 * holding the elapsed and total time, `A09` of the scrubber's views holder) and the active one
 * shows it, and only a drag updates the times, so without the hide the label would sit frozen at
 * 0:00 over the reel's author row. A drag still shows it, as the touch path calls the active look
 * itself and the seek bar listener sets the label's visibility. The hook hides the "most replayed"
 * graph over the bar too, the way the passive look does: the active look draws it for the reel the
 * scrubber is on, and only the passive look takes it away, so one reel's graph stayed over the next
 * reel's bar until a drag. A drag shows it as before. Facebook also hands its one Reels scrubber
 * reel after reel without asking for a look again, so a hook in the scrubber's light mount, on
 * its branch for another video, hides the graph and runs Facebook's own reset of the chapter marks
 * (582 `LX/9d9;->A0C`), which brings back the bar where the last reel's marks had drawn it (seen on
 * the emulator: a 2:15 clip's marks and graph on the 0:16 reel after it, which then had no bar).
 * With the time switch on, the label
 * stays instead, and the scrubber's progress update has Facebook's own time writer refresh it a few
 * times a second, which Facebook does only during a drag. That call goes where the update asks
 * whether you're dragging, which it reaches only after it has found the reel's position and length
 * usable and moved the bar. The writer checks neither and moves the bar too, so asked any earlier
 * it put the bar back at the start whenever the player wasn't ready, as on the first reel while
 * its player is handed over (issue #120). The active look starts with that writer too, so the hook
 * puts the bar back where it was after running it, as the passive look never moves the bar. Letting
 * go of a drag switches to the passive look just before Facebook reads the bar to seek, so on a reel
 * showing preview frames during the drag, whose player hasn't moved, the seek went back to where the
 * drag began, and where the reel's length wasn't known yet the bar went to the start. Facebook asks
 * for a look only on a touch or a change of look, so ahead of the refresh the update asks the
 * extension whether the scrubber's look still matches the switch, and runs the passive look when it
 * doesn't: flipped with Reels open, the bar had stayed thin (on) or full size with its time stopped
 * (off) until a touch or a restart.
 *
 * More hooks finish the Reels bar (582, issue #73). The scrubber's bar info says first whether a
 * reel has a bar at all, and Facebook says no for an ad, for what the viewer's config rules out and
 * for some reels it flags on its servers, so the info's builder asks the extension, and while kept
 * a reel with a known length gets one. The scrubber's minimum length check answers
 * yes, so a reel Facebook finds too short for a bar gets one. Its other length check, which gives a
 * short reel the look that fades the bar out (alpha 0) when a server flag is on, answers no. Both
 * hooks go on the Reels tab's scrubber too, which overrides the two checks. The scrubber's look
 * selector reports the looks that still hide the bar, for the diagnostic report, and skips a look
 * the bar has only when no hide is parked: a hide parked during a player change otherwise landed on
 * the next reel to reuse the scrubber.
 * And the wait before the scrubber's next progress update, Facebook's `defaultFrameDelayMs` of
 * 100 ms, drops to about a frame, so the bar moves smoothly instead of in visible steps.
 *
 * Facebook hands its Reels scrubber each reel that shows from one registry method tracing
 * [NEW_REELS_UNIT_SHOWN] (583 `LX/8fL;->A00`), which binds it to the reel's player and so runs the
 * light mount, where the next reel's reset lives (583 runs the mount inline there, 582 called the
 * scrubber base's `LX/9c4;->A0m`). That method returns before the bind when the
 * reel's player has no parameters yet or the reel has no id, and the scrubber stays on the last
 * reel: on a phone (#90, #120) the kept bar and its time stopped where the last reel was after Up
 * next played the next reel or after a swipe, and a touch showed 0:00 over the last reel's length,
 * read off the last reel's bar info, with no progress update running. So a hook right after the method reads
 * the reel's id tells the extension which reel the scrubber holds and which is on screen, one at the
 * method's single return asks whether the light mount ran (a hook first in the mount reports that),
 * and when it didn't, the extension hides the bar and its time until a reel takes the scrubber. A
 * hook first in the look selector hands the extension each look, and while the bar is hidden that
 * way a look that would show the last reel's bar is dropped. The light mount also starts the
 * scrubber's progress update, which stops for good when it can't draw the reel yet: the pager still
 * scrolling, no player ready, or no position or length, the last leaving the update marked as
 * running with nothing scheduled. Only the scroll settling and a change in the player's state start
 * it again, and after a fast double swipe on a phone both could come too early, so the reel on screen
 * played with its bar at the start and no time (#120). So the mount's hook hands the extension the
 * scrubber too, and the patch fills the extension's [UPDATE_AGAIN_STUB] with a run of the base's
 * progress update, which the extension calls every half second until the update draws the reel.
 * That update returns at once while the scrubber is marked as hidden for a scroll, a mark Facebook
 * sets and clears from its list scroll tracker. The tracker counts a view as scrolling until that
 * view reports it stopped, and after opening a reel from the feed and swiping on within a moment one
 * view never did, so every scrubber that registered for the next minute was told a scroll was on and
 * the bar and its time sat at 0:00 until the next swipe (#426). So the patch fills the extension's
 * [END_SCROLL_STUB] with a call to Facebook's own end of a scroll ([scrollHide], in [endScrollHelper]),
 * run only on a scrubber that still carries the mark, which shows the bar and starts its update again.
 *
 * The Reels footer lays the caption out from a seek bar status (582 `LX/AGv;` holding a `LX/AGw;`):
 * HIDDEN while a reel plays, VISIBLE while it's paused, DRAGGING during a drag. Only VISIBLE lifts
 * the caption, by about 35 dp, above where the bar and its time go. While playing it sat laid out
 * for Facebook's 2 dp line, so the kept bar and its time landed on the caption. So the holder starts
 * at VISIBLE instead of HIDDEN, and its update stores VISIBLE where it would store HIDDEN and stops
 * there when VISIBLE was already the status. DRAGGING still applies, and the HIDDEN after a drag
 * becomes VISIBLE, so the footer doesn't stay in its drag layout. The update runs only on a player
 * event, so the reel on screen as the switch went on kept its playing layout and its time label sat
 * on its caption (#73). So each holder reports itself to the extension as it's made, and its update,
 * handed no event (Facebook's code returns at once for one, and only the helper the patch adds to the
 * holder calls it so), takes HIDDEN to VISIBLE through Facebook's own store, Function1 call and event
 * while the bar is kept. The extension runs that helper on each holder as the switch goes on. A press
 * asks for DRAGGING, which isn't lifted, so with the overlay kept the status stays at VISIBLE through
 * it and the name and buttons don't drop (#120).
 *
 * Older builds' Reels viewer used a bottom bar plugin, named [REEL_SEEK_BAR_PLUGIN], sizes its SeekBar with two
 * static (SeekBar, plugin) methods (581 `LX/8sg;->A00` and `A01`, still present on every declared
 * build): one shrinks it to a 2 dp line,
 * hides the thumb and turns drags off, the other makes it full size with the thumb at full alpha
 * and drags on. Facebook shrinks it when a reel's controls go away and when the reel plays on, so
 * the extension goes first in the shrinking one, and while the switch is on it calls the other
 * instead and returns.
 *
 * A full-screen video's controls are a plugin built on one class, the superclass of the kept
 * [FULLSCREEN_CONTROLS] (581 `LX/ReC;`), which also carries Orion, live and Watch and more
 * controls. Its one method that calls [SEND_DELAYED] (581 `A16`) sets the timer whose message fades
 * the controls out, each time they show and each time they're touched. The extension goes first
 * there, and while the switch is on no timer is set, so the controls and their bar stay until a tap
 * hides them the way it always has.
 *
 * The newer Litho player hides its controls through an extension named [CONTROLS_EXTENSION] (581
 * `LX/RbF;`). Its one method that drops its pending callbacks and posts a runnable (581 `A0N`) sets
 * the hide 3 seconds after the controls are touched, 10 with accessibility on. There the hook
 * takes the place of that post alone ([noHidePostWhileKept]), since on 586 the method is shared
 * with fifteen other video extensions (#447). The extension's render also hands the same runnable to
 * a callback that posts it 3 seconds after the controls mount, the only hide the portrait video
 * viewer runs (a past live, a reel's details with the panel closed), so the hook also goes first in
 * that runnable's `run()` ([extensionFadeRunnable]). A tap still hides them, as the tap handler sends
 * the controls the hide itself.
 *
 * The player the video viewer's Enter fullscreen landscape mode opens on 577 to 581 runs on the
 * Reels controls component instead, whose updater traces [PLAYER_CONTROL_UPDATE] (581
 * `LX/87v;->Don`). A controller built with that updater's interface (581 `LX/87w;`) shows the
 * controls on a tap and posts its hide runnable (581 `LX/87x;`), whose `run()` asks the controller
 * to hide them about 3 seconds later. On 583 the updater is folded into the controller, a static
 * method of it (`LX/8Mz;->A00`), and the runnable is `LX/8N0;`. On 585 the updater is a class of its
 * own again, no interface (arm64 `LX/09hT;->A00`), that the controller (`LX/09hU;`) takes in its constructor. On the S25 (581, 2026-10-08) a stack trace of that hide went
 * from this `run()` through the controller to the updater, and none of the hooks above ran in that
 * player. So the same hook goes first in this `run()`. A tap still hides the controls, as the tap
 * handler calls the controller's hide itself.
 *
 * Tap the bar to seek (issue #125) is its own switch. The scrubber's SeekBar (582 `LX/9A0;`, found
 * from the base's `instance-of` on the bar it reads) runs one of two ways in its own
 * `onTouchEvent`, and a server setting picks which per account. Thumb-only turns away a press that
 * misses the thumb. Drag-anywhere hands every touch to Android's SeekBar, yet a tap there still
 * doesn't seek, as Facebook passes it on to the video. A drag that starts on the thumb seeks either
 * way. So the extension sees each touch first, holds a press that misses the thumb, and plays it
 * back to the handler as a drag from the thumb to where it lifted. On the emulator (2026-10-12)
 * the account ran drag-anywhere, where a hook at the thumb check never ran. On 583 (bar
 * `LX/9GA;`) the scrubber's listener can post its start of a scrub as a drag starts, so the
 * played drag lifts a moment later, after that start ran (#120).
 *
 * TalkBack's seek is a set progress, which on 591 no code of Facebook's answers: the bar's
 * accessibility delegate (`LX/0D8s;`) only takes a step forward or back, and hands anything else to
 * Android, which moves the thumb and tells the listener. The listener seeks as a drag ends, so the
 * video stayed. The step does start and end a drag, on the listener itself. So the extension runs that
 * step for a set progress ([takesActionsToSeek]), and [stepsToTarget] has it land on the one asked for.
 *
 * Opening a reel from the feed, the bar faded in about a second after the reel was playing (#359).
 * The bar is a Litho component (585 `LX/08NB;`, [reelVideoRead]) whose render looks up the player
 * for its own origin and the reel's video, and renders nothing while that player has no video data,
 * which the viewer's hasn't until well after the feed's player has handed the reel over (on the S22,
 * 1.1 to 1.4 s cold, 0.4 s warm, while the buttons and caption were drawn within 0.3 s). Facebook can
 * fall back to any player holding the same video, behind two server switches that were off on the
 * accounts seen, and a bar drawn on another player's data follows that player: the bar drew at once
 * and then sat at 0:00 and dimmed, as the feed's player had stopped, even after the viewer's own data
 * came. So while the bar is kept the render takes the video data from the other player, via
 * [reelVideoHelper], until the viewer's own has it, and the bar drawn on it gets a Litho key of its
 * own via [reelKeyHelper]: the render on the viewer's data then makes a bar with Facebook's usual
 * key, which Litho mounts afresh, on the viewer's player.
 *
 * In the default selection with its switch off: it only acts once the switch is turned on.
 */
@Suppress("unused")
val keepProgressBarPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Keep the progress bar",
    description = "Keeps every reel's progress bar full size and moving smoothly, with the time above it, so you can " +
        "drag it without tapping first. Also keeps a full-screen video's controls on screen until you tap, and " +
        "another switch lets a tap anywhere on the bar jump there. Starts off. Turn it on in Hushfacebook settings > " +
        "Video and audio.",
    default = true,
) {
    category("Playback")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        // Everything is found before anything changes, so a build missing one part is left as it was.
        val scrubber = vddScrubber(
            classDefByStrings(SCRUBBER_PASSIVE, StringComparisonType.EQUALS)
                .filterNot { it.type.startsWith(EXTENSION_CLASSES) },
            classDefByStrings(SCRUBBER_ACTIVE, StringComparisonType.EQUALS)
                .filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        ) { classDefByOrNull(it) }
        // The older bottom bar plugin is kept hooked where a build still has it, but needn't exist.
        val pluginHolders = classDefByStrings(REEL_SEEK_BAR_PLUGIN, StringComparisonType.EQUALS)
            .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        val plugin = if (pluginHolders.isEmpty()) null else reelSeekBarPlugin(pluginHolders)
        val sizes = plugin?.let {
            barSizes(it) {
                buildList {
                    classDefForEachReferencing(types = listOf(it.type)) { owner -> if (!owner.type.startsWith(EXTENSION_CLASSES)) add(owner) }
                }
            }
        }
        val controls = classDefByOrNull(FULLSCREEN_CONTROLS)?.superclass
            ?.let { classDefByOrNull(it) }
            ?: refuse("FeedFullscreenVideoControlsPlugin or the controls class it extends isn't in this APK")
        val timer = fadeTimer(controls)
        val controlsHide = extensionFadeTimer(
            classDefByStrings(CONTROLS_EXTENSION, StringComparisonType.EQUALS)
                .filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        ) { type ->
            buildList { classDefForEachReferencing(types = listOf(type)) { owner -> if (!owner.type.startsWith(EXTENSION_CLASSES)) add(owner) } }
        }
        val (fade, fadeRun) = extensionFadeRunnable(controlsHide.method, { classDefByOrNull(it) }, controlsHide.post)
        val updater = controlsUpdater(
            classDefByStrings(PLAYER_CONTROL_UPDATE, StringComparisonType.EQUALS)
                .filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        ) { classDefByOrNull(it) }
        val graph = graphHide(scrubber) { classDefByOrNull(it) }
        val scrubberClass = classDefByOrNull(scrubber.type) ?: refuse("${scrubber.type} went missing")
        val progress = progressUpdate(
            classDefByStrings(SCRUBBER_UPDATE, StringComparisonType.EQUALS)
                .filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        )
        if (progress.base.type != scrubberBase(scrubber) || progress.base.type !in listOfNotNull(scrubberClass.type, scrubberClass.superclass)) {
            refuse("${progress.base.type}, which updates the progress, isn't the class holding ${scrubber.type}'s views")
        }
        val stringTables: (MethodReference) -> Method? = { call -> classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) } }
        val checksOwner = lengthCheckOwner(scrubberClass, progress.base, stringTables)
        val lengthChecks = scrubberLengthChecks(checksOwner, stringTables)
        progress.body.freeLocalsAt(PATCH, dragCheck(progress.body, progress), 2)
        val info = barInfo(progress.base, lengthChecks?.minimum)
        val handOver = reelHandOver(
            classDefByStrings(NEW_REELS_UNIT_SHOWN, StringComparisonType.EQUALS)
                .filterNot { it.type.startsWith(EXTENSION_CLASSES) },
            progress.base.type,
        )
        handOver.method.freeLocalsAt(PATCH, handOver.at, 3, parameters = true)
        val returns = registryReturns(handOver) {
            buildList {
                classDefForEachReferencing(types = listOf(handOver.method.definingClass)) { caller ->
                    if (caller.methods.any { method -> method.implementation?.instructions?.any { callsMethod(it, handOver.method) } == true }) add(caller)
                }
            }
        }
        val another = anotherVideo(progress.base, info.builder.returnType, handOver)
        // The short stops' hooks go in between the id's test and the return, where an inlined mount's would too.
        if (another.mount.sameAs(handOver.method) && another.mount.definingClass == handOver.method.definingClass) {
            refuse("${handOver.method.definingClass}->${handOver.method.name} runs the light mount inline, so its short stops can't be told apart")
        }
        val stops = shortStops(handOver)
        val load = scrubberLoad(progress.base, another, returns)
        load.method.freeLocalsAt(PATCH, load.at, 3)
        val holderClear = holderClear(progress.base, returns)
        holderClear.method.freeLocalsAt(PATCH, holderClear.store, 2, targets = listOf(holderClear.store + 1))
        // #632: the extension has the registry hand a scrubber that reloaded on its reel that reel again.
        val held = heldHandOver(progress.base, load, returns) { classDefByOrNull(it) }
        // Only a mount of the base's own is run virtually, so only then can a class extending it skip it.
        val baseMount = another.mount.definingClass == progress.base.type
        val delay = frameDelay(progress)
        val video = reelVideoRead(
            classDefByStrings(SCRUBBER_RENDER, StringComparisonType.EQUALS)
                .filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        )
        val selector = lookSelector(progress.base, scrubber)
        val skip = sameLookSkip(selector) { classDefByOrNull(it) }
        val status = seekBarStatus(
            classDefByStrings(STATUS_DRAGGING, StringComparisonType.EQUALS)
                .filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        )
        val visibility = footerVisibility(
            classDefByStrings(FOOTER_SEEKING, StringComparisonType.EQUALS)
                .filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        )
        val controllers = mutableListOf<ClassDef>()
        val statusOwners = mutableListOf<ClassDef>()
        val visibilityOwners = mutableListOf<ClassDef>()
        val checkHolders = mutableListOf<ClassDef>()
        val mountHolders = mutableListOf<ClassDef>()
        val scrubberSubclasses = mutableListOf<ClassDef>()
        val barListeners = mutableListOf<ClassDef>()
        val liftSites = mutableListOf<PlayingLift>()
        // Each list wants a class naming one of these: the scrubber it extends, the listener it
        // implements, a field's type, the updater its constructor takes, or a type in the signature
        // of a method it shares with the scrubber or the base. A folded updater or a signature of
        // primitives alone names nothing to look for, and then every class is read (#216).
        val shared = listOfNotNull(lengthChecks?.minimum, lengthChecks?.short, another.mount.takeIf { baseMount })
            .map { method -> (method.parameterTypes.map(CharSequence::toString) + method.returnType).firstOrNull { it.length > 1 } }
        val named = listOf(scrubber.type, SEEK_BAR_LISTENER, status.type, FUNCTION1, updater.type) + shared.filterNotNull()
        val walk: ((ClassDef) -> Unit) -> Unit = if (updater.folded || null in shared) {
            { visit -> classDefForEach(visit) }
        } else {
            { visit -> classDefForEachReferencing(types = named, block = visit) }
        }
        walk visit@{
            if (it.type.startsWith(EXTENSION_CLASSES)) return@visit
            if (it.superclass == scrubber.type) scrubberSubclasses += it
            if (SEEK_BAR_LISTENER in it.interfaces) barListeners += it
            if (takesUpdater(it, updater)) controllers += it
            if (it.fields.any { field -> field.type == status.type }) statusOwners += it
            liftSites += playingLifts(it, status)
            if (it.fields.any { field -> field.type == FUNCTION1 }) visibilityOwners += it
            if (lengthChecks != null && it.type != checksOwner.type &&
                it.methods.any { method -> method.sameAs(lengthChecks.minimum) || method.sameAs(lengthChecks.short) }
            ) {
                checkHolders += it
            }
            if (baseMount && it.type != progress.base.type && it.methods.any { method -> method.sameAs(another.mount) }) mountHolders += it
        }
        val chapters = chapterReset(scrubberClass, scrubber, scrubberSubclasses) { classDefByOrNull(it) }
        val (hider, hiderRun) = controlsHideRunnable(controllers) { classDefByOrNull(it) }
        val footer = statusHolder(statusOwners, status)
        checkFooterLift(statusOwners.first { it.type == footer.type }, footer)
        val footerSeek = footerSeek(visibilityOwners, visibility)
        if (liftSites.isEmpty()) refuse("no Reels footer column adds its paused lift after testing for ${status.visible}")
        if (classDefByOrNull(PROGRESS_BAR)?.methods?.any(::isLiftFooterStub) != true) {
            refuse("$PROGRESS_BAR has no static boolean $LIFT_FOOTER_STUB(Object)")
        }
        if (classDefByOrNull(PROGRESS_BAR)?.methods?.any(::isUpdateAgainStub) != true) {
            refuse("$PROGRESS_BAR has no static void $UPDATE_AGAIN_STUB(Object)")
        }
        checkUpdateAgain(progress)
        if (classDefByOrNull(PROGRESS_BAR)?.methods?.any(::isEndScrollStub) != true) {
            refuse("$PROGRESS_BAR has no static boolean $END_SCROLL_STUB(Object)")
        }
        val scroll = scrollHide(progress) { classDefByOrNull(it) }
        checkEndScroll(progress, scroll) { classDefByOrNull(it) }
        checkHandOverAgain(returns, another) { classDefByOrNull(it) }
        val overrides = if (lengthChecks == null) emptyList() else {
            lengthCheckOverrides(checkHolders, checksOwner.type, listOf(lengthChecks.minimum, lengthChecks.short)) {
                classDefByOrNull(it)?.superclass
            }
        }
        val skippedMounts = mountOverridesSkippingBase(mountHolders, progress.base.type, another.mount) {
            classDefByOrNull(it)?.superclass
        }
        if (skippedMounts.isNotEmpty()) {
            refuse("${skippedMounts.joinToString()} override the light mount ${another.mount.name} without calling the base's, so the next reel's reset wouldn't run there")
        }
        val barType = scrubberSeekBar(progress.base, scrubber.barField)
        // The extension takes the bar as a SeekBar, and the verifier holds the class to that.
        if (!extendsType(barType, SEEK_BAR) { classDefByOrNull(it)?.superclass }) refuse("$barType, the scrubber's bar, isn't a SeekBar")
        val bar = classDefByOrNull(barType) ?: refuse("$barType, the scrubber's SeekBar, isn't in this APK")
        val touch = barTouch(bar)
        val step = barStep(bar, touch) { classDefByOrNull(it) }
        val release = barRelease(barListeners, progress.base.type)
        val seek = playerSeek(
            classDefByStrings(PLAYER_SEEK, StringComparisonType.EQUALS).filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        )
        // The bar's seek on a live video, which Facebook skips unless the player was marked rewound (#482).
        val seekRequest = seekRequest(
            classDefByStrings(SEEK_REQUEST_FORMAT, StringComparisonType.EQUALS)
                .filterNot { it.type.startsWith(EXTENSION_CLASSES) },
        )
        scrubberSeekSite(release.method, seekRequest)
        val liveChecks = mutableListOf<LiveSeekCheck>()
        classDefForEachReferencing(types = listOf(seekRequest.type)) { holder ->
            if (!holder.type.startsWith(EXTENSION_CLASSES)) liveChecks += liveSeekChecks(holder, seekRequest)
        }
        val liveCheck = liveChecks.singleOrNull()
            ?: refuse("${liveChecks.size} seek handlers skip a live video's ${seekRequest.type}, expected one")
        checkLiveSeekThrough(liveCheck)
        val player = classDefByOrNull(liveCheck.live.definingClass) ?: refuse("${liveCheck.live.definingClass}, the player, isn't in this APK")
        val liveNow = liveNowField(classDefByOrNull(VIDEO_PLAYER_PARAMS) ?: refuse("VideoPlayerParams isn't in this APK"))
        val liveRewind = liveRewind(player, liveCheck, liveNow)
        // The scrubber search results open a live video with seeks from its bar straight in the player's own seek.
        val liveGate = liveGate(player, liveCheck, liveNow, liveRewind)
        // Search results open some live videos with settings that say they aren't live, whose seeks skip the live offset.
        val liveShift = liveShift(player, liveCheck) { classDefByOrNull(it) }

        mutableClassDefBy(scrubber.type).methods.single { it.sameAs(scrubber.passive) }
            .activeInstead(scrubber, graph)
        // Each hook goes in below the ones that follow it, so their indices, the unpatched methods', hold:
        // the hand-over's return first, then the mount, which 583 runs inline between the two, then the
        // hook at the id's test. The bar's start-over goes in before the clear, so the clear lands in
        // front of it and every way out of the clear, a no included, runs it.
        val handOverMethod = mutableClassDefBy(handOver.method.definingClass).methods.single { it.sameAs(handOver.method) }
        handOverMethod.checksHandOver(handOver)
        handOverMethod.notesShortStops(stops)
        mutableClassDefBy(another.mount.definingClass).methods.single { it.sameAs(another.mount) }.apply {
            startsNextReelOver(scrubber, another)
            clearsLastReel(scrubber, graph, chapters, another)
            reportsMount(scrubber, another)
        }
        handOverMethod.notesHandOver(handOver, scrubber, another)
        // The registry's two early returns come ahead of the hook at the id's test, the later one first.
        // Up to 585 the registry's method is the hand-over's, on the Android 9 build a caller of it.
        mutableClassDefBy(returns.method.definingClass).methods.single { it.sameAs(returns.method) }.apply {
            notesNoScrubber(returns)
            notesRegistryAsk(returns)
            keepsAsk(returns)
        }
        mutableClassDefBy(progress.base.type).methods.single { it.sameAs(load.method) }.reportsLoad(scrubber, load, another)
        mutableClassDefBy(progress.base.type).methods.single { it.sameAs(holderClear.method) }.keepsNewerHolder(holderClear, load, returns)
        // 584 has no length checks of their own: the bar info hook answers them in the builder.
        if (lengthChecks != null) {
            mutableClassDefBy(checksOwner.type).methods.single { it.sameAs(lengthChecks.minimum) }.longEnoughWhileKept()
            mutableClassDefBy(checksOwner.type).methods.single { it.sameAs(lengthChecks.short) }.notShortWhileKept()
        }
        for ((type, check) in overrides) {
            val method = mutableClassDefBy(type).methods.single { it.sameAs(check) }
            if (check.sameAs(lengthChecks!!.minimum)) method.longEnoughWhileKept() else method.notShortWhileKept()
        }
        mutableClassDefBy(progress.base.type).methods.single { it.sameAs(info.builder) }.hasBarWhileKept(info)
        // The look check goes in after the time refresh, at the index the refresh took, so it lands
        // in front of it and a no to the look check still runs the refresh.
        mutableClassDefBy(progress.base.type).methods.single { it.sameAs(progress.body) }.apply {
            updateKeptBar(progress, scrubber)
        }
        mutableClassDefBy(progress.base.type).methods.single { it.sameAs(delay) }.smoothWhileKept()
        val redraw = scrubberRedraw(video) { classDefByOrNull(it) }
        if (redraw == null) patchLog.warning("$PATCH: the Reels scrubber's redraw count wasn't found, so a scrubber Facebook leaves out stays out until the next reel")
        borrowsReelVideo(video, reelBarReturn(video) { classDefByOrNull(it) }, redraw)
        // The skip's index is the unpatched selector's, so its hook goes in before the one at the top.
        mutableClassDefBy(progress.base.type).methods.single { it.sameAs(selector) }.apply {
            replacesParkedLook(skip)
            countsLook()
            asksLook(scrubber)
        }
        // The footer is reported after its start is lifted, at the same index, so the report lands in front.
        mutableClassDefBy(footer.type).methods.single { it.sameAs(footer.constructor) }.apply {
            startsLifted(footer, status)
            reportsFooter(footer)
        }
        // The lift on ask jumps to the store staysLifted follows, so staysLifted goes in first.
        mutableClassDefBy(footer.type).methods.single { it.sameAs(footer.update) }.apply {
            staysLifted(footer, status)
            staysLiftedOnPress(footer, status)
            liftsWhenAsked(footer, status)
        }
        fillFooterLift(footer)
        // A later site's hooks go in first, so an earlier one's indices in the same method hold.
        for (site in liftSites.sortedByDescending { it.test }) {
            mutableClassDefBy(site.type).methods.single { it.sameAs(site.method) }.roomWhilePlaying(site)
        }
        mutableClassDefBy(footerSeek.type).methods.single { it.sameAs(footerSeek.method) }.keepsOverlayOnPress(footerSeek, visibility)
        fillUpdateAgain(progress)
        fillEndScroll(progress, scroll)
        fillHandOverAgain(returns, another)
        fillHandOverHeld(progress.base.type, held, returns, load)
        if (plugin != null && sizes != null) {
            if (sizes.shrink != null && sizes.fullSize != null) {
                mutableClassDefBy(plugin.type).methods.single { it.sameAs(sizes.shrink) }.fullSizeInstead(plugin.type, sizes.fullSize)
            }
            sizes.inlined.forEach { inlined ->
                mutableClassDefBy(inlined.method.definingClass).methods.single { it.sameAs(inlined.method) }
                    .fullSizeInstead(inlined, plugin.type, sizes.fullSize)
            }
        }
        mutableClassDefBy(controls.type).methods.single { it.sameAs(timer) }.noTimerWhileKept()
        mutableClassDefBy(controlsHide.owner.type).methods.single { it.sameAs(controlsHide.method) }
            .noHidePostWhileKept(controlsHide.extension)
        mutableClassDefBy(fade.type).methods.single { it.sameAs(fadeRun) }.noTimerWhileKept()
        mutableClassDefBy(hider.type).methods.single { it.sameAs(hiderRun) }.noTimerWhileKept()
        mutableClassDefBy(barType).methods.single { it.sameAs(touch) }.takesTapsToSeek()
        mutableClassDefBy(barType).takesActionsToSeek()
        mutableClassDefBy(step.method.definingClass).methods.single { it.sameAs(step.method) }.stepsToTarget(step)
        mutableClassDefBy(seek.definingClass).methods.single { it.sameAs(seek) }.requestsExactTap()
        val listener = mutableClassDefBy(release.method.definingClass)
        listener.methods.single { it.name == "onProgressChanged" }.releaseOnly(release, liveCheck)
        listener.methods.single { it.sameAs(release.method) }.apply {
            reportsBarRelease(release)
            reportsScrubberSeek(seekRequest)
        }
        mutableClassDefBy(liveCheck.method.definingClass).methods.single { it.sameAs(liveCheck.method) }
            .letsLiveSeekThrough(liveCheck)
        mutableClassDefBy(liveRewind.player).methods.single { it.sameAs(liveGate.method) }.rewindsForTheBar(liveGate)
        fillLiveRewound(liveRewind)
        fillLiveShift(liveShift)
        enableStatus("keepProgressBar")
    }
}

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

private fun Method.sameAs(other: Method) = name == other.name && returnType == other.returnType &&
    parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)

private fun Method.calls(reference: String) = implementation?.instructions?.any {
    it.opcode.name.startsWith("invoke") && (it as ReferenceInstruction).reference.toString() == reference
} == true

/**
 * The Reels viewer's bottom progress bar plugin: the one class of [holders] with a `()String`
 * method loading [REEL_SEEK_BAR_PLUGIN], the name the plugin gives itself.
 */
internal fun reelSeekBarPlugin(holders: List<ClassDef>): ClassDef {
    val plugins = holders.filter { holder ->
        methodsHolding(holder, REEL_SEEK_BAR_PLUGIN).any {
            it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/String;" &&
                !AccessFlags.STATIC.isSet(it.accessFlags)
        }
    }.distinctBy { it.type }
    return plugins.singleOrNull()
        ?: refuse("expected one plugin naming itself \"$REEL_SEEK_BAR_PLUGIN\", found ${plugins.size}")
}

/** The unified scrubber's class and its two looks. */
internal class ScrubberLooks(
    val type: String,
    val active: Method,
    val passive: Method,
    /** The scrubber's field holding its views (582 `LX/9c4;->A0J`), and the time label field in that holder (`A09`). */
    val viewsField: String,
    val labelField: String,
    /** The SeekBar field in that holder (582 `LX/9DH;->A0A`). */
    val barField: String,
    /** The method hiding the time label: [passive], or from 588 the static helper it calls. */
    val labelHide: Method,
)

/**
 * The class whose field holds the scrubber's views, which also runs its progress update: the
 * abstract base the scrubber extends up to 583 (583 `LX/9gJ;`), and on 584, where Redex merged the
 * scrubber's looks into that base (`LX/9ix;`, UDDScrubberBasePlugin), the scrubber itself.
 */
internal fun scrubberBase(looks: ScrubberLooks): String = looks.viewsField.substringBefore("->")

/**
 * The scrubber class: the one of [holders] with an instance `()V` method tracing
 * [SCRUBBER_ACTIVE] and another tracing [SCRUBBER_PASSIVE]. 587 moved the active look's body to the
 * scrubber's one subclass (`LX/0A6t;->A1F`), leaving the scrubber (`LX/0A6u;`) an abstract
 * declaration of it, so a scrubber tracing no active look takes that body when exactly one subclass
 * among [activeHolders] traces it and the scrubber declares it abstract, which keeps a call of the
 * look through the scrubber valid. Refuses unless there's exactly one such class with exactly one
 * method of each.
 */
internal fun vddScrubber(
    holders: List<ClassDef>,
    activeHolders: List<ClassDef> = holders,
    classOf: (String) -> ClassDef? = { null },
): ScrubberLooks {
    fun look(holder: ClassDef, string: String) = methodsHolding(holder, string).filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" && it.parameterTypes.isEmpty()
    }
    fun active(holder: ClassDef): Method? {
        val own = look(holder, SCRUBBER_ACTIVE)
        if (own.isNotEmpty()) return own.singleOrNull()
        val body = activeHolders.distinctBy { it.type }.filter { it.superclass == holder.type }
            .flatMap { look(it, SCRUBBER_ACTIVE) }.singleOrNull() ?: return null
        return body.takeIf {
            holder.methods.any {
                AccessFlags.ABSTRACT.isSet(it.accessFlags) && it.name == body.name && it.returnType == "V" && it.parameterTypes.isEmpty()
            }
        }
    }
    val scrubbers = holders.distinctBy { it.type }.filter { active(it) != null && look(it, SCRUBBER_PASSIVE).size == 1 }
    val scrubber = scrubbers.singleOrNull()
        ?: refuse("expected one class tracing both \"$SCRUBBER_ACTIVE\" and \"$SCRUBBER_PASSIVE\", found ${scrubbers.size}")
    val passive = look(scrubber, SCRUBBER_PASSIVE).single()
    val (labelHide, fields) = timeLabelHide(scrubber, passive, classOf)
    val (viewsField, labelField) = fields
    val barField = seekBarField(passive, labelField.substringBefore("->"))
    return ScrubberLooks(scrubber.type, active(scrubber)!!, passive, viewsField, labelField, barField, labelHide)
}

/**
 * The SeekBar field of the scrubber's views class [views], read from the passive look, which sizes
 * the bar: every `iget-object` there of a [SEEK_BAR] field that [views] declares. Refuses unless
 * that's exactly one field.
 */
internal fun seekBarField(passive: Method, views: String): String {
    val found = passive.implementation!!.instructions.mapNotNull { instruction ->
        ((instruction as? ReferenceInstruction)?.takeIf { instruction.opcode == Opcode.IGET_OBJECT }?.reference as? FieldReference)
            ?.takeIf { it.type == SEEK_BAR && it.definingClass == views }?.toString()
    }.distinct()
    return found.singleOrNull()
        ?: refuse("${passive.definingClass}->${passive.name} reads ${found.size} SeekBar fields off $views, expected the one bar")
}

/**
 * The time label's two fields, read from where the passive look hides the label: the one
 * `iget-object` of a [VIEW_GROUP] field, straight after the `iget-object` of the scrubber's own
 * field that holds the views class declaring it. That field is declared on the scrubber, or on the
 * abstract base it extends: 582 moved the scrubber's fields and its looks' signatures to a base
 * (`LX/9c4;`, `LX/9d9;` overriding the looks), and its looks read the fields through the base.
 * 588 moved the hide itself out of the look into a static `(scrubber)V` helper of the scrubber
 * (`LX/0DtI;->A0H`), so the helpers the look calls are read with it. 589 keeps those helpers on the
 * class extending the scrubber that the look casts itself to (`LX/0A4b;`, found through [classOf]),
 * with more parameters after the scrubber, and reads the label in two of them. 591's hide is a
 * helper of one of those (`LX/0D7x;->A0I`, which `A0O` calls). Returns the method that hides the
 * label and the two fields. Refuses unless that's exactly one field.
 */
internal fun timeLabelHide(
    scrubber: ClassDef,
    passive: Method,
    classOf: (String) -> ClassDef? = { null },
): Pair<Method, Pair<String, String>> {
    val owners = setOf(scrubber.type) + listOfNotNull(scrubber.superclass)
    fun helpersOf(method: Method) = method.implementation?.instructions?.toList().orEmpty()
        .filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
        .filter { it.returnType == "V" && it.parameterTypes.firstOrNull()?.toString() == it.definingClass }
        .mapNotNull { call ->
            val owner = if (call.definingClass == scrubber.type) scrubber else
                classOf(call.definingClass)?.takeIf { it.superclass == scrubber.type }
            val params = call.parameterTypes.map(CharSequence::toString)
            owner?.methods?.singleOrNull { it.name == call.name && it.parameterTypes.map(CharSequence::toString) == params && it.returnType == "V" }
        }
    fun labelReads(methods: List<Method>) = methods.flatMap { method ->
        val code = method.implementation?.instructions?.toList().orEmpty()
        code.indices.mapNotNull { index ->
            val label = (code[index] as? ReferenceInstruction)?.takeIf { it.opcode == Opcode.IGET_OBJECT }?.reference as? FieldReference
            val views = (code.getOrNull(index - 1) as? ReferenceInstruction)?.takeIf { it.opcode == Opcode.IGET_OBJECT }?.reference as? FieldReference
            if (label != null && views != null && label.type == VIEW_GROUP && views.definingClass in owners &&
                views.type == label.definingClass
            ) {
                Triple(method, index, views.toString() to label.toString())
            } else {
                null
            }
        }
    }
    val helpers = helpersOf(passive).distinctBy { "${it.definingClass}->${it.name}" }
    val found = labelReads(listOf(passive) + helpers)
    val fields = found.map { it.third }.distinct()
    val field = fields.singleOrNull()
        ?: refuse("${scrubber.type}->${passive.name} reads ${fields.size} view group fields off the scrubber's views, expected the one time label")
    // 589 reads the label in two helpers, one fading it in and one hiding it: the hide makes it INVISIBLE (4).
    fun hides(read: Triple<Method, Int, Pair<String, String>>) = read.third == field &&
        read.first.implementation!!.instructions.drop(read.second).take(LABEL_HIDE_REACH).any { (it as? WideLiteralInstruction)?.wideLiteral == INVISIBLE }
    val hide = found.firstOrNull(::hides)
        ?: labelReads(helpers.flatMap(::helpersOf).distinctBy { "${it.definingClass}->${it.name}" }).firstOrNull(::hides)
        ?: found.first()
    return hide.first to field
}

/** How far past the label's read its hide sets it INVISIBLE. */
private const val LABEL_HIDE_REACH = 8
private const val INVISIBLE = 4L

/** The "most replayed" graph over the scrubber's bar: the views holder's field holding it, and the flag hiding it. */
internal class GraphHide(val graphField: String, val hiddenField: String)

/**
 * The "most replayed" graph (582 `LX/9DH;->A01`, a `LX/9DE;` built on `LX/ZHy;`) and its hidden
 * flag (`LX/ZHy;->A07`), read from the passive look, which hides it: of the boolean flags the look
 * sets on a view right before redrawing it, the one whose class's own `onDraw` returns at once while
 * it's set, and the one field of the views holder the look reads whose type is that class or extends
 * it, looked up through [classOf]. The look also redraws the chapter marks over the bar (`LX/9DG;`)
 * after setting a flag, but their `onDraw` goes on drawing. Refuses unless there's one of each.
 */
internal fun graphHide(looks: ScrubberLooks, classOf: (String) -> ClassDef?): GraphHide {
    val where = "${looks.type}->${looks.passive.name}"
    val views = looks.labelField.substringBefore("->")
    val code = looks.passive.implementation!!.instructions.toList()
    val flags = code.indices.mapNotNull { index ->
        val store = code[index] as? TwoRegisterInstruction
        val redraw = code.getOrNull(index + 1) as? FiveRegisterInstruction
        if (store == null || code[index].opcode != Opcode.IPUT_BOOLEAN || redraw == null ||
            code[index + 1].opcode != Opcode.INVOKE_VIRTUAL || code[index + 1].reference() != INVALIDATE ||
            redraw.registerCount != 1 || redraw.registerC != store.registerB
        ) {
            null
        } else {
            (code[index] as ReferenceInstruction).reference as FieldReference
        }
    }.distinctBy { it.toString() }
    val hiding = flags.filter { skipsDrawing(classOf(it.definingClass), it.toString()) }
    val flag = hiding.singleOrNull()
        ?: refuse("$where sets ${hiding.size} flag(s) a view stops drawing on, expected the one hiding the most replayed graph")
    val graphs = code.mapNotNull { instruction ->
        ((instruction as? ReferenceInstruction)?.takeIf { instruction.opcode == Opcode.IGET_OBJECT }?.reference as? FieldReference)
            ?.takeIf { it.definingClass == views && extendsType(it.type, flag.definingClass) { type -> classOf(type)?.superclass } }
            ?.toString()
    }.distinct()
    val graph = graphs.singleOrNull()
        ?: refuse("$where reads ${graphs.size} fields of $views holding a ${flag.definingClass}, expected the one graph")
    return GraphHide(graph, flag.toString())
}

/**
 * Whether [view]'s own [ON_DRAW] returns straight away while [flag] is set: an `iget-boolean` of it,
 * then an `if-nez` of that value jumping to a `return-void`.
 */
internal fun skipsDrawing(view: ClassDef?, flag: String): Boolean {
    val draw = view?.methods?.singleOrNull {
        "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == ON_DRAW && it.implementation != null
    } ?: return false
    val code = draw.implementation!!.instructions.toList()
    val flow = ControlFlow.of(draw)
    return code.indices.any { index ->
        val read = code[index] as? TwoRegisterInstruction
        val branch = code.getOrNull(index + 1) as? OneRegisterInstruction
        read != null && code[index].opcode == Opcode.IGET_BOOLEAN && code[index].reference() == flag &&
            branch != null && code[index + 1].opcode == Opcode.IF_NEZ && branch.registerA == read.registerA &&
            flow.normal[index + 1].any { it != index + 2 && code[it].opcode == Opcode.RETURN_VOID }
    }
}

/**
 * Facebook's reset of the chapter marks over the bar ([method]), run on a scrubber of class [owner],
 * or, when [field] is set, on what that field of the scrubber holds.
 */
internal class ChapterReset(val owner: String, val method: Method, val field: String?) {
    /** The reset as a call names it. */
    val call get() = "${method.definingClass}->${method.name}(${method.parameterTypes.single()})V"
}

/**
 * Facebook's reset of the chapter marks over the bar (582 `LX/9d9;->A0C`, 584 `LX/7la;->A01`),
 * which its chapter callback runs for a reel with none: a static method taking one object of its own
 * class that clears a list, sets a view's visibility (the marks go) and sets the alpha of a view to
 * 1.0 after reading the bar (the bar the marks drew over comes back, for the looks that show it).
 * Applying marks clears and hides too, but puts the bar's alpha at 0, so the 1.0 tells the two
 * apart. Up to 583 it's a method of [scrubber], taking the scrubber. 584 merged the scrubber's looks
 * into its base and left the marks to a helper the concrete scrubber holds (`LX/9iw;->A04`, a
 * `LX/7la;` whose own field leads back to the scrubber): then it's a method of the class of a final
 * instance field one of [subclasses], the classes extending [scrubber], declares, looked up through
 * [classOf]. 585's Android 9 build has the scrubber itself hold it (`LX/0AFM;->A04`, a `LX/09Rz;`
 * reset by `A01`), which is looked at when no subclass holds one. Refuses unless there's one, and
 * when it's private, since the light mount runs it.
 */
internal fun chapterReset(
    scrubber: ClassDef,
    looks: ScrubberLooks,
    subclasses: List<ClassDef> = emptyList(),
    classOf: (String) -> ClassDef? = { null },
): ChapterReset {
    fun resets(owner: ClassDef) = owner.methods.filter { method ->
        val code = method.implementation?.instructions ?: return@filter false
        AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
            method.parameterTypes.map(CharSequence::toString) == listOf(owner.type) &&
            method.calls(LIST_CLEAR) && method.calls(SET_VISIBILITY) && method.calls(SET_VIEW_ALPHA) &&
            code.any { it.reference() == looks.barField } &&
            code.any { (it as? NarrowLiteralInstruction)?.narrowLiteral == FULL_ALPHA }
    }
    fun heldBy(holders: List<ClassDef>) = holders.distinctBy { it.type }.flatMap { holder ->
        holder.fields.filter {
            !AccessFlags.STATIC.isSet(it.accessFlags) && AccessFlags.FINAL.isSet(it.accessFlags) && it.type.startsWith("L")
        }.flatMap { field ->
            val helper = classOf(field.type) ?: return@flatMap emptyList()
            resets(helper).map { ChapterReset(holder.type, it, "${holder.type}->${field.name}:${field.type}") }
        }
    }
    val own = resets(scrubber).map { ChapterReset(scrubber.type, it, null) }
    val held = if (own.isNotEmpty()) emptyList() else heldBy(subclasses).ifEmpty { heldBy(listOf(scrubber)) }
    val found = own + held
    val reset = found.singleOrNull()
        ?: refuse("${scrubber.type} and what its subclasses hold have ${found.size} static method(s) clearing its chapter marks and showing the bar again, expected one")
    if (AccessFlags.PRIVATE.isSet(reset.method.accessFlags)) {
        refuse("${reset.call}, the chapter reset, is private, so the light mount can't run it")
    }
    return reset
}

/**
 * The scrubber's light mount: the method it's in ([mount]), the index of its trace, where it starts
 * ([start]), the index where its branch for another video starts ([at]), the register holding the
 * scrubber from [start] to [at] ([scrubber]), the base's field holding the bar info it built last
 * ([info], 583 `LX/9gJ;->A06`) and the info's video id ([id], 583 `LX/AOM;->A01`), both as the mount
 * reads them before comparing. Up to 582 the mount is a method of the scrubber base, the scrubber its
 * p0. On 583 Redex inlined it into the Reels scrubber registry's hand-over (`LX/8fL;->A00`), which
 * keeps the scrubber in a local.
 */
internal class AnotherVideo(
    val mount: Method,
    val start: Int,
    val at: Int,
    val scrubber: Int,
    val info: String,
    val id: String,
)

/** Whether [instruction] writes [register], or a wide pair holding it. */
private fun writes(instruction: Instruction, register: Int): Boolean {
    val destination = (instruction as? OneRegisterInstruction)?.registerA ?: return false
    if (!instruction.opcode.setsRegister()) return false
    return destination == register || (instruction.opcode.setsWideRegister() && destination + 1 == register)
}

/**
 * The scrubber's light mount, which Facebook runs each time it hands its one Reels scrubber another
 * reel (its `onLoad` runs once), from its trace of [SCRUBBER_LIGHT_MOUNT]: up to 582 the one instance
 * method of [base] with a single parameter tracing it (582 `LX/9c4;->A0m`), and on 583, where Redex
 * inlined the mount, the registry's [handOver] (`LX/8fL;->A00`), between its test of the reel's id and
 * its return. It compares the new video's id with the one in the bar info it built last, a String
 * field of [barInfo] read off the scrubber, through `areEqual`, and an `if-nez` of that skips the reset
 * of the bar's state for the same video. 583 rebuilds the bar info between the compare and its
 * `if-nez`, so only code that runs straight on and leaves the answer alone may sit there, and 584 (the
 * hand-over is `LX/9UY;->A00`) gets there through a `goto`, its branch for a scrubber with no bar info
 * yet moved below the mount and jumping back to the compare. Returns the mount and the index right
 * after that `if-nez`, where only the branch for another video goes on. Refuses unless all that holds,
 * with no jump onto that index or the trace, no way into the stretch between them but from the trace or
 * the stretch itself, and the scrubber's register left alone along it.
 */
internal fun anotherVideo(base: ClassDef, barInfo: String, handOver: ReelHandOver): AnotherVideo {
    fun traces(method: Method) = method.implementation?.instructions?.toList().orEmpty().withIndex().filter { (_, it) ->
        (it.opcode == Opcode.CONST_STRING || it.opcode == Opcode.CONST_STRING_JUMBO) &&
            ((it as ReferenceInstruction).reference as StringReference).string == SCRUBBER_LIGHT_MOUNT
    }.map { it.index }
    val own = methodsHolding(base, SCRUBBER_LIGHT_MOUNT).filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" && it.parameterTypes.size == 1
    }
    val inlined = listOf(handOver.method).filter { traces(it).isNotEmpty() }
    val mounts = own + inlined
    val mount = mounts.singleOrNull()
        ?: refuse("${base.type} and the hand-over have ${mounts.size} method(s) tracing \"$SCRUBBER_LIGHT_MOUNT\", expected the one light mount")
    val where = "${mount.definingClass}->${mount.name}"
    val code = mount.implementation!!.instructions.toList()
    val start = traces(mount).singleOrNull() ?: refuse("$where loads \"$SCRUBBER_LIGHT_MOUNT\" more than once")
    val flow = ControlFlow.of(mount)
    // The if-nez testing the compare's answer, past only code that runs straight on, gotos included, with
    // no other way in, and leaves the answer alone.
    fun branchOf(compare: Int): Int? {
        if (code.getOrNull(compare + 1)?.opcode != Opcode.MOVE_RESULT) return null
        val result = (code[compare + 1] as OneRegisterInstruction).registerA
        var from = compare + 1
        var index = flow.normal[from].singleOrNull() ?: return null
        val seen = mutableSetOf<Int>()
        while (seen.add(index)) {
            if (code.indices.any { it != from && index in flow.normal[it] }) return null
            val instruction = code[index]
            if (instruction.opcode == Opcode.IF_NEZ && (instruction as OneRegisterInstruction).registerA == result) return index
            if (writes(instruction, result)) return null
            from = index
            index = flow.normal[index].singleOrNull() ?: return null
        }
        return null
    }
    val compares = (start until code.size).mapNotNull { index ->
        val call = (code[index] as? ReferenceInstruction)?.reference as? MethodReference
        val compares = code[index].opcode == Opcode.INVOKE_STATIC && call?.name == "areEqual" && call.returnType == "Z" &&
            call.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;", "Ljava/lang/Object;")
        if (compares) branchOf(index)?.let { index to it } else null
    }
    val (compare, branch) = compares.singleOrNull()
        ?: refuse("$where compares ${compares.size} pairs with areEqual and skips on a match, expected the video's id")
    fun read(index: Int) = code[index].takeIf { it.opcode == Opcode.IGET_OBJECT }
        ?.let { (it as ReferenceInstruction).reference as FieldReference }
    val ids = (start until compare).mapNotNull(::read).filter { it.definingClass == barInfo && it.type == "Ljava/lang/String;" }
    val id = ids.distinct().singleOrNull()
        ?: refuse("$where no longer reads the video id off its bar info $barInfo before comparing")
    val infoReads = (start until compare).filter { index ->
        read(index)?.let { it.definingClass == base.type && it.type == barInfo } == true
    }
    val infos = infoReads.map { read(it)!! }.distinct()
    val info = infos.singleOrNull()
        ?: refuse("$where reads ${infos.size} bar info field(s) of ${base.type} before comparing, expected one")
    val scrubber = infoReads.map { (code[it] as TwoRegisterInstruction).registerB }.distinct().singleOrNull()
        ?: refuse("$where reads its bar info off more than one register")
    val at = branch + 1
    if (at >= code.size || code.indices.any { it != at - 1 && at in flow.normal[it] }) {
        refuse("$where has a jump onto its branch for another video")
    }
    if (code.indices.any { it != start - 1 && start in flow.normal[it] }) refuse("$where has a jump onto its light mount's trace")
    if ((start + 1..at).any { index -> code.indices.any { index in flow.normal[it] && it !in start until at } }) {
        refuse("$where can reach its branch for another video without its light mount's trace")
    }
    if ((start until at).any { writes(code[it], scrubber) }) refuse("$where writes v$scrubber, the scrubber, before its branch for another video")
    if (own.isEmpty() && (start <= handOver.at || at >= handOver.end)) {
        refuse("$where runs its light mount outside the stretch from its test of the reel's id to its return")
    }
    return AnotherVideo(mount, start, at, scrubber, info.toString(), id.toString())
}

/**
 * The Reels scrubber registry's hand-over as a new reel shows ([method], 583 `LX/8fL;->A00`), where
 * the hand-over hook goes ([at], right after the reel's id is read, before Facebook checks it), the
 * register holding the reel's id ([shown]), the register holding the picked scrubber's holder
 * ([holder]) and the holder's field with the scrubber ([scrubber]), and the one `return-void` every way
 * on from [at] ends at ([end]).
 */
internal class ReelHandOver(
    val method: Method,
    val at: Int,
    val shown: Int,
    val holder: Int,
    val scrubber: String,
    val end: Int,
)

/**
 * The Reels scrubber registry's hand-over (583 `LX/8fL;->A00`): the one instance `V` method of
 * [holders] tracing [NEW_REELS_UNIT_SHOWN]. Facebook runs it for each reel that shows, swiped to or
 * played next by itself. It picks the scrubber for the reel, reads the reel's video id with a static
 * one-argument call, skips the rest for no id or for the reel the scrubber's bar info already holds,
 * and otherwise hands the scrubber the reel's player, which runs the scrubber's light mount (582
 * `LX/8ZR;->A00` calls the mount, 583 has it inline, see [anotherVideo]). Before
 * that it returns when the reel's player has no parameters yet. Every way on ends at one
 * `return-void` right after the trace's closing call. Refuses unless all that holds: the id call
 * right after the trace with its `move-result-object` and a test of the id, nothing but the
 * instruction before jumping onto that test, the first read of a [base] field afterwards taken off
 * a holder register written before the test and not in between, both registers and the id's at v15
 * or below, no other return reachable from the test, and nothing reached from the test jumping onto
 * the return (a jump from before the trace, as on 589, never hands over).
 */
internal fun reelHandOver(holders: List<ClassDef>, base: String): ReelHandOver {
    val methods = holders.distinctBy { it.type }.flatMap { holder ->
        methodsHolding(holder, NEW_REELS_UNIT_SHOWN).filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" }
    }
    val method = methods.singleOrNull()
        ?: refuse("expected one instance method tracing \"$NEW_REELS_UNIT_SHOWN\", found ${methods.size}")
    val where = "${method.definingClass}->${method.name}"
    val code = method.implementation!!.instructions.toList()
    val trace = code.indices.singleOrNull {
        code[it].opcode.let { op -> op == Opcode.CONST_STRING || op == Opcode.CONST_STRING_JUMBO } &&
            ((code[it] as ReferenceInstruction).reference as StringReference).string == NEW_REELS_UNIT_SHOWN
    } ?: refuse("$where loads \"$NEW_REELS_UNIT_SHOWN\" more than once")
    val idCall = (trace + 1 until code.size).firstOrNull { index ->
        val call = (code[index] as? ReferenceInstruction)?.reference as? MethodReference
        code[index].opcode == Opcode.INVOKE_STATIC && call != null && call.returnType == "Ljava/lang/String;" &&
            call.parameterTypes.size == 1 && (code[index] as FiveRegisterInstruction).registerCount == 1
    } ?: refuse("$where no longer reads the reel's id with a static call after its trace")
    val result = code.getOrNull(idCall + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction
        ?: refuse("$where no longer keeps the reel's id")
    val shown = result.registerA
    // 589 takes the scrubber off its holder between the id and its test (`LX/09YJ;->A03` 18).
    fun takesBase(instruction: Instruction?) = instruction?.opcode == Opcode.IGET_OBJECT &&
        ((instruction as ReferenceInstruction).reference as FieldReference).type == base &&
        (instruction as TwoRegisterInstruction).registerA != shown
    val at = if (takesBase(code.getOrNull(idCall + 2))) idCall + 3 else idCall + 2
    val test = code.getOrNull(at)
    if (test == null || (test.opcode != Opcode.IF_NEZ && test.opcode != Opcode.IF_EQZ) || (test as OneRegisterInstruction).registerA != shown) {
        refuse("$where no longer tests the reel's id right after reading it")
    }
    val flow = ControlFlow.of(method)
    if (code.indices.any { it != at - 1 && at in flow.normal[it] }) refuse("$where has a jump onto its test of the reel's id")
    val take = (idCall + 2 until code.size).firstOrNull { index ->
        code[index].opcode == Opcode.IGET_OBJECT && ((code[index] as ReferenceInstruction).reference as FieldReference).type == base
    } ?: refuse("$where no longer takes a $base off the scrubber it picked")
    val holder = (code[take] as TwoRegisterInstruction).registerB
    val scrubber = (code[take] as ReferenceInstruction).reference.toString()
    if ((at until take).any { writes(code[it], holder) }) refuse("$where writes v$holder between the id's test and its read of the scrubber")
    if ((at + 1..take).any { index -> code.indices.any { index in flow.normal[it] && it !in at until index } }) {
        refuse("$where can reach its read of the scrubber without its test of the reel's id")
    }
    if (holder > 15 || shown > 15) refuse("$where keeps the scrubber's holder or the reel's id past v15")
    val reached = mutableSetOf(at)
    val queue = ArrayDeque(listOf(at))
    while (queue.isNotEmpty()) {
        val next = queue.removeFirst()
        flow.normal[next].forEach { if (reached.add(it)) queue += it }
    }
    val returns = reached.filter { code[it].opcode == Opcode.RETURN_VOID }
    val end = returns.singleOrNull()
        ?: refuse("$where can end at ${returns.size} return-void instructions past its test of the reel's id, expected one")
    val closing = code.getOrNull(end - 1)
    val closes = (closing as? ReferenceInstruction)?.reference as? MethodReference
    if (closing?.opcode != Opcode.INVOKE_STATIC || closes == null || closes.returnType != "V" ||
        closes.parameterTypes.map(CharSequence::toString) != listOf("I")
    ) {
        refuse("$where no longer closes its trace right before it returns")
    }
    // 589 jumps onto the return from before the trace when there's no scrubber (`LX/09YJ;->A03` 9),
    // a way that never reaches the test, so only a jump from past the test is refused.
    if (reached.any { it != end - 1 && end in flow.normal[it] }) refuse("$where has a jump onto its return")
    return ReelHandOver(method, at, shown, holder, scrubber, end)
}

/**
 * Where the registry's hand-over gives up on a reel without a word (#505), each the index right after
 * a test whose other side goes on: [noId] after its test of the reel's id, and [noPlayer] after its
 * test of the reel's player, the field it reads off what the player lookup for the reel's
 * `PlayerOrigin` made. Both run straight on to the trace's close and the hand-over's return.
 */
internal class ShortStops(val noId: Int, val noPlayer: Int)

/**
 * Finds [ShortStops] in [handOver]'s method (588 `LX/09fN;->A00`). The id's test is [ReelHandOver.at],
 * the player's the one `if-eqz` or `if-nez` between it and the return testing an `iget-object` it
 * follows, read off a register a call with a [PLAYER_ORIGIN] parameter wrote last. Refuses unless
 * each test goes on through its branch and falls through to nothing but gotos and constants up to the
 * trace's close, with no other jump onto the fall-through.
 */
internal fun shortStops(handOver: ReelHandOver): ShortStops {
    val method = handOver.method
    val where = "${method.definingClass}->${method.name}"
    val code = method.implementation!!.instructions.toList()
    val flow = ControlFlow.of(method)
    val close = handOver.end - 1
    // 589 clears a flag of the scrubber on its way out for a reel with no id (`LX/09YJ;->A03` 20).
    val straight = setOf(
        Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32, Opcode.CONST, Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST_HIGH16,
        Opcode.IPUT_BOOLEAN,
    )
    fun straightToClose(from: Int): Boolean {
        var index = from
        val seen = mutableSetOf<Int>()
        while (index != close) {
            if (!seen.add(index) || code[index].opcode !in straight) return false
            index = flow.normal[index].singleOrNull() ?: return false
        }
        return true
    }
    fun shortSide(test: Int): Int? {
        val side = test + 1
        val branch = flow.normal[test].singleOrNull { it != side } ?: return null
        if (!straightToClose(side) || straightToClose(branch)) return null
        return side.takeIf { code.indices.none { it != test && side in flow.normal[it] } }
    }
    val noId = shortSide(handOver.at) ?: refuse("$where no longer gives up on a reel with no id straight at its return")
    fun lastWrite(register: Int, before: Int) = (before - 1 downTo handOver.at).firstOrNull { writes(code[it], register) }
    val players = (handOver.at + 1 until close).filter { test ->
        val tested = code[test].takeIf { it.opcode == Opcode.IF_EQZ || it.opcode == Opcode.IF_NEZ } as? OneRegisterInstruction
        val read = code[test - 1].takeIf { it.opcode == Opcode.IGET_OBJECT } as? TwoRegisterInstruction
        if (tested == null || read == null || read.registerA != tested.registerA) return@filter false
        val made = lastWrite(read.registerB, test - 1) ?: return@filter false
        val call = (code.getOrNull(made - 1) as? ReferenceInstruction)?.reference as? MethodReference
        code[made].opcode == Opcode.MOVE_RESULT_OBJECT && call != null &&
            call.parameterTypes.any { it.toString() == PLAYER_ORIGIN } && shortSide(test) != null
    }
    val player = players.singleOrNull()
        ?: refuse("$where gives up on ${players.size} reel(s) whose player its lookup didn't make, expected one")
    return ShortStops(noId, player + 1)
}

/**
 * The two ways the Reels scrubber registry returns ahead of its hand-over, in the registry's method
 * ([method], 583 `LX/8fL;->A00`, indices 2 to 5 and 13): the test of its hide flag ([test]), a boolean
 * field of the registry read into [flag] right before, which when set has the registry's own
 * one-`Integer` method hide every scrubber's bar for the reel's key ([key]) and returns; and its test
 * for a scrubber holder ([noHolder], of [holder]), the reel's own or its default one, which returns at
 * that same `return-void` when there's neither. 589's registry (`LX/09YJ;->A03`) has no hide flag
 * ([hasFlag] false): [test] is then its test of the reel's key, the first thing it does, and [flag]
 * a free local the hook sets to no. When that key sits past v15 (589's Android 9 build, `LX/09aJ;->A03`
 * keeps it in v23), [keyCopy] is a second free local the hook copies it into for the ask.
 */
internal class RegistryReturns(
    val method: Method,
    val test: Int,
    val flag: Int,
    val key: Int,
    val noHolder: Int,
    val holder: Int,
    /** The registry's field with the default holder. */
    val defaultHolder: String,
    val hasFlag: Boolean = true,
    val keyCopy: Int? = null,
)

/** Whether [instruction] calls [method]. */
private fun callsMethod(instruction: Instruction, method: Method): Boolean {
    val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    return call.definingClass == method.definingClass && call.name == method.name && call.returnType == method.returnType &&
        call.parameterTypes.map(CharSequence::toString) == method.parameterTypes.map(CharSequence::toString)
}

/**
 * The index ahead of [before] in [code] where a boolean field is read and tested right after by an
 * `if-eqz`, then a void method of the field's class hides every bar for the key it's given, and a
 * `return-void` follows: the registry's hide flag.
 */
private fun hideFlagRead(code: List<Instruction>, before: Int): Int? = (0 until minOf(before, code.size - 3)).firstOrNull { index ->
    val field = (code[index] as? ReferenceInstruction)?.reference as? FieldReference
    val hides = (code[index + 2] as? ReferenceInstruction)?.reference as? MethodReference
    code[index].opcode == Opcode.IGET_BOOLEAN && field != null &&
        code[index + 1].opcode == Opcode.IF_EQZ &&
        (code[index + 1] as OneRegisterInstruction).registerA == (code[index] as TwoRegisterInstruction).registerA &&
        code[index + 2].opcode == Opcode.INVOKE_VIRTUAL && hides != null && hides.definingClass == field.definingClass &&
        hides.returnType == "V" && hides.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Integer;") &&
        code[index + 3].opcode == Opcode.RETURN_VOID
}

/**
 * Finds [RegistryReturns]. Up to 585 the registry's logic sits in [handOver]'s own method, ahead of its
 * hook. 585's Android 9 build left the hand-over a method of the holder (`LX/09Rr;->A00`) and inlined
 * the registry into its callers, and of those only `LX/0BDl;->A00` returns at the hide the way the
 * registry does, so the registry's method is then the one of the methods [callers] declare that calls
 * the hand-over with that hide ahead of the call. The other two copies (`LX/08a0;->A0D`,
 * `LX/09xw;->A08`) go on past the hide or test the flag the other way round, and stay as they are.
 * Refuses unless there's one such method, nothing but the read jumps onto the flag's test, and of the
 * instructions jumping onto the hide's return, one is an `if-eqz` past the hide and ahead of the
 * hand-over that only the instruction before reaches, that instruction reading the default holder off
 * a field of the registry into the register tested; and the flag, key and holder sit at v15 or below.
 * The Android 9 build's registry returns there for a reel whose player has no parameters yet too, ahead
 * of the flag. 589 dropped the flag, and with no caller reading one either, [unflaggedRegistry] reads
 * the hand-over's own method from its test of the reel's key.
 */
internal fun registryReturns(handOver: ReelHandOver, callers: () -> List<ClassDef>): RegistryReturns {
    val own = handOver.method.implementation!!.instructions.toList()
    val (method, before) = if (hideFlagRead(own, handOver.at) != null) handOver.method to handOver.at else {
        val found = callers().distinctBy { it.type }.flatMap { caller ->
            caller.methods.mapNotNull { method ->
                val code = method.implementation?.instructions?.toList() ?: return@mapNotNull null
                val call = code.indices.firstOrNull { callsMethod(code[it], handOver.method) } ?: return@mapNotNull null
                (method to call).takeIf { hideFlagRead(code, call) != null }
            }
        }
        if (found.isEmpty()) unflaggedRegistry(handOver)?.let { return it }
        found.singleOrNull() ?: refuse(
            "${handOver.method.definingClass}->${handOver.method.name} no longer reads a hide flag ahead of its hand-over, " +
                "or opens with its test of the reel's key, and ${found.size} of its callers read the flag before calling it, expected one",
        )
    }
    val where = "${method.definingClass}->${method.name}"
    val code = method.implementation!!.instructions.toList()
    val read = hideFlagRead(code, before)!!
    val flag = (code[read] as TwoRegisterInstruction).registerA
    val registry = ((code[read] as ReferenceInstruction).reference as FieldReference).definingClass
    val test = read + 1
    val key = (code[test + 1] as FiveRegisterInstruction).registerD
    val back = test + 2
    val flow = ControlFlow.of(method)
    if (code.indices.any { it != read && test in flow.normal[it] }) refuse("$where has a jump onto its test of the flag")
    fun readsDefault(index: Int): Boolean {
        val fallback = code.getOrNull(index - 1) ?: return false
        return fallback.opcode == Opcode.IGET_OBJECT &&
            (fallback as TwoRegisterInstruction).registerA == (code[index] as OneRegisterInstruction).registerA &&
            ((fallback as ReferenceInstruction).reference as FieldReference).definingClass == registry
    }
    val tests = code.indices.filter { it > back && it < before && back in flow.normal[it] && code[it].opcode == Opcode.IF_EQZ && readsDefault(it) }
    val noHolder = tests.singleOrNull()
        ?: refuse("$where tests ${tests.size} default scrubber holder(s) of $registry ahead of its hand-over and returns where it hides every bar, expected one")
    if (code.indices.any { it != noHolder - 1 && noHolder in flow.normal[it] }) refuse("$where has a jump onto its test for a scrubber holder")
    val holder = (code[noHolder] as OneRegisterInstruction).registerA
    if (maxOf(flag, key, holder) > 15) refuse("$where keeps its flag, the reel's key or the holder past v15")
    return RegistryReturns(method, test, flag, key, noHolder, holder, (code[noHolder - 1] as ReferenceInstruction).reference.toString())
}

/**
 * The registry with no hide flag, in [handOver]'s own method (589 `LX/09YJ;->A03`, whose class holds
 * no boolean): ahead of the hand-over, an `if-eqz` of the reel's key, the method's one Integer
 * parameter, whose no side reads the default holder off a field of the method's class right before
 * the test for a holder, which goes to a `return-void` when there's none. The ask's hook goes in at
 * the key's test with a free local set to no for the flag, and a key past v15 gets a second free
 * local to be copied into. Null unless there's one such test, and nothing but the instruction before
 * jumps onto either test.
 */
private fun unflaggedRegistry(handOver: ReelHandOver): RegistryReturns? {
    val method = handOver.method
    val where = "${method.definingClass}->${method.name}"
    val code = method.implementation!!.instructions.toList()
    val parameters = method.parameterTypes.map(CharSequence::toString)
    if (parameters.any { it == "J" || it == "D" }) return null
    val keyParameter = parameters.indices.singleOrNull { parameters[it] == "Ljava/lang/Integer;" } ?: return null
    // Declared parameters fill the last registers, after this for an instance method.
    val key = method.implementation!!.registerCount - parameters.size + keyParameter
    val flow = ControlFlow.of(method)
    fun other(at: Int) = flow.normal[at].singleOrNull { it != at + 1 }
    fun readsDefault(at: Int): Boolean {
        val read = code.getOrNull(at - 1) ?: return false
        return read.opcode == Opcode.IGET_OBJECT && code[at].opcode == Opcode.IF_EQZ &&
            (read as TwoRegisterInstruction).registerA == (code[at] as OneRegisterInstruction).registerA &&
            ((read as ReferenceInstruction).reference as FieldReference).definingClass == method.definingClass &&
            other(at)?.let { code[it].opcode == Opcode.RETURN_VOID } == true
    }
    val tests = (0 until handOver.at).filter { at ->
        code[at].opcode == Opcode.IF_EQZ && (code[at] as OneRegisterInstruction).registerA == key &&
            other(at)?.let { readsDefault(it + 1) } == true
    }
    val test = tests.singleOrNull() ?: return null
    val noHolder = other(test)!! + 1
    if (code.indices.any { it != test - 1 && test in flow.normal[it] }) refuse("$where has a jump onto its test of the reel's key")
    if (code.indices.any { it != noHolder - 1 && noHolder in flow.normal[it] }) refuse("$where has a jump onto its test for a scrubber holder")
    val holder = (code[noHolder] as OneRegisterInstruction).registerA
    // The holder is only tested (if-nez takes v255); the key goes into the ask's invoke, which takes v15.
    if (holder > 255) refuse("$where keeps the holder past v255")
    val free = method.freeLocalsAt(PATCH, test, if (key > 15) 2 else 1)
    return RegistryReturns(
        method, test, free[0], key, noHolder, holder, (code[noHolder - 1] as ReferenceInstruction).reference.toString(), hasFlag = false,
        keyCopy = free.getOrNull(1),
    )
}

/**
 * The scrubber base's load ([method], 585 `LX/0AE0;->onLoad`), where the bar info of the reel it takes
 * has just been stored ([at], in the register [info]), and the base's field with the scrubber's own
 * holder ([ownHolder]), which the load stores as the registry's default.
 */
internal class ScrubberLoad(val method: Method, val at: Int, val info: Int, val ownHolder: String)

/**
 * Finds the [ScrubberLoad] in [base]. Refuses unless one method holds the load's trace, it stores the
 * bar info once with no jump onto the next instruction, and it stores the holder it just read off
 * the base as the registry's default once.
 */
internal fun scrubberLoad(base: ClassDef, another: AnotherVideo, returns: RegistryReturns): ScrubberLoad {
    val method = methodsHolding(base, SCRUBBER_LOAD).filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" }
        .singleOrNull() ?: refuse("${base.type} has no one method tracing \"$SCRUBBER_LOAD\"")
    val where = "${method.definingClass}->${method.name}"
    val code = method.implementation!!.instructions.toList()
    fun stored(index: Int) = code[index].takeIf { it.opcode == Opcode.IPUT_OBJECT }
        ?.let { ((it as ReferenceInstruction).reference as FieldReference).toString() }
    val store = code.indices.singleOrNull { stored(it) == another.info }
        ?: refuse("$where no longer stores its bar info ${another.info} once")
    val at = store + 1
    val flow = ControlFlow.of(method)
    if (code.indices.any { it != store && at in flow.normal[it] }) refuse("$where has a jump past its store of the bar info")
    val default = code.indices.singleOrNull { stored(it) == returns.defaultHolder }
        ?: refuse("$where no longer stores the registry's default holder ${returns.defaultHolder} once")
    val own = code.getOrNull(default - 1)
    val field = (own as? ReferenceInstruction)?.reference as? FieldReference
    if (own?.opcode != Opcode.IGET_OBJECT || field?.definingClass != base.type ||
        (own as TwoRegisterInstruction).registerA != (code[default] as TwoRegisterInstruction).registerA
    ) {
        refuse("$where no longer stores a holder of its own as the registry's default")
    }
    return ScrubberLoad(method, at, (code[store] as TwoRegisterInstruction).registerA, field.toString())
}

/**
 * Where the scrubber base's unload clears the registry's default holder ([method], 585
 * `LX/0AE0;->onUnload`): the store of null ([store]) and the register holding the registry
 * ([registry]). 588 loads that null well ahead of the store and shares it with an earlier clear
 * (arm64 `LX/0Cng;->onUnload`, `const/4 v3` at 18, the store at 54), so the store is the place to hook.
 */
internal class HolderClear(val method: Method, val store: Int, val registry: Int)

/**
 * Finds the [HolderClear] in [base]. Refuses unless exactly one store of the registry's default
 * holder stores a register only a null constant reaches, and nothing jumps onto the store.
 */
internal fun holderClear(base: ClassDef, returns: RegistryReturns): HolderClear {
    val clears = base.methods.flatMap { method ->
        val code = method.implementation?.instructions?.toList().orEmpty()
        code.indices.filter { index ->
            val store = code[index]
            store.opcode == Opcode.IPUT_OBJECT &&
                ((store as ReferenceInstruction).reference as FieldReference).toString() == returns.defaultHolder &&
                method.writersReaching(index, (store as TwoRegisterInstruction).registerA).singleOrNull()
                    ?.let { isNullConstant(code.getOrNull(it)) } == true
        }.map { method to it }
    }
    val (method, store) = clears.singleOrNull()
        ?: refuse("${base.type} clears the registry's default holder ${returns.defaultHolder} ${clears.size} time(s), expected once")
    val where = "${method.definingClass}->${method.name}"
    val flow = ControlFlow.of(method)
    val code = method.implementation!!.instructions.toList()
    if (code.indices.any { it != store - 1 && store in flow.normal[it] }) refuse("$where has a jump onto its clear of the default holder")
    if (store + 1 >= code.size) refuse("$where ends at its clear of the default holder")
    return HolderClear(method, store, (code[store] as TwoRegisterInstruction).registerB)
}

/**
 * The classes extending the scrubber [base] that override its light [mount] without an
 * `invoke-super` of it. Facebook runs the mount virtually, so the reset hooked into the base's
 * mount would be skipped for any of them. 582 has none, as no class reaching `LX/9c4;` declares
 * `A0m`, and 583 runs the mount inline in the hand-over, where nothing can override it. Uses
 * [lengthCheckOverrides] to find the overrides among [candidates].
 */
internal fun mountOverridesSkippingBase(
    candidates: List<ClassDef>,
    base: String,
    mount: Method,
    superclassOf: (String) -> String?,
): List<String> = lengthCheckOverrides(candidates, base, listOf(mount), superclassOf).filterNot { (_, override) ->
    override.implementation!!.instructions.any {
        val call = (it as? ReferenceInstruction)?.reference as? MethodReference
        (it.opcode == Opcode.INVOKE_SUPER || it.opcode == Opcode.INVOKE_SUPER_RANGE) && call?.name == mount.name &&
            call.returnType == mount.returnType &&
            call.parameterTypes.map(CharSequence::toString) == mount.parameterTypes.map(CharSequence::toString)
    }
}.map { it.first }

/**
 * Whether [parameters] are a length check's: the reel's length and a boolean, in either order. 582
 * takes `(IZ)Z`, 583 `(ZI)Z`.
 */
private fun isLengthCheckShape(parameters: List<String>) = parameters.sorted() == listOf("I", "Z")

// 585 flips the minimum check's compare (arm64 `LX/0AE0;->A1O` jumps to its yes on `if-ge`, where 583 jumped to its no
// on `if-lt`); the short-reel check keeps its `if-gt` (`A1N`). Which side jumps is Redex's pick, so both are accepted.
private val MINIMUM_COMPARES = arrayOf(Opcode.IF_LT, Opcode.IF_GE)
private val SHORT_COMPARES = arrayOf(Opcode.IF_GT, Opcode.IF_LE)

/**
 * The scrubber's instance length checks naming [LENGTH_CHECK_SURFACE] that compare the reel's
 * length, their int parameter, first in an [opcode] against Facebook's minimum. 588 asks a string
 * table for the name (arm64 `LX/04eH;->A00`), which [tables] resolves.
 */
private fun lengthChecks(scrubber: ClassDef, tables: (MethodReference) -> Method?, vararg opcodes: Opcode): List<Method> =
    scrubber.methods.filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Z" && it.implementation != null &&
            isLengthCheckShape(it.parameterTypes.map(CharSequence::toString)) && namesString(it, LENGTH_CHECK_SURFACE, tables)
    }.filter { check ->
        val implementation = check.implementation!!
        // The parameters take the last three registers: this, then the length and the boolean in their order.
        val parameters = check.parameterTypes.map(CharSequence::toString)
        val length = implementation.registerCount - parameters.size + parameters.indexOf("I")
        val holding = lengthRegisters(implementation.instructions.toList(), length)
        implementation.instructions.any { it.opcode in opcodes && (it as TwoRegisterInstruction).registerA in holding }
    }

private val MOVES = setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16)

/**
 * The [length] parameter's register and every register a plain `move` copies it into. 585's Android 9
 * build copies the length before its short-reel compare (`LX/0AEa;->A1M`: `move/from16 v1, v17`, then
 * `if-gt v1, v0`), where the other builds compare the parameter itself.
 */
private fun lengthRegisters(code: List<Instruction>, length: Int): Set<Int> {
    val holding = mutableSetOf(length)
    do {
        val before = holding.size
        for (instruction in code) {
            if (instruction.opcode in MOVES && (instruction as TwoRegisterInstruction).registerB in holding) holding += instruction.registerA
        }
    } while (holding.size != before)
    return holding
}

/** The scrubber's two length checks, [minimumLengthCheck] and [shortReelCheck]. */
internal class LengthChecks(val minimum: Method, val short: Method)

/**
 * The scrubber's two length checks, or null on a build whose scrubber has neither: 584 inlined both
 * into the bar info builder, the Reels tab scrubber's own minimum with them (an `instance-of
 * LX/7lL;` branch there), and [barInfo] finds their answers in it instead.
 */
internal fun scrubberLengthChecks(scrubber: ClassDef, tables: (MethodReference) -> Method?): LengthChecks? {
    if (lengthChecks(scrubber, tables, *MINIMUM_COMPARES).isEmpty() && lengthChecks(scrubber, tables, *SHORT_COMPARES).isEmpty()) return null
    return LengthChecks(minimumLengthCheck(scrubber, tables), shortReelCheck(scrubber, tables))
}

/**
 * The class declaring the scrubber's length checks: the scrubber itself, or its [base] when the
 * scrubber extends it and only the base has them. 585's Android 9 build moved the looks into a class
 * extending the base (`LX/0AFM;` below `LX/0AEa;`) and left the checks on the base (`A1M`, `A1N`).
 */
internal fun lengthCheckOwner(scrubber: ClassDef, base: ClassDef, tables: (MethodReference) -> Method?): ClassDef =
    if (base.type == scrubber.superclass && scrubberLengthChecks(scrubber, tables) == null && scrubberLengthChecks(base, tables) != null) base else scrubber

/**
 * The scrubber's check that a reel is long enough for a bar (583 `LX/9h9;->A1U`). The scrubber has
 * two instance length checks, each naming [LENGTH_CHECK_SURFACE] first. This one answers no
 * through an `if-lt` of the reel's length against Facebook's minimum, and its answer decides between
 * the passive look and no bar at all. Refuses unless there's exactly one such check.
 */
internal fun minimumLengthCheck(scrubber: ClassDef, tables: (MethodReference) -> Method?): Method {
    val minimum = lengthChecks(scrubber, tables, *MINIMUM_COMPARES)
    return minimum.singleOrNull()
        ?: refuse("${scrubber.type} has ${minimum.size} length check(s) failing a reel shorter than a minimum, expected one")
}

/**
 * The scrubber's other length check (583 `LX/9h9;->A1T`), which answers no through an `if-gt` of
 * the reel's length against the same minimum, so yes for a short reel, when a server flag is on.
 * The scrubber asks it first, and its yes gives the reel the look that sets the bar's alpha to 0,
 * so a short reel's bar showed for a moment and went. Refuses unless there's exactly one.
 */
internal fun shortReelCheck(scrubber: ClassDef, tables: (MethodReference) -> Method?): Method {
    val short = lengthChecks(scrubber, tables, *SHORT_COMPARES)
    return short.singleOrNull()
        ?: refuse("${scrubber.type} has ${short.size} length check(s) passing only a reel at most a minimum long, expected one")
}

/**
 * The overrides of the scrubber's length [checks] in classes extending it: each instance method of
 * [candidates] with a check's name and signature, on a class whose superclasses, looked up through
 * [superclassOf], reach [scrubber]. 582's Reels tab scrubber (`LX/9D6;`) extends `LX/9d9;` and
 * overrides both checks with its own minimum of about a minute, and the bar info builder asks the
 * checks virtually, so hooks on the scrubber's own checks never ran there. A reel under a minute
 * then had no passive look, and as the look selector skips a look equal to the current one, the
 * bar showed on every other such reel only (#73). Returns each override's class and method.
 * [mountOverridesSkippingBase] finds the light mount's overrides with it too.
 */
internal fun lengthCheckOverrides(
    candidates: List<ClassDef>,
    scrubber: String,
    checks: List<Method>,
    superclassOf: (String) -> String?,
): List<Pair<String, Method>> {
    fun extendsScrubber(type: String): Boolean {
        var current = superclassOf(type)
        var depth = 0
        while (current != null && depth++ < 64) {
            if (current == scrubber) return true
            current = superclassOf(current)
        }
        return false
    }
    return candidates.filter { it.type != scrubber && extendsScrubber(it.type) }.flatMap { holder ->
        holder.methods.filter { method ->
            !AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null &&
                checks.any { method.sameAs(it) }
        }.map { holder.type to it }
    }
}

/**
 * The scrubber base's look selector (582 `LX/9c4;->A1F`): the one instance `(Integer)V` method of
 * [base] calling both of [looks]' looks. Its Integer is the look, 0 passive, 1 or 3 active, 2 faded
 * out and 4 invisible. Refuses unless there's exactly one.
 */
internal fun lookSelector(base: ClassDef, looks: ScrubberLooks): Method {
    val selectors = base.methods.filter { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
            method.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Integer;") &&
            listOf(looks.active, looks.passive).all { look ->
                method.implementation?.instructions?.any {
                    val call = (it as? ReferenceInstruction)?.reference as? MethodReference
                    it.opcode.name.startsWith("invoke") && call?.name == look.name && call.returnType == "V" &&
                        call.parameterTypes.isEmpty()
                } == true
            }
    }
    return selectors.singleOrNull()
        ?: refuse("${base.type} has ${selectors.size} (Integer)V method(s) calling both scrubber looks, expected one")
}

/**
 * The look selector's skip of a look the bar already has: the `if-eq` at [branch], the register
 * [flow] holding the selector's state flow there and its [read] of the state, the state class
 * [state] and its field [parked] holding the look Facebook parks while a reel's player changes
 * (582 `LX/9DA;->A02`).
 */
internal class SameLookSkip(val branch: Int, val flow: Int, val read: String, val state: String, val current: String, val parked: String)

/**
 * The look selector's skip of a look the bar already has (582 `LX/9c4;->A1F`, its second branch):
 * the first `if-eq` of the look it's asked for, its parameter, and the look read straight off the
 * selector's state, which Facebook takes from a flow (an `invoke-interface` of a `()Object` method,
 * `move-result-object`, `check-cast` to the state class, `iget-object` of an Integer field). The
 * state class has two instance Integer fields, the look the bar has and the one parked to apply once
 * a reel's player change ends, which is the one the skip doesn't read. 586's Android 9 build reads
 * the look through a static helper taking the flow (`LX/09je;->A01`) that does those four steps.
 * [stateClass] looks the state class up, and the helper's. Refuses unless all that holds, the skip
 * jumps to a `return-void`, only the instruction before it leads onto it and the flow's register
 * still holds the flow there.
 */
internal fun sameLookSkip(selector: Method, stateClass: (String) -> ClassDef?): SameLookSkip {
    val where = "${selector.definingClass}->${selector.name}"
    val code = selector.implementation!!.instructions.toList()
    val look = selector.implementation!!.registerCount - 1
    val branch = code.indices.firstOrNull { index ->
        code[index].opcode == Opcode.IF_EQ && (code[index] as TwoRegisterInstruction).let { it.registerA == look || it.registerB == look }
    } ?: refuse("$where has no if-eq of the look it's asked for")
    val compared = (code[branch] as TwoRegisterInstruction).let { if (it.registerA == look) it.registerB else it.registerA }
    val notRead = "$where no longer reads the bar's look off its state right before comparing it with the one asked for"
    val helper = (code.getOrNull(branch - 2) as? ReferenceInstruction)?.reference as? MethodReference
    val read = if (helper != null && code[branch - 2].opcode == Opcode.INVOKE_STATIC && helper.returnType == "Ljava/lang/Integer;") {
        val call = code[branch - 2] as FiveRegisterInstruction
        val result = code[branch - 1]
        if (call.registerCount != 1 || helper.parameterTypes.size != 1 || result.opcode != Opcode.MOVE_RESULT_OBJECT ||
            (result as OneRegisterInstruction).registerA != compared || call.registerC == compared
        ) {
            refuse(notRead)
        }
        val body = stateClass(helper.definingClass)?.methods?.singleOrNull {
            it.name == helper.name && AccessFlags.STATIC.isSet(it.accessFlags) &&
                it.parameterTypes.map(CharSequence::toString) == helper.parameterTypes.map(CharSequence::toString)
        }?.implementation ?: refuse("$where reads its look through $helper, which isn't in this APK")
        val steps = body.instructions.toList()
        val inner = stateRead(steps, 0) ?: refuse(notRead)
        val back = steps.getOrNull(4)
        if (steps.size != 5 || inner.flow != body.registerCount - 1 || back?.opcode != Opcode.RETURN_OBJECT ||
            (back as OneRegisterInstruction).registerA != inner.held
        ) {
            refuse(notRead)
        }
        StateRead(call.registerC, inner.call, inner.state, inner.field, compared)
    } else {
        stateRead(code, branch - 4)?.takeIf { it.held == compared && it.flow != it.result && it.flow != it.held } ?: refuse(notRead)
    }
    val flow = ControlFlow.of(selector)
    val target = flow.normal[branch].firstOrNull { it != branch + 1 }
    // 589 inlines the subclass's own tail after the base's part (`LX/0A4V;->A1U` 93): the skip goes
    // there, where the selector goes for no look at all, rather than to a return.
    val noLook = code.indices.filter { code[it].opcode == Opcode.IF_EQZ && (code[it] as OneRegisterInstruction).registerA == look }
        .mapNotNull { test -> flow.normal[test].firstOrNull { it != test + 1 } }
    if (target == null || (code[target].opcode != Opcode.RETURN_VOID && target !in noLook)) {
        refuse("$where no longer returns on a look the bar has")
    }
    if (code.indices.any { it != branch - 1 && branch in flow.normal[it] }) refuse("$where has a jump onto its skip of a look the bar has")
    val state = read.state
    val integers = stateClass(state)?.fields
        ?.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == "Ljava/lang/Integer;" }
        ?: refuse("$where reads its look off $state, which isn't in this APK")
    val parked = integers.filter { it.name != read.field.name }
    if (integers.size != 2 || parked.size != 1) refuse("$state has ${integers.size} Integer fields, expected the look and the parked one")
    return SameLookSkip(branch, read.flow, read.call.toString(), state, read.field.toString(), "$state->${parked.single().name}:Ljava/lang/Integer;")
}

/**
 * A read of the selector's state off its [flow] register: the flow's `()Object` [call], its result
 * in [result], cast to [state], and the Integer [field] of the state read into [held].
 */
private class StateRead(val flow: Int, val call: MethodReference, val state: String, val field: FieldReference, val held: Int, val result: Int = -1)

/** The state read whose `invoke-interface` is at [at] in [code], or null where those four steps aren't there. */
private fun stateRead(code: List<Instruction>, at: Int): StateRead? {
    if (at < 0 || at + 3 >= code.size) return null
    val read = code[at] as? FiveRegisterInstruction ?: return null
    val call = (read as? ReferenceInstruction)?.reference as? MethodReference ?: return null
    val result = code[at + 1]
    val cast = code[at + 2]
    val current = code[at + 3]
    val field = (current as? ReferenceInstruction)?.reference as? FieldReference ?: return null
    val state = cast.reference() ?: return null
    if (read.opcode != Opcode.INVOKE_INTERFACE || read.registerCount != 1 || call.parameterTypes.isNotEmpty() ||
        call.returnType != "Ljava/lang/Object;" || result.opcode != Opcode.MOVE_RESULT_OBJECT ||
        cast.opcode != Opcode.CHECK_CAST || (cast as OneRegisterInstruction).registerA != (result as OneRegisterInstruction).registerA ||
        current.opcode != Opcode.IGET_OBJECT || (current as TwoRegisterInstruction).registerB != result.registerA ||
        field.definingClass != state || field.type != "Ljava/lang/Integer;"
    ) {
        return null
    }
    return StateRead(read.registerC, call, state, field, current.registerA, result.registerA)
}

/**
 * The scrubber base's builder of a reel's bar info, the index of the info's constructor call in it,
 * and the registers that call takes the has-a-bar [flag] and the reel's [length] in. Where the
 * builder works the length checks out itself (584), also the registers of their answers, the
 * [scrubbable] and [faded] flags.
 */
internal class BarInfo(
    val builder: Method,
    val call: Int,
    val flag: Int,
    val length: Int,
    val scrubbable: Int? = null,
    val faded: Int? = null,
)

/** Whether [instruction] calls a bar info constructor of [type], one taking [BAR_INFO_PARAMETERS]. */
private fun buildsBarInfo(instruction: Instruction, type: String): Boolean {
    val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    return instruction.opcode.name.startsWith("invoke") && call.definingClass == type && call.name == "<init>" &&
        call.parameterTypes.map(CharSequence::toString).sorted() == BAR_INFO_PARAMETERS
}

/**
 * The scrubber base's builder of a reel's bar info (583 `LX/9gJ;->A04`, building `LX/AOM;`): the one
 * method of [base] that asks [lengthCheck] and returns an object it makes with a bar info
 * constructor ([BAR_INFO_PARAMETERS]). Up to 589 it's static; 590 makes it an instance method of the
 * base taking the player's params (`LX/0A8Y;->A1N`, building `LX/09lQ;`), and the hook reads only
 * the registers the constructor is handed, so either kind takes it. That constructor's first boolean says whether the reel has a
 * bar at all (583 `LX/AOM;->A04`), and on no the scrubber picks the invisible look before anything
 * else. Facebook works it out from the reel, and an ad, the viewer's config and a few kinds of reel
 * it flags on its servers get none, so a kept bar was missing from some reels (#73). The builder
 * hands the same flag to both length checks, which the hooks already answer while kept, on the
 * scrubber and on any class overriding them ([lengthCheckOverrides]). With no [lengthCheck] (584,
 * [scrubberLengthChecks]) the builder is the one loading [LENGTH_CHECK_SURFACE] itself, and the
 * constructor's other two booleans are the checks' answers, which the hook then gives. Returns the
 * builder, its constructor call and the registers. Refuses unless there's one builder making one
 * such object, by the range form, right after its `new-instance` or the plain moves that fill the
 * constructor's registers past it (591 `LX/0D7w;->A1H`), with no jump or try block onto the
 * call, unless the flag it passes is the one the length check gets, and unless the flag and the
 * length are at most v15 and the answers at most v255, as the hook's operands need.
 */
internal fun barInfo(base: ClassDef, lengthCheck: Method?): BarInfo {
    val checkParameters = lengthCheck?.parameterTypes?.map(CharSequence::toString)
    fun Method.asksLengthCheck() = implementation?.instructions?.any {
        val call = (it as? ReferenceInstruction)?.reference as? MethodReference
        it.opcode.name.startsWith("invoke-virtual") && call != null && call.name == lengthCheck!!.name &&
            call.returnType == "Z" && call.parameterTypes.map(CharSequence::toString) == checkParameters
    } == true
    fun Method.checksLengthItself() = implementation?.instructions?.any { it.reference() == LENGTH_CHECK_SURFACE } == true
    val builders = base.methods.filter { method ->
        method.implementation != null && method.returnType.startsWith("L") &&
            (if (lengthCheck != null) method.asksLengthCheck() else method.checksLengthItself()) &&
            method.implementation!!.instructions.any { buildsBarInfo(it, method.returnType) }
    }
    val builder = builders.singleOrNull()
        ?: refuse(
            "${base.type} has ${builders.size} method(s) ${if (lengthCheck != null) "asking its length check" else "checking a reel's length"} " +
                "and building a bar info, expected one",
        )
    val where = "${base.type}->${builder.name}"
    val code = builder.implementation!!.instructions.toList()
    val calls = code.indices.filter { buildsBarInfo(code[it], builder.returnType) }
    val call = calls.singleOrNull() ?: refuse("$where builds its bar info ${calls.size} times, expected once")
    val range = code[call] as? RegisterRangeInstruction
        ?: refuse("$where no longer builds its bar info by the range form")
    // Up to 590 the new instance comes right before the constructor. 591 fills the constructor's registers in between.
    val filled = range.startRegister + 1 until range.startRegister + range.registerCount
    val makes = (call - 1 downTo 0).firstOrNull {
        code[it].opcode !in MOVES + OBJECT_MOVES || (code[it] as TwoRegisterInstruction).registerA !in filled
    }
    val made = makes?.let { code[it] }
    if (made == null || made.opcode != Opcode.NEW_INSTANCE || made.reference() != builder.returnType ||
        (made as OneRegisterInstruction).registerA != range.startRegister
    ) {
        refuse("$where no longer makes its bar info right before building it")
    }
    val flow = ControlFlow.of(builder)
    if ((makes + 1..call).any { at -> code.indices.any { it != at - 1 && at in flow.normal[it] } } || flow.exceptional[call].isNotEmpty()) {
        refuse("$where has a jump or a try block onto its bar info's constructor")
    }
    // Each parameter takes one register, after the new instance.
    val parameters = ((code[call] as ReferenceInstruction).reference as MethodReference).parameterTypes.map(CharSequence::toString)
    val (has, scrubbable, faded) = parameters.indices.filter { parameters[it] == "Z" }.map { range.startRegister + 1 + it }
    val length = range.startRegister + 1 + parameters.indexOf("I")
    if (has > 15 || length > 15) refuse("$where builds its bar info past v15")
    if (lengthCheck == null) {
        if (scrubbable > 255 || faded > 255) refuse("$where builds its bar info past v255")
        return BarInfo(builder, call, has, length, scrubbable, faded)
    }
    val asking = "->${lengthCheck.name}(${checkParameters!!.joinToString("")})Z"
    val asks = code.filter { it.opcode == Opcode.INVOKE_VIRTUAL && (it.reference()?.contains(asking) == true) }
    // The call names this first, then the length and the flag in the order the check takes them.
    fun flagOf(ask: FiveRegisterInstruction) =
        listOf(ask.registerD, ask.registerE)[checkParameters.indexOf("Z")]
    // The check may be handed the register the flag is moved from.
    val moved = code.subList(makes + 1, call).lastOrNull { (it as TwoRegisterInstruction).registerA == has } as? TwoRegisterInstruction
    if (asks.isEmpty() || asks.any { flagOf(it as FiveRegisterInstruction) !in setOf(has, moved?.registerB ?: has) }) {
        refuse("$where no longer hands its length check the bar info's first flag")
    }
    return BarInfo(builder, call, has, length)
}

private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference?.toString()

/**
 * The scrubber base's progress update, the method writing its time, and the update's [body], where
 * the update moves the bar and asks for a drag: the update itself, or the one method it hands that
 * work to ([updateBody]).
 */
internal class ProgressUpdate(val base: ClassDef, val update: Method, val writeTime: Method, val body: Method = update)

/**
 * Where [update] moves the bar: [update] itself when it calls [writer], or else the one private
 * instance `()V` method of [base] that calls [writer] and that [update] runs on the base it takes.
 * 585's Android 9 build keeps the update a trace around such a method (LX/0AEa;->A08 runs
 * LX/0AEa;->A06), and there `p0` is the same base the update takes, so every hook in the body reads
 * it the same way. [update] itself when there's no such method, which [dragCheck] then refuses.
 */
internal fun updateBody(base: ClassDef, update: Method, writer: Method): Method {
    val writerCall = "${base.type}->${writer.name}(${base.type})V"
    if (update.calls(writerCall)) return update
    val code = update.implementation?.instructions?.toList() ?: return update
    val baseRegister = update.implementation!!.registerCount - 1
    val bodies = code.mapNotNull { instruction ->
        if (instruction.opcode != Opcode.INVOKE_DIRECT || (instruction as FiveRegisterInstruction).registerCount != 1 ||
            instruction.registerC != baseRegister
        ) {
            return@mapNotNull null
        }
        val call = (instruction as ReferenceInstruction).reference as MethodReference
        if (call.definingClass != base.type || call.returnType != "V" || call.parameterTypes.isNotEmpty()) return@mapNotNull null
        base.methods.singleOrNull {
            it.name == call.name && it.returnType == "V" && it.parameterTypes.isEmpty() &&
                AccessFlags.PRIVATE.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags) && it.calls(writerCall)
        }
    }.distinctBy { it.name }
    return bodies.singleOrNull() ?: update
}

/**
 * The scrubber base's progress update (582 `LX/9c4;->A04`), the one static `(base)V` method of
 * [holders] tracing [SCRUBBER_UPDATE], and its time writer (`A06`), the one static `(base)V` method
 * of the same class that sets text. The writer puts the elapsed and total time into the time label
 * and moves the bar to where the reel is. Facebook's update only calls it while you drag. Refuses
 * unless there's exactly one of each.
 */
internal fun progressUpdate(holders: List<ClassDef>): ProgressUpdate {
    fun ClassDef.takesItself(method: Method) = AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
        method.parameterTypes.map(CharSequence::toString) == listOf(type)
    val updates = holders.distinctBy { it.type }.flatMap { holder ->
        methodsHolding(holder, SCRUBBER_UPDATE).filter { holder.takesItself(it) }.map { holder to it }
    }
    val (base, update) = updates.singleOrNull()
        ?: refuse("expected one static method tracing \"$SCRUBBER_UPDATE\" on the class it takes, found ${updates.size}")
    val writers = base.methods.filter { base.takesItself(it) && it.calls(TEXT_VIEW_SET_TEXT) }
    val writer = writers.singleOrNull()
        ?: refuse("${base.type} has ${writers.size} static methods setting text, expected one, its time writer")
    return ProgressUpdate(base, update, writer, updateBody(base, update, writer))
}

/**
 * Where [update], the scrubber base's progress update, asks whether you're dragging: the
 * `sget-object` of the drag state right before the `if-ne` that skips the update's one call to its
 * time writer (582 `LX/9c4;->A04`, `sget-object v0, LX/0UA;->A01`). The update gets there only after
 * reading the reel's position and length, finding a position other than -1 and a length above 0,
 * and moving the bar. Returns that instruction's index. Refuses unless the writer is called once,
 * right after such a check.
 *
 * 586 (`LX/0A4r;->A06`) jumps to the writer on a drag instead, from an `if-eq` right after the
 * `sget-object` of the drag state (`LX/00Tm;->A01`), and falls through to more checks that can also
 * end at the writer. The answer is that `sget-object`, the first thing after the state is read, with
 * the bar already moved. Refuses unless exactly one such jump goes to the writer.
 */
internal fun dragCheck(update: Method, progress: ProgressUpdate): Int {
    val base = progress.base.type
    val writer = "$base->${progress.writeTime.name}($base)V"
    val code = update.implementation!!.instructions.toList()
    val calls = code.indices.filter {
        code[it].opcode == Opcode.INVOKE_STATIC && (code[it] as ReferenceInstruction).reference.toString() == writer
    }
    val call = calls.singleOrNull()
        ?: refuse("$base->${update.name} calls its time writer ${calls.size} times, expected once, during a drag")
    if (stateCompared(code, call - 2, call - 1, Opcode.IF_NE)) return call - 2
    val jumps = code.indices.filter { stateCompared(code, it - 1, it, Opcode.IF_EQ) && branchTarget(code, it) == call }
    return jumps.singleOrNull()?.minus(1)
        ?: refuse("$base->${update.name} no longer checks for a drag right before calling its time writer")
}

/** Whether [code] reads a static object at [state] and compares it at [compare], an [opcode] branch. */
private fun stateCompared(code: List<Instruction>, state: Int, compare: Int, opcode: Opcode): Boolean {
    val branch = code.getOrNull(compare)?.takeIf { it.opcode == opcode } as? TwoRegisterInstruction ?: return false
    val read = code.getOrNull(state)?.takeIf { it.opcode == Opcode.SGET_OBJECT } as? OneRegisterInstruction ?: return false
    return read.registerA in setOf(branch.registerA, branch.registerB)
}

/**
 * The wait before the scrubber's next progress update (582 `LX/9c4;->A02`): the one static
 * `(base)J` method of the base that its update calls. The update hands that wait to a frame
 * callback that runs it again, and it's Facebook's `defaultFrameDelayMs` (100 ms on the S25), or
 * longer for a video over 30 seconds, so the bar moves in steps several times a second. Refuses
 * unless the update calls exactly one such method.
 */
internal fun frameDelay(progress: ProgressUpdate): Method {
    val base = progress.base
    val calls = progress.body.implementation!!.instructions.mapNotNull { instruction ->
        ((instruction as? ReferenceInstruction)?.takeIf { instruction.opcode == Opcode.INVOKE_STATIC }?.reference as? MethodReference)
            ?.takeIf {
                it.definingClass == base.type && it.returnType == "J" &&
                    it.parameterTypes.map(CharSequence::toString) == listOf(base.type)
            }
    }.distinctBy { it.toString() }
    val call = calls.singleOrNull()
        ?: refuse("${base.type}->${progress.body.name} asks ${calls.size} static methods for a wait, expected one")
    return base.methods.singleOrNull { it.name == call.name && it.returnType == "J" && it.parameterTypes.size == 1 }
        ?: refuse("$call, the wait before the next progress update, isn't declared on ${base.type}")
}

/**
 * Where the Reels scrubber's render reads the viewer's video data ([at], the `iget-object` it tests
 * before drawing, with [own], [registry] and [video] the registers holding there that read's result,
 * the player registry and the reel's video id), and what Facebook's own look through every player
 * reads, as smali text: the registry's [sessions] (`class->name()ImmutableSet`), a session key's
 * class and its video id field (`class->name:type`), and a session's class and its video data field.
 * When the registry's register holds something else by the read (590), [registryGetter] is the static
 * getter the render got the registry from (`class->name()type`) and [registry] a free local the hook
 * gets it again into.
 */
internal class ReelVideoRead(
    val method: Method,
    val at: Int,
    val own: Int,
    val registry: Int,
    val video: Int,
    val sessions: String,
    val registryType: String,
    val keyClass: String,
    val keyVideo: String,
    val sessionClass: String,
    val videoData: String,
    val dataType: String,
    val registryGetter: String? = null,
) {
    /** The descriptor of [reelVideoHelper] on the render's class. */
    val helper get() = "${method.definingClass}->$REEL_VIDEO_HELPER($dataType${registryType}Ljava/lang/String;)$dataType"
}

/**
 * The Reels scrubber's render (585 `LX/08NB;->render`, loading [SCRUBBER_RENDER]) and, in it, the
 * read of the viewer's video data it tests before drawing (585 index 171). Facebook's look through
 * every player, behind two server switches, starts at the method's one `()ImmutableSet` call (the
 * player registry's sessions, 125) and walks the entries: `getKey()`, cast to the key class, its
 * String video id compared with the reel's through `String.equals`, then `getValue()`, cast to the
 * session class, and its video data field read (146). The read taken is the first of that field
 * after the walk that an `if-nez` of its result tests, with the render's own fallback, an
 * `iget-object` of the same type into the same register, right after. Refuses unless there's exactly
 * one such method, nothing jumps between the read and its test, the registry and video id registers
 * hold there what the walk reads (the same writers reach both), and all three registers fit a plain
 * `invoke-static`. 590's render (arm64 `LX/06sD;->render`, read 2026-12-13) puts a number in the
 * registry's register right before the read; there the registry the walk read has to come from one
 * static getter ([staticRegistryGetter], 590 `LX/04ri;->A0Q`), and a local v15 or below that nothing
 * reads after the read takes it.
 */
internal fun reelVideoRead(holders: List<ClassDef>): ReelVideoRead {
    val found = holders.flatMap { methodsHolding(it, SCRUBBER_RENDER) }.mapNotNull { method ->
        val code = method.code()
        fun call(at: Int) = (code[at] as? ReferenceInstruction)?.reference as? MethodReference
        fun field(at: Int) = (code[at] as? ReferenceInstruction)?.reference as? FieldReference
        fun cast(at: Int) = ((code[at] as ReferenceInstruction).reference as TypeReference).type
        fun after(from: Int, test: (Int) -> Boolean) = (from + 1 until code.size).firstOrNull(test)
        fun calls(at: Int, owner: String, name: String) = call(at)?.let { it.definingClass == owner && it.name == name } == true
        val scan = code.indices.singleOrNull { at ->
            code[at].opcode == Opcode.INVOKE_VIRTUAL && call(at)?.let { it.parameterTypes.isEmpty() && it.returnType == IMMUTABLE_SET } == true
        } ?: return@mapNotNull null
        val getKey = after(scan) { calls(it, MAP_ENTRY, "getKey") } ?: return@mapNotNull null
        val keyCast = after(getKey) { code[it].opcode == Opcode.CHECK_CAST } ?: return@mapNotNull null
        val keyClass = cast(keyCast)
        val keyRead = after(keyCast) { at ->
            code[at].opcode == Opcode.IGET_OBJECT && field(at)?.let { it.definingClass == keyClass && it.type == "Ljava/lang/String;" } == true
        } ?: return@mapNotNull null
        val equals = after(keyRead) { calls(it, "Ljava/lang/String;", "equals") } ?: return@mapNotNull null
        val getValue = after(equals) { calls(it, MAP_ENTRY, "getValue") } ?: return@mapNotNull null
        val sessionCast = after(getValue) { code[it].opcode == Opcode.CHECK_CAST } ?: return@mapNotNull null
        val sessionClass = cast(sessionCast)
        val dataRead = after(sessionCast) { code[it].opcode == Opcode.IGET_OBJECT && field(it)?.definingClass == sessionClass }
            ?: return@mapNotNull null
        val data = field(dataRead)!!
        val videoData = "${data.definingClass}->${data.name}:${data.type}"
        val at = after(dataRead) { at ->
            val own = (code[at] as? TwoRegisterInstruction)?.registerA
            val fallback = code.getOrNull(at + 2)
            code[at].opcode == Opcode.IGET_OBJECT && field(at)?.let { "${it.definingClass}->${it.name}:${it.type}" } == videoData &&
                code.getOrNull(at + 1)?.opcode == Opcode.IF_NEZ && (code[at + 1] as OneRegisterInstruction).registerA == own &&
                fallback?.opcode == Opcode.IGET_OBJECT && field(at + 2)?.type == data.type && (fallback as TwoRegisterInstruction).registerA == own
        } ?: return@mapNotNull null
        val own = (code[at] as TwoRegisterInstruction).registerA
        var registry = (code[scan] as FiveRegisterInstruction).registerC
        val keyVideo = (code[keyRead] as TwoRegisterInstruction).registerA
        val compared = (code[equals] as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD) }
        val video = compared.singleOrNull { it != keyVideo }?.takeIf { keyVideo in compared } ?: return@mapNotNull null
        if (at + 1 in branchTargets(code) || listOf(own, video).any { it > 15 }) return@mapNotNull null
        if (method.writersReaching(at, video) != method.writersReaching(equals, video)) return@mapNotNull null
        val sessions = call(scan)!!
        var registryGetter: String? = null
        if (method.writersReaching(at, registry) != method.writersReaching(scan, registry)) {
            // 590 puts a number in the registry's register before the read: the hook gets the registry
            // again from the static getter the render got it from, into a local nothing reads after.
            registryGetter = staticRegistryGetter(code, method.writersReaching(scan, registry), sessions.definingClass)
                ?: return@mapNotNull null
            val live = method.liveAcrossInjection(at + 1)
            registry = (0 until minOf(method.localRegisterCount(), 16))
                .firstOrNull { it !in live && it != own && it != video } ?: return@mapNotNull null
        }
        if (registry > 15) return@mapNotNull null
        ReelVideoRead(
            method, at, own, registry, video,
            "${sessions.definingClass}->${sessions.name}()$IMMUTABLE_SET", sessions.definingClass,
            keyClass, (field(keyRead)!!).let { "${it.definingClass}->${it.name}:${it.type}" },
            sessionClass, videoData, data.type, registryGetter,
        )
    }
    return found.singleOrNull()
        ?: refuse("expected one scrubber render loading \"$SCRUBBER_RENDER\" that reads its video data after its look through every player, found ${found.size}")
}

/**
 * The static no-argument getter of [registryType] whose `move-result-object` is each of [writers]
 * (the writes of the registry's register that reach the render's look through every player), as
 * smali text, or null when any writer is something else or they name different getters.
 */
internal fun staticRegistryGetter(code: List<Instruction>, writers: List<Int>, registryType: String): String? {
    val getters = writers.map { writer ->
        if (writer < 1 || code[writer].opcode != Opcode.MOVE_RESULT_OBJECT || code[writer - 1].opcode != Opcode.INVOKE_STATIC) return null
        val getter = (code[writer - 1] as ReferenceInstruction).reference as MethodReference
        if (getter.parameterTypes.isNotEmpty() || getter.returnType != registryType) return null
        "${getter.definingClass}->${getter.name}()${getter.returnType}"
    }.distinct()
    return getters.singleOrNull()
}

/**
 * Where the scrubber's render returns the bar it made ([at], a `return-object` of [register]), the
 * bar's class, its one field of the render's video data type as `class->name:type`, and the
 * render's return type, Litho's component, which declares [SET_KEY].
 */
internal class ReelBarReturn(val at: Int, val register: Int, val barClass: String, val barData: String, val component: String) {
    /** The descriptor of [reelKeyHelper] on the render's class. */
    fun helper(read: ReelVideoRead) = "${read.method.definingClass}->$REEL_KEY_HELPER($barClass)V"
}

/**
 * The render's return of the bar it made (585 index 360, `return-object v19` of a
 * `new-instance LX/0Ayx;` built on the render's video data), the one `return-object` whose register
 * only a `new-instance` writes. 588 returns no bar through the same instruction, the register null
 * until the `new-instance` (arm64 `LX/09G8;->render`, `if-nez v0` at 338 jumps onto the return at 360),
 * so null constants are let through when the bar's constructor is the instruction right before the
 * return: only the built bar comes in from there, and [borrowsReelVideo]'s code in front of the return
 * is what the jump skips. Refuses unless there's exactly one, it comes after the read, the bar's class
 * has exactly one instance field of the video data's type, and the render's return type declares
 * Litho's `setKey`.
 */
internal fun reelBarReturn(read: ReelVideoRead, classDef: (String) -> ClassDef?): ReelBarReturn {
    val method = read.method
    val code = method.code()
    val component = method.returnType
    if (classDef(component)?.methods?.any { "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == SET_KEY } != true) {
        refuse("$component, the scrubber render's return type, doesn't declare $SET_KEY")
    }
    val found = code.indices.mapNotNull { at ->
        if (code[at].opcode != Opcode.RETURN_OBJECT) return@mapNotNull null
        val register = (code[at] as OneRegisterInstruction).registerA
        val writers = method.writersReaching(at, register)
        val made = writers.singleOrNull { code.getOrNull(it)?.opcode == Opcode.NEW_INSTANCE } ?: return@mapNotNull null
        val barClass = ((code[made] as ReferenceInstruction).reference as TypeReference).type
        if (writers.size > 1) {
            if (!writers.all { it == made || isNullConstant(code.getOrNull(it)) }) return@mapNotNull null
            val built = ((code[at - 1] as? ReferenceInstruction)?.reference as? MethodReference) ?: return@mapNotNull null
            if (built.definingClass != barClass || built.name != "<init>") return@mapNotNull null
        }
        val data = classDef(barClass)?.fields?.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == read.dataType }
            ?.singleOrNull() ?: return@mapNotNull null
        ReelBarReturn(at, register, barClass, "$barClass->${data.name}:${data.type}", component)
    }
    val bar = found.singleOrNull()
        ?: refuse("expected the scrubber render to return one bar it made with the video data, found ${found.size}")
    if (bar.at <= read.at + 1) refuse("the scrubber render returns its bar before it reads the video data")
    return bar
}

/**
 * Where the scrubber's render stores whether this reel is the first in the Reels tab ([at], the
 * `iput-boolean` of [register] after `ImmutableMap.get("ReelsViewStatePosition").equals(0)`).
 * Facebook uses that flag to defer rendering the scrubber on a cold start until a playback state
 * event arrives, which can miss or stall past `MISSED_HAND_OVER_MS` (#575, #715).
 */
internal class FirstReelDefer(val at: Int, val register: Int)

internal fun firstReelDefer(read: ReelVideoRead): FirstReelDefer? {
    val code = read.method.code()
    val positions = code.indices.filter { at ->
        (code[at] as? ReferenceInstruction)?.reference?.let { it is StringReference && it.string == REELS_VIEW_STATE_POSITION } == true
    }
    if (positions.isEmpty()) return null
    val pos = positions.singleOrNull()
        ?: refuse("${read.method.definingClass}->${read.method.name} loads \"$REELS_VIEW_STATE_POSITION\" ${positions.size} times, expected one")
    val equals = (pos + 1 until minOf(pos + 12, code.size)).firstOrNull { at ->
        code[at].opcode == Opcode.INVOKE_VIRTUAL &&
            ((code[at] as ReferenceInstruction).reference as? MethodReference)?.toString() == "Ljava/lang/Object;->equals(Ljava/lang/Object;)Z"
    } ?: refuse("${read.method.definingClass}->${read.method.name} loads \"$REELS_VIEW_STATE_POSITION\" without Object.equals")
    val move = code.getOrNull(equals + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT } as? OneRegisterInstruction
        ?: refuse("${read.method.definingClass}->${read.method.name} doesn't read the \"$REELS_VIEW_STATE_POSITION\" equals result")
    val store = code.getOrNull(equals + 2)?.takeIf { it.opcode == Opcode.IPUT_BOOLEAN } as? TwoRegisterInstruction
        ?: refuse("${read.method.definingClass}->${read.method.name} doesn't store the \"$REELS_VIEW_STATE_POSITION\" flag")
    val reg = move.registerA
    if (store.registerA != reg || reg > 15 || equals + 2 in branchTargets(code)) {
        refuse("${read.method.definingClass}->${read.method.name} has an unexpected \"$REELS_VIEW_STATE_POSITION\" store at ${equals + 2}")
    }
    return FirstReelDefer(equals + 2, reg)
}

/** Whether [instruction] loads the int constant 0, which is also how dex loads null. */
private fun isNullConstant(instruction: Instruction?) =
    instruction != null && instruction.opcode in setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST) &&
        (instruction as NarrowLiteralInstruction).narrowLiteral == 0

/** The Reels footer's seek bar status enum and its HIDDEN and VISIBLE values, as `class->name:type`. */
internal class SeekBarStatus(val type: String, val hidden: String, val visible: String, val dragging: String)

/**
 * The seek bar status (582 `LX/AGw;`): the one enum of [holders] whose `<clinit>` builds exactly
 * three values, named [STATUS_HIDDEN], [STATUS_VISIBLE] and [STATUS_DRAGGING], each name the last
 * string loaded before the value's `sput-object`. Refuses unless there's exactly one.
 */
internal fun seekBarStatus(holders: List<ClassDef>): SeekBarStatus {
    val names = setOf(STATUS_HIDDEN, STATUS_VISIBLE, STATUS_DRAGGING)
    val found = holders.distinctBy { it.type }.mapNotNull { enum -> enumFields(enum)?.takeIf { it.keys == names }?.let { enum.type to it } }
    val (type, values) = found.singleOrNull()
        ?: refuse("expected one enum of $STATUS_HIDDEN, $STATUS_VISIBLE and $STATUS_DRAGGING, found ${found.size}")
    return SeekBarStatus(type, values.getValue(STATUS_HIDDEN), values.getValue(STATUS_VISIBLE), values.getValue(STATUS_DRAGGING))
}

/** An enum's fields by value name, each name the last string its `<clinit>` loads before the value's `sput-object`. */
private fun enumFields(enum: ClassDef): Map<String, String>? {
    if (enum.superclass != "Ljava/lang/Enum;") return null
    val code = enum.methods.singleOrNull { it.name == "<clinit>" }?.implementation?.instructions ?: return null
    var name: String? = null
    val values = mutableMapOf<String, String>()
    for (instruction in code) {
        val reference = (instruction as? ReferenceInstruction)?.reference
        if (reference is StringReference) name = reference.string
        if (instruction.opcode == Opcode.SPUT_OBJECT && reference is FieldReference && reference.type == enum.type) {
            values[name ?: return null] = reference.toString()
            name = null
        }
    }
    return values
}

/** A reel footer's looks: [shown], its everyday one, and [seeking], the one a press of the bar asks for. */
internal class FooterVisibility(val shown: String, val seeking: String)

/**
 * The footer's looks (585 `LX/0B73;`): the one enum of [holders] building exactly [FOOTER_SHOWN],
 * [FOOTER_SEEKING], [FOOTER_HIDDEN] and [FOOTER_CLEAR]. Refuses unless there's exactly one.
 */
internal fun footerVisibility(holders: List<ClassDef>): FooterVisibility {
    val names = setOf(FOOTER_SHOWN, FOOTER_SEEKING, FOOTER_HIDDEN, FOOTER_CLEAR)
    val found = holders.distinctBy { it.type }.mapNotNull { enum -> enumFields(enum)?.takeIf { it.keys == names } }
    val values = found.singleOrNull()
        ?: refuse("expected one enum of ${names.joinToString()}, found ${found.size}")
    return FooterVisibility(values.getValue(FOOTER_SHOWN), values.getValue(FOOTER_SEEKING))
}

/**
 * Where a reel's footer answers a press of the bar (585 `LX/0B7A;->A06`): [method] of [type] loads
 * [FooterVisibility.seeking] into [register] at [at] and the very next instruction hands it to the
 * footer's [FUNCTION1_INVOKE].
 */
internal class FooterSeek(val type: String, val method: Method, val at: Int, val register: Int)

/**
 * The one such load in [owners], the classes with a [FUNCTION1] field. Nothing may jump onto the load,
 * or a press could get past a hook in front of it. Refuses unless there's exactly one.
 */
internal fun footerSeek(owners: List<ClassDef>, visibility: FooterVisibility): FooterSeek {
    val found = owners.distinctBy { it.type }.flatMap { owner ->
        owner.methods.flatMap { method ->
            val code = method.code()
            code.indices.filter { at ->
                val load = code[at]
                val invoke = code.getOrNull(at + 1)
                load.opcode == Opcode.SGET_OBJECT && load.reference() == visibility.seeking &&
                    invoke?.reference() == FUNCTION1_INVOKE &&
                    (invoke as FiveRegisterInstruction).registerD == (load as OneRegisterInstruction).registerA
            }.map { at -> FooterSeek(owner.type, method, at, (code[at] as OneRegisterInstruction).registerA) }
        }
    }
    val seek = found.singleOrNull()
        ?: refuse("expected one method handing ${visibility.seeking} to a Function1, found ${found.size}")
    if (seek.at in branchTargets(seek.method.code())) refuse("${seek.type}->${seek.method.name} jumps onto its ${visibility.seeking}")
    return seek
}

/**
 * The class keeping the footer's status (582 `LX/AGv;`): [update], its one store of a new status
 * into [field] at [store], from register [new] into the object in [self], with the status before it
 * in [old]; [receiver], the register `this` arrives in, which is [self] unless the update copies it
 * into a local first (588); [handOn], the call the new status goes to after the store; and
 * [constructor], whose one store of the starting status is at [initialStore], done with that status
 * at [started]: right after the store, or on 584 (`LX/AEI;`), which copies the start into a second
 * field it never reads, after that copy too.
 */
internal class StatusHolder(
    val type: String,
    val field: String,
    val update: Method,
    val store: Int,
    val new: Int,
    val old: Int,
    val self: Int,
    val receiver: Int,
    val handOn: String,
    val constructor: Method,
    val initialStore: Int,
    val started: Int,
)

private fun Method.code() = readOnly().implementation?.instructions?.toList().orEmpty()

private fun stores(method: Method, field: String) = method.code().withIndex().filter { (_, it) ->
    it.opcode == Opcode.IPUT_OBJECT && ((it as ReferenceInstruction).reference as? FieldReference)?.toString() == field
}.map { it.index }

/**
 * The status holder among [owners], the classes with a field of [status]' type: the one whose
 * instance `V` method stores a status into its own field once, hands that same register on after the
 * store ([statusHandOn]), and reads the field once before it, into a register no instruction between
 * the read and the store writes. Its one constructor stores the starting status into that field
 * once, with no branch anywhere in it. Refuses unless there's exactly one.
 */
internal fun statusHolder(owners: List<ClassDef>, status: SeekBarStatus): StatusHolder {
    val found = owners.distinctBy { it.type }.flatMap { owner ->
        owner.fields.filter { it.type == status.type && !AccessFlags.STATIC.isSet(it.accessFlags) }.flatMap { declared ->
            val field = "${owner.type}->${declared.name}:${status.type}"
            owner.methods.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" && it.name != "<init>" }
                .mapNotNull { update -> holderOf(owner, field, update, status) }
        }
    }
    return found.singleOrNull()
        ?: refuse("expected one class storing a ${status.type} and handing it on, found ${found.size}")
}

private val OBJECT_MOVES = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)

/**
 * Whether [register], at instruction [at], can only hold a copy of [receiver] that was made while
 * [receiver] was still the `this` the method got. 588's update copies itself into a low local first
 * (arm64 `LX/09ql;->A00`: `move-object/from16 v1, v19`).
 */
private fun Method.holdsReceiver(at: Int, register: Int, receiver: Int): Boolean {
    val copy = writersReaching(at, register).singleOrNull()?.takeIf { it >= 0 } ?: return false
    val move = code()[copy]
    return move.opcode in OBJECT_MOVES && (move as TwoRegisterInstruction).registerB == receiver &&
        writersReaching(copy, receiver) == listOf(-1)
}

/**
 * The call [code] hands the status in [register] to after its store: [FUNCTION1_INVOKE], or from 588,
 * where that call was inlined, the constructor of the event it builds on the status alone (arm64
 * `new LX/09IN;(LX/09qm;)`). Null when it does neither.
 */
private fun statusHandOn(code: List<Instruction>, register: Int, status: String): String? = code.firstNotNullOfOrNull {
    val call = it as? FiveRegisterInstruction ?: return@firstNotNullOfOrNull null
    val reference = (it as? ReferenceInstruction)?.reference as? MethodReference ?: return@firstNotNullOfOrNull null
    val handsOn = call.registerCount == 2 && call.registerD == register && when (it.opcode) {
        Opcode.INVOKE_INTERFACE -> reference.toString() == FUNCTION1_INVOKE
        Opcode.INVOKE_DIRECT -> reference.name == "<init>" && reference.parameterTypes.map(CharSequence::toString) == listOf(status)
        else -> false
    }
    reference.toString().takeIf { handsOn }
}

private fun holderOf(owner: ClassDef, field: String, update: Method, status: SeekBarStatus): StatusHolder? {
    val code = update.code()
    val store = stores(update, field).singleOrNull() ?: return null
    val put = code[store] as TwoRegisterInstruction
    // `this` sits right after the locals.
    val receiver = update.localRegisterCount()
    val self = put.registerB
    if (self != receiver && !update.holdsReceiver(store, self, receiver)) return null
    val handOn = statusHandOn(code.drop(store + 1), put.registerA, status.type) ?: return null
    val read = code.withIndex().filter { (index, it) ->
        index < store && it.opcode == Opcode.IGET_OBJECT && ((it as ReferenceInstruction).reference as FieldReference).toString() == field
    }.singleOrNull() ?: return null
    val old = (read.value as TwoRegisterInstruction).registerA
    val overwritten = code.subList(read.index + 1, store).any {
        val target = (it as? OneRegisterInstruction)?.registerA
        target != null && (it.opcode.setsRegister() && target == old || it.opcode.setsWideRegister() && target + 1 == old)
    }
    if (overwritten || old == put.registerA) return null
    val constructors = owner.methods.filter { it.name == "<init>" && stores(it, field).size == 1 }
    val constructor = constructors.singleOrNull() ?: return null
    val start = constructor.code()
    if (start.any { it is OffsetInstruction }) return null
    val initialStore = stores(constructor, field).single()
    val stored = (start[initialStore] as TwoRegisterInstruction).registerA
    val started = (initialStore + 1 until start.size).firstOrNull { stored !in constructor.liveAcrossInjection(it) } ?: return null
    // The hooks there read the holder off the register the start was stored into it from.
    val holder = (start[initialStore] as TwoRegisterInstruction).registerB
    val rewritten = start.subList(initialStore + 1, started).any {
        val target = (it as? OneRegisterInstruction)?.registerA
        target != null && (it.opcode.setsRegister() && target == holder || it.opcode.setsWideRegister() && target + 1 == holder)
    }
    if (rewritten) return null
    return StatusHolder(owner.type, field, update, store, put.registerA, old, self, receiver, handOn, constructor, initialStore, started)
}

/**
 * The plugin's two size methods, or its full-size one and the shrinks [inlined] where it's called
 * (589), or neither of its own and the one shrink inlined beside the full-size run (591).
 */
internal class BarSizes(val shrink: Method?, val fullSize: Method?, val inlined: List<InlinedShrink> = emptyList())

/**
 * A shrink inlined into a method that calls the full-size one (589 `LX/09Fg;->A06` from 49,
 * `LX/12El;->A06` from 11): where the hook goes ([at], inside the shrink's straight run, ahead of
 * its thumb), the SeekBar's and the plugin's registers there, a local the hook may borrow, and
 * where the shrink goes on to once done ([after], its closing goto's target). [fullAt] is where the
 * run making the same SeekBar full size starts, when that's inlined into [method] too (591).
 */
internal class InlinedShrink(
    val method: Method,
    val at: Int,
    val seekBar: Int,
    val plugin: Int,
    val free: Int,
    val after: Int,
    val fullAt: Int? = null,
)

/**
 * The plugin's static `(SeekBar, plugin)V` size methods, both setting the thumb's alpha and whether
 * the bar takes drags: the full-size one loads 255 for the alpha, the shrinking one doesn't.
 * Refuses unless there's exactly one of each, or, as on 589, the full-size one alone with the
 * shrink inlined once into each method of [callers] that calls it ([inlinedShrink]), or, as on 591,
 * neither, with both inlined into one method of [callers] ([besideFullSize]).
 */
internal fun barSizes(plugin: ClassDef, callers: () -> List<ClassDef> = { emptyList() }): BarSizes {
    val sizes = plugin.methods.filter { method ->
        AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
            method.parameterTypes.map(CharSequence::toString) == listOf(SEEK_BAR, plugin.type) &&
            method.calls(SET_ALPHA) && method.calls(SET_ENABLED)
    }
    val (fullSize, shrink) = sizes.partition { method ->
        method.implementation!!.instructions.any { (it as? WideLiteralInstruction)?.wideLiteral == 255L }
    }
    if (fullSize.size == 1 && shrink.isEmpty()) {
        val full = fullSize.single()
        val asking = callers().distinctBy { it.type }.flatMap { owner -> owner.methods.filter { it.calls(full.toString()) } }
        val inlined = asking.map { method ->
            inlinedShrink(method, plugin.type) ?: refuse("${method.definingClass}->${method.name} makes the SeekBar full size but has no one shrink inlined")
        }
        if (inlined.isNotEmpty()) return BarSizes(null, full, inlined)
    }
    if (fullSize.isEmpty() && shrink.isEmpty()) {
        val inlined = callers().distinctBy { it.type }.flatMap { owner -> owner.methods.filter { it.calls(GET_THUMB) } }
            .mapNotNull { method -> inlinedShrink(method, plugin.type)?.let { besideFullSize(it, plugin.type) } }
        if (inlined.size == 1) return BarSizes(null, null, inlined)
    }
    if (fullSize.size != 1 || shrink.size != 1) {
        refuse(
            "${plugin.type} has ${fullSize.size} method(s) making its SeekBar full size and ${shrink.size} " +
                "shrinking it, expected one of each",
        )
    }
    return BarSizes(shrink.single(), fullSize.single())
}

private val MOVE_RESULTS = setOf(Opcode.MOVE_RESULT, Opcode.MOVE_RESULT_WIDE, Opcode.MOVE_RESULT_OBJECT)
private const val GET_THUMB = "Landroid/widget/AbsSeekBar;->getThumb()Landroid/graphics/drawable/Drawable;"

/**
 * The one shrink of [plugin]'s SeekBar inlined into [method]: the thumb read off the SeekBar, its
 * alpha set from a constant other than 255, the bar's drags set, a boolean of the plugin stored and
 * a goto on, run straight from the start of a stretch nothing jumps into past its first instruction.
 * The hook goes at the stretch's first instruction that isn't a `move-result`, after the first.
 * Null unless there's exactly one, the SeekBar and the plugin sit in their registers from there and
 * at v15 or below, and a local is free there.
 */
internal fun inlinedShrink(method: Method, plugin: String): InlinedShrink? {
    val code = method.implementation?.instructions?.toList() ?: return null
    val flow = ControlFlow.of(method)
    val landings = code.indices.flatMap { at -> flow.normal[at].filter { it != at + 1 } + flow.exceptional[at] }.toSet()
    fun call(at: Int) = (code.getOrNull(at) as? ReferenceInstruction)?.reference?.toString()
    fun registers(at: Int) = (code[at] as? FiveRegisterInstruction)?.let { listOf(it.registerC, it.registerD).take(it.registerCount) }
    val found = code.indices.mapNotNull { thumb ->
        if (call(thumb) != GET_THUMB || code.getOrNull(thumb + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT) return@mapNotNull null
        val seekBar = registers(thumb)?.singleOrNull() ?: return@mapNotNull null
        val drawable = (code[thumb + 1] as OneRegisterInstruction).registerA
        val alpha = registers(thumb + 2)?.takeIf { call(thumb + 2) == SET_ALPHA && it.first() == drawable }?.get(1) ?: return@mapNotNull null
        val values = method.writersReaching(thumb + 2, alpha).map { (code.getOrNull(it) as? WideLiteralInstruction)?.wideLiteral }
        if (values.isEmpty() || values.any { it == null || it == 255L }) return@mapNotNull null
        if (call(thumb + 3) != SET_ENABLED || registers(thumb + 3)?.first() != seekBar) return@mapNotNull null
        val store = code.getOrNull(thumb + 4)?.takeIf { it.opcode == Opcode.IPUT_BOOLEAN } as? TwoRegisterInstruction ?: return@mapNotNull null
        if (((store as ReferenceInstruction).reference as FieldReference).definingClass != plugin) return@mapNotNull null
        val close = thumb + 5
        if (code.getOrNull(close)?.opcode !in setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32)) return@mapNotNull null
        val after = flow.normal[close].single()
        var start = thumb
        while (start > 0 && start !in landings && code[start - 1].opcode.canContinue() && code[start - 1] !is OffsetInstruction) start--
        val at = (start + 1..thumb).firstOrNull { code[it].opcode !in MOVE_RESULTS } ?: return@mapNotNull null
        val holder = store.registerB
        if (seekBar > 15 || holder > 15 || (at until thumb + 4).any { writes(code[it], seekBar) || writes(code[it], holder) }) {
            return@mapNotNull null
        }
        val live = method.liveAcrossInjection(at, listOf(after))
        val free = (0 until minOf(method.localRegisterCount(), 16)).firstOrNull { it !in live } ?: return@mapNotNull null
        InlinedShrink(method, at, seekBar, holder, free, after)
    }
    return found.singleOrNull()
}

/**
 * The inlined [shrink] with the start of the full-size run beside it (591 `LX/0BTx;->A04`: the
 * shrink from 64, the full size from 22). That run reads the same SeekBar's thumb, sets its alpha to
 * 255, its drags and the same plugin's flag, with only constants in between, and goes on where the
 * shrink does. Null unless there's exactly one, every register it reads holds at the shrink what it
 * holds there, and a local is free both ways.
 */
internal fun besideFullSize(shrink: InlinedShrink, plugin: String): InlinedShrink? {
    val method = shrink.method
    val code = method.implementation!!.instructions.toList()
    val flow = ControlFlow.of(method)
    val landings = code.indices.flatMap { at -> flow.normal[at].filter { it != at + 1 } + flow.exceptional[at] }.toSet()
    fun call(at: Int) = (code[at] as? ReferenceInstruction)?.reference?.toString()
    fun registers(at: Int) = (code[at] as? FiveRegisterInstruction)?.let { listOf(it.registerC, it.registerD).take(it.registerCount) }
    val starts = code.indices.filter { call(it) == GET_THUMB && registers(it) == listOf(shrink.seekBar) }.mapNotNull { thumb ->
        val drawable = code.getOrNull(thumb + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction
            ?: return@mapNotNull null
        val steps = (thumb + 2 until code.size).filter { code[it] !is WideLiteralInstruction }.take(3)
        if (steps.size != 3 || steps.last() - thumb > 7 || (thumb + 1..steps.last()).any { it in landings }) return@mapNotNull null
        val (alpha, drags, flag) = steps
        if (call(alpha) != SET_ALPHA || registers(alpha)?.first() != drawable.registerA) return@mapNotNull null
        val values = method.writersReaching(alpha, registers(alpha)!![1]).map { (code.getOrNull(it) as? WideLiteralInstruction)?.wideLiteral }
        if (values.isEmpty() || values.any { it != 255L }) return@mapNotNull null
        if (call(drags) != SET_ENABLED || registers(drags)?.first() != shrink.seekBar) return@mapNotNull null
        val store = code[flag].takeIf { it.opcode == Opcode.IPUT_BOOLEAN } as? TwoRegisterInstruction ?: return@mapNotNull null
        if (store.registerB != shrink.plugin || ((store as ReferenceInstruction).reference as FieldReference).definingClass != plugin) {
            return@mapNotNull null
        }
        val next = flow.normal[flag].single().let {
            if (code[it].opcode in setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32)) flow.normal[it].single() else it
        }
        if (next != shrink.after) return@mapNotNull null
        var start = thumb
        while (start > 0 && start !in landings && code[start - 1].opcode.canContinue() && code[start - 1] !is OffsetInstruction) start--
        start
    }
    val start = starts.singleOrNull() ?: return null
    val reads = RegisterLiveness.of(method).liveInto(start)
    if (reads.any { method.writersReaching(start, it).toSet() != method.writersReaching(shrink.at, it).toSet() }) return null
    val live = method.liveAcrossInjection(shrink.at, listOf(start))
    val free = (0 until minOf(method.localRegisterCount(), 16)).firstOrNull { it !in live } ?: return null
    return InlinedShrink(method, shrink.at, shrink.seekBar, shrink.plugin, free, shrink.after, start)
}

/**
 * The full-screen controls' fade timer: the one instance `()V` method of [controls] that calls
 * [SEND_DELAYED], after [REMOVE_MESSAGES] drops the timer already set.
 */
internal fun fadeTimer(controls: ClassDef): Method {
    val timers = controls.methods.filter { it.calls(SEND_DELAYED) }
    val timer = timers.singleOrNull()
        ?: refuse("${controls.type} sets a delayed message in ${timers.size} methods, expected one, its fade timer")
    if (AccessFlags.STATIC.isSet(timer.accessFlags) || timer.returnType != "V" || timer.parameterTypes.isNotEmpty() ||
        !timer.calls(REMOVE_MESSAGES)
    ) {
        refuse("${controls.type}->${timer.name}, its fade timer, is no longer an instance ()V that drops the old timer first")
    }
    return timer
}

/**
 * The newer player's controls hide: the [method] posting it, the class it's a method of ([owner]),
 * the [extension] class whose Handler it posts on, and the index of that post.
 */
internal data class ControlsHide(val owner: ClassDef, val method: Method, val extension: String, val post: Int)

private const val HANDLER = "Landroid/os/Handler;"

/**
 * The classes the controls extension's name stands for in [holder]: the holder itself where its
 * name method just returns [CONTROLS_EXTENSION] (588 `LX/0QX5;`), or where Redex merged the video
 * extensions' name methods into one that picks the name by class (589 `LX/0U6t;->A0I`), the class
 * the `instance-of` right before the name tests for (589 `LX/0UAX;`).
 */
internal fun controlsExtensionTypes(holder: ClassDef): List<String> = methodsHolding(holder, CONTROLS_EXTENSION).flatMap { method ->
    val code = method.implementation?.instructions?.toList().orEmpty()
    code.indices.filter { (code[it] as? ReferenceInstruction)?.reference?.toString() == CONTROLS_EXTENSION }.map { at ->
        val test = code.getOrNull(at - 1)?.takeIf { it.opcode == Opcode.IF_EQZ } as? OneRegisterInstruction
        val check = code.getOrNull(at - 2)?.takeIf { it.opcode == Opcode.INSTANCE_OF } as? TwoRegisterInstruction
        if (test != null && check != null && check.registerA == test.registerA) {
            ((check as ReferenceInstruction).reference as TypeReference).type
        } else {
            holder.type
        }
    }
}.distinct()

/**
 * The indexes in [method] that post a runnable with a delay on a Handler read from a Handler field
 * of [extension], and on nothing else.
 */
internal fun hidePosts(method: Method, extension: String): List<Int> {
    val code = method.implementation?.instructions?.toList().orEmpty()
    return code.indices.filter { at ->
        val post = code[at]
        if ((post as? ReferenceInstruction)?.reference?.toString() != POST_DELAYED) return@filter false
        val handler = (post as? FiveRegisterInstruction)?.registerC ?: (post as? RegisterRangeInstruction)?.startRegister
            ?: return@filter false
        val writers = method.writersReaching(at, handler)
        writers.isNotEmpty() && writers.all { writer ->
            val read = code.getOrNull(writer)?.takeIf { it.opcode == Opcode.IGET_OBJECT } as? ReferenceInstruction
            (read?.reference as? FieldReference)?.let { it.definingClass == extension && it.type == HANDLER } == true
        }
    }
}

/**
 * The newer player's controls hide: the one method that drops its pending callbacks and posts a
 * runnable on the Handler of the class [CONTROLS_EXTENSION] stands for in [holders] (the classes
 * loading it), once. Up to 588 that's an instance `V` method of the extension itself. On 589 Redex
 * merged it with other extensions' into a lambda that picks the extension by class
 * (`LX/0UBv;->invoke`, among four posts), found through the classes [referencing] reads as using a
 * type.
 */
internal fun extensionFadeTimer(holders: List<ClassDef>, referencing: (String) -> List<ClassDef> = { emptyList() }): ControlsHide {
    val extensions = holders.flatMap(::controlsExtensionTypes).distinct()
    val own = holders.flatMap { holder ->
        holder.methods.filter {
            !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" && it.calls(POST_DELAYED) &&
                it.calls(REMOVE_CALLBACKS)
        }.map { holder to it }
    }
    val timers = own.ifEmpty {
        extensions.flatMap { extension ->
            referencing(extension).distinctBy { it.type }.flatMap { owner ->
                owner.methods.filter { it.calls(POST_DELAYED) && it.calls(REMOVE_CALLBACKS) }.map { owner to it }
            }
        }
    }
    val hides = timers.flatMap { (owner, method) ->
        extensions.flatMap { extension -> hidePosts(method, extension).map { ControlsHide(owner, method, extension, it) } }
    }
    return hides.singleOrNull()
        ?: refuse("expected one post of the controls' hide on the Handler of \"$CONTROLS_EXTENSION\" (${extensions.joinToString()}), found ${hides.size}")
}

/**
 * The runnable the newer player's controls [hide] posts (587 `LX/0Otp;`, v7a `LX/0KvW;`, kept as
 * `VideoControlsExtension$getAutoFadeOutRunnable$runnable$1`): the hide builds it once into the
 * register its [POST_DELAYED] posts and stores it straight into a Runnable field, the cache it reads
 * first. Where Redex merged the hide with other video extensions' (587 v7a `LX/0Ksp;->A0I`, a dozen
 * runnables) that cache is what tells it apart. The extension's render (587 `LX/0Oru;->A0G`) gives the
 * same runnable to a visibility callback (`LX/0f2E;`) that posts it 3 seconds after the controls
 * mount, which is how the portrait video viewer hides them, so the hook in [hide] alone never reached
 * that viewer. The hook goes first in its `run()`, so it has to be a runnable of its own: a class with
 * nothing but constructors and that `run()`, with no switch picking among merged runnables (#447).
 * [classOf] reads a class of the APK.
 */
internal fun extensionFadeRunnable(hide: Method, classOf: (String) -> ClassDef?, postAt: Int? = null): Pair<ClassDef, Method> {
    val code = hide.implementation?.instructions?.toList().orEmpty()
    val post = (if (postAt != null) code.getOrNull(postAt)?.takeIf { (it as? ReferenceInstruction)?.reference?.toString() == POST_DELAYED }
        else code.singleOrNull { (it as? ReferenceInstruction)?.reference?.toString() == POST_DELAYED }) as? FiveRegisterInstruction
        ?: refuse("${hide.definingClass}->${hide.name} has no one invoke-virtual of postDelayed")
    // Where the hide is merged with other posts (589), only a runnable built for the hide's post counts.
    val reaching = postAt?.let { hide.writersReaching(it, post.registerD).toSet() }
    val types = code.indices.mapNotNull { at ->
        val build = code[at].takeIf { it.opcode == Opcode.NEW_INSTANCE } ?: return@mapNotNull null
        val register = (build as OneRegisterInstruction).registerA
        if (register != post.registerD || (reaching != null && at !in reaching)) return@mapNotNull null
        val cached = code.subList(at + 1, minOf(code.size, at + 3)).any {
            it.opcode == Opcode.IPUT_OBJECT && (it as TwoRegisterInstruction).registerA == register &&
                ((it as ReferenceInstruction).reference as FieldReference).type == RUNNABLE
        }
        ((build as ReferenceInstruction).reference as TypeReference).type.takeIf { cached }
    }.distinct().filter { classOf(it)?.interfaces?.contains(RUNNABLE) == true }
    val type = types.singleOrNull()
        ?: refuse("${hide.definingClass}->${hide.name} caches and posts ${types.size} runnables, expected the one controls hide")
    val runnable = classOf(type)!!
    val others = runnable.methods.filterNot { it.name == "<init>" || it.name == "run" }
    val run = runnable.methods.singleOrNull { it.name == "run" && it.returnType == "V" && it.parameterTypes.isEmpty() }
    if (run == null || others.isNotEmpty() || runnable.methods.count { it.name == "run" } != 1) {
        refuse("$type, the controls' fade runnable, isn't a class of its own with one run()V")
    }
    if (run.implementation?.instructions?.any { it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH } != false) {
        refuse("$type->run picks among merged runnables")
    }
    return runnable to run
}

/**
 * The landscape player's controls updater as its controller is built on it: [type] is the interface
 * the updater implements (581 `LX/9Wi;`, 582 `LX/9tH;`), which the controller's constructor takes,
 * unless [folded]. On 583 Redex folded the updater into its one controller, as a static method of the
 * controller taking it last (`LX/8Mz;->A00`), and [type] is that controller. [update] is the call the
 * controller makes to hand the updater a new control state.
 */
internal class ControlsUpdater(val type: String, val folded: Boolean, val update: String, val virtual: Boolean = false)

/**
 * The landscape player's controls updater, among [holders], whose interfaces are found with
 * [classOf]: an instance `V` method tracing [PLAYER_CONTROL_UPDATE] that an interface of its class
 * declares, or a static `V` method tracing it that takes its own class. Refuses unless there's
 * exactly one such interface or class.
 */
internal fun controlsUpdater(holders: List<ClassDef>, classOf: (String) -> ClassDef?): ControlsUpdater {
    val found = holders.distinctBy { it.type }.flatMap { holder ->
        methodsHolding(holder, PLAYER_CONTROL_UPDATE).filter { it.returnType == "V" }.flatMap { update ->
            val shape = "${update.name}(${update.parameterTypes.joinToString("")})V"
            if (AccessFlags.STATIC.isSet(update.accessFlags)) {
                listOf(ControlsUpdater(holder.type, true, "${holder.type}->$shape"))
                    .filter { holder.type in update.parameterTypes.map(CharSequence::toString) }
            } else {
                val faces = holder.interfaces.mapNotNull(classOf).filter { face -> face.methods.any { it.sameAs(update) } }
                    .map { ControlsUpdater(it.type, false, "${it.type}->$shape") }
                // 585 (arm64 LX/09hT;->A00, which the controller LX/09hU; is built with) drops the interface: the
                // updater is a class of its own that the controller's constructor takes. A bridge or synthetic
                // method is a lambda switch that merely traces the same string, never the updater.
                val flags = update.accessFlags
                if (faces.isEmpty() && !AccessFlags.BRIDGE.isSet(flags) && !AccessFlags.SYNTHETIC.isSet(flags)) {
                    listOf(ControlsUpdater(holder.type, false, "${holder.type}->$shape", virtual = true))
                } else {
                    faces
                }
            }
        }
    }.distinctBy { it.type }.ifEmpty { foldedFromCase(holders, classOf) }
    return found.singleOrNull()
        ?: refuse("expected one interface or controller for the controls updater tracing \"$PLAYER_CONTROL_UPDATE\", found ${found.size}")
}

/**
 * The folded updater a lambda case among [holders] leads to, when no updater traces
 * [PLAYER_CONTROL_UPDATE] itself. On 587 the folded updater (arm64 `LX/09Uw;->A00`) traces nothing,
 * and a bridge lambda case (`LX/0A6J;->A1A`) traces the string just after it writes the controller's
 * control state field. The updater is the controller's one static `V` method taking it last that
 * writes the same field.
 *
 * 588's Android 9+ build (#102, read 2026-11-19) keeps the updater a class of its own again, one
 * the controller's constructor takes (`LX/09N0;` takes `LX/09Mz;`), and its update
 * (`LX/09Mz;->A00(LX/01PU;LX/03BE;LX/09NP;)V`) traces nothing either. With no static update, the
 * updater is the one virtual call the controller's methods writing the field make to that class,
 * handing it a value of the field's type.
 */
private fun foldedFromCase(holders: List<ClassDef>, classOf: (String) -> ClassDef?): List<ControlsUpdater> {
    fun lambda(method: Method) = AccessFlags.BRIDGE.isSet(method.accessFlags) || AccessFlags.SYNTHETIC.isSet(method.accessFlags)
    fun FieldReference.key() = Triple(definingClass, name, type)
    val fields = holders.distinctBy { it.type }.flatMap { holder ->
        methodsHolding(holder, PLAYER_CONTROL_UPDATE).filter(::lambda).flatMap(::caseWrites)
    }.distinctBy { it.key() }
    return fields.mapNotNull { field ->
        val controller = classOf(field.definingClass) ?: return@mapNotNull null
        val updates = controller.methods.filter { method ->
            AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
                method.parameterTypes.lastOrNull()?.toString() == controller.type &&
                method.implementation?.instructions?.any { instruction ->
                    instruction.opcode == Opcode.IPUT_OBJECT &&
                        ((instruction as ReferenceInstruction).reference as FieldReference).key() == field.key()
                } == true
        }
        if (updates.isEmpty()) return@mapNotNull handedUpdater(controller, field)
        val update = updates.singleOrNull() ?: return@mapNotNull null
        ControlsUpdater(controller.type, true, "${controller.type}->${update.name}(${update.parameterTypes.joinToString("")})V")
    }.distinctBy { it.type }
}

/**
 * The updater [controller] was built with, as its instance methods writing [field] call it: one
 * `invoke-virtual` they all share, to a class the controller's constructor takes, of a `V` method
 * taking [field]'s type. Null unless every such method makes that one call.
 */
private fun handedUpdater(controller: ClassDef, field: FieldReference): ControlsUpdater? {
    val taken = controller.methods.filter { it.name == "<init>" }.flatMap { init -> init.parameterTypes.map(CharSequence::toString) }.toSet()
    val writers = controller.methods.filter { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.name != "<init>" &&
            method.implementation?.instructions?.any { instruction ->
                instruction.opcode == Opcode.IPUT_OBJECT && ((instruction as ReferenceInstruction).reference as FieldReference).let {
                    it.definingClass == field.definingClass && it.name == field.name && it.type == field.type
                }
            } == true
    }
    if (writers.isEmpty()) return null
    val calls = writers.map { method ->
        method.implementation!!.instructions.mapNotNull { instruction ->
            ((instruction as? ReferenceInstruction)?.takeIf { instruction.opcode == Opcode.INVOKE_VIRTUAL }?.reference as? MethodReference)
                ?.takeIf { call -> call.returnType == "V" && call.definingClass in taken && field.type in call.parameterTypes.map(CharSequence::toString) }
                ?.let { call -> "${call.definingClass}->${call.name}(${call.parameterTypes.joinToString("")})V" }
        }.toSet()
    }
    val shared = calls.first().takeIf { first -> calls.all { it == first } }?.singleOrNull() ?: return null
    return ControlsUpdater(shared.substringBefore("->"), false, shared, virtual = true)
}

/**
 * The object field [case] writes last before each place it traces [PLAYER_CONTROL_UPDATE], looking
 * back only through instructions that continue to the next one.
 */
private fun caseWrites(case: Method): List<FieldReference> {
    val code = case.implementation?.instructions?.toList().orEmpty()
    return code.indices.filter { at ->
        ((code[at] as? ReferenceInstruction)?.reference as? StringReference)?.string == PLAYER_CONTROL_UPDATE
    }.mapNotNull { traced ->
        (traced - 1 downTo 0).takeWhile { code[it].opcode.canContinue() }
            .firstOrNull { code[it].opcode == Opcode.IPUT_OBJECT }
            ?.let { (code[it] as ReferenceInstruction).reference as FieldReference }
    }
}

/**
 * Whether [classDef] is a controller of the controls [updater]: one whose constructor takes the
 * updater's interface, or the controller the updater is folded into.
 */
internal fun takesUpdater(classDef: ClassDef, updater: ControlsUpdater) = if (updater.folded) {
    classDef.type == updater.type
} else {
    classDef.methods.any { method -> method.name == "<init>" && method.parameterTypes.any { it.toString() == updater.type } }
}

/** The fields of [owner]'s own [RUNNABLE]s that [method] hands to an interface method with a delay. */
private fun delayedRunnables(owner: String, method: Method): Set<String> {
    val code = method.implementation?.instructions?.toList().orEmpty()
    return code.indices.mapNotNull { index ->
        val post = (code[index] as? ReferenceInstruction)?.takeIf { code[index].opcode == Opcode.INVOKE_INTERFACE }
            ?.reference as? MethodReference
        val field = (code.getOrNull(index - 1) as? ReferenceInstruction)?.takeIf { it.opcode == Opcode.IGET_OBJECT }
            ?.reference as? FieldReference
        field?.toString()?.takeIf {
            post != null && post.returnType == "V" && post.parameterTypes.map(CharSequence::toString) == listOf(RUNNABLE, "J") &&
                field.definingClass == owner && field.type == RUNNABLE
        }
    }.toSet()
}

private fun delayedRunnables(controller: ClassDef) = controller.methods.flatMap { delayedRunnables(controller.type, it) }.toSet()

/**
 * The landscape player's controls hide: of [controllers] (the classes taking the updater), the one
 * that posts one of its own runnables with a delay, that runnable's class, found with [classOf] as
 * the `new-instance` its constructor stores in the field, and its `run()V`, which asks that
 * controller to hide the controls through a method other than the one posting it.
 */
internal fun controlsHideRunnable(controllers: List<ClassDef>, classOf: (String) -> ClassDef?): Pair<ClassDef, Method> {
    val posting = controllers.distinctBy { it.type }.map { it to delayedRunnables(it) }.filter { it.second.isNotEmpty() }
    val (controller, fields) = posting.singleOrNull()
        ?: refuse("expected one class built with the controls updater to post a runnable with a delay, found ${posting.size}")
    val field = fields.singleOrNull()
        ?: refuse("${controller.type} posts ${fields.size} of its runnables with a delay, expected the one hide")
    val made = controller.methods.filter { it.name == "<init>" }.mapNotNull { init ->
        val code = init.implementation?.instructions?.toList().orEmpty()
        val put = code.indexOfFirst { it.opcode == Opcode.IPUT_OBJECT && (it as ReferenceInstruction).reference.toString() == field }
        if (put < 0) return@mapNotNull null
        val register = (code[put] as TwoRegisterInstruction).registerA
        code.subList(0, put).lastOrNull { it.opcode == Opcode.NEW_INSTANCE && (it as OneRegisterInstruction).registerA == register }
            ?.let { ((it as ReferenceInstruction).reference as TypeReference).type }
    }.distinct()
    val runnable = made.singleOrNull()?.let(classOf)?.takeIf { RUNNABLE in it.interfaces }
        ?: refuse("$field isn't filled with one Runnable of Facebook's by ${controller.type}'s constructor")
    val run = runnable.methods.singleOrNull { it.name == "run" && it.returnType == "V" && it.parameterTypes.isEmpty() }
        ?: refuse("${runnable.type}, the controls' hide runnable, has no run()V")
    val posters = controller.methods.filter { field in delayedRunnables(controller.type, it) }
    val asked = run.implementation!!.instructions.mapNotNull { instruction ->
        (instruction as? ReferenceInstruction)?.takeIf { instruction.opcode.name.startsWith("invoke") }?.reference as? MethodReference
    }.filter { it.definingClass == controller.type }
    if (asked.isEmpty() || asked.any { call -> posters.any { it.name == call.name && it.returnType == call.returnType } }) {
        refuse("${runnable.type}->run doesn't ask ${controller.type} to hide the controls")
    }
    return runnable to run
}

/**
 * First thing in the scrubber's passive look: while the extension keeps the bar, run the active
 * look on the same instance, hide the time label and the most replayed [graph] the way the passive
 * look does, and return. The graph is hidden by its own flag and redrawn; a graph the views holder
 * doesn't have yet is skipped.
 * Otherwise Facebook's own code runs from its first instruction. The range form names p0, which
 * can sit past v15 in these long methods, and so does the move that reads it into v0 (format 22x).
 *
 * The active look starts with Facebook's time writer, which moves the bar to the player's position,
 * or to the start when the reel's length isn't known yet. The passive look never moves the bar, so
 * the hook puts the bar back where it was. Letting go of a drag switches to the passive look just
 * before Facebook reads the bar to seek, and where the player hadn't followed the drag (a reel
 * showing preview frames instead) the seek went back to where the drag began (issue #120).
 */
internal fun MutableMethod.activeInstead(looks: ScrubberLooks, graph: GraphHide) {
    requireLocals(PATCH, 2)
    addInstructions(
        0,
        """
            invoke-static { }, $KEEPS_REEL_BAR
            move-result v0
            if-eqz v0, :facebook
            move-object/from16 v0, p0
            iget-object v0, v0, ${looks.viewsField}
            iget-object v0, v0, ${looks.barField}
            invoke-virtual { v0 }, $GET_PROGRESS
            move-result v1
            invoke-virtual/range { p0 .. p0 }, ${looks.type}->${looks.active.name}()V
            invoke-virtual { v0, v1 }, $SET_PROGRESS
            move-object/from16 v0, p0
            iget-object v0, v0, ${looks.viewsField}
            iget-object v0, v0, ${looks.labelField}
            invoke-static { v0 }, $HIDE_TIME_LABEL
            move-object/from16 v0, p0
            iget-object v0, v0, ${looks.viewsField}
            iget-object v0, v0, ${graph.graphField}
            if-eqz v0, :kept
            const/4 v1, 0x1
            iput-boolean v1, v0, ${graph.hiddenField}
            invoke-virtual { v0 }, $INVALIDATE
            :kept
            return-void
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * In the light mount, at the start of its branch for another video ([AnotherVideo.at]): while the
 * extension keeps the bar, run Facebook's [chapters] reset on a scrubber of its class, the one in
 * [AnotherVideo.scrubber] (on 584 on the helper that scrubber holds, skipped when there's none), and
 * hide the most replayed [graph] by its flag, then go on resetting the bar as always. Facebook hands
 * its one Reels scrubber reel after reel without asking for a look again, so the last reel's graph and
 * chapter marks, which only the passive look took away, stayed over the next reel's bar, and where the
 * marks had drawn the bar the next reel had none. The reset reads only what the scrubber's
 * constructor sets. A scrubber of another class, or a graph the views holder doesn't have, is
 * skipped. The hook borrows two low registers that nothing reads from there on, locals first, then
 * parameters, which 584's inlined mount needs.
 */
internal fun MutableMethod.clearsLastReel(looks: ScrubberLooks, graph: GraphHide, chapters: ChapterReset, another: AnotherVideo) {
    val at = another.at
    val (v, flag) = freeLocalsAt(PATCH, at, 2, parameters = true)
    val helper = chapters.field?.let {
        """
            iget-object v$v, v$v, $it
            if-eqz v$v, :facebook
        """
    }.orEmpty()
    addInstructions(
        at,
        """
            invoke-static { }, $CLEARS_LAST_REEL
            move-result v$v
            if-eqz v$v, :facebook
            move-object/from16 v$v, v${another.scrubber}
            instance-of v$flag, v$v, ${chapters.owner}
            if-eqz v$flag, :facebook
            check-cast v$v, ${chapters.owner}
            $helper
            invoke-static { v$v }, ${chapters.call}
            move-object/from16 v$v, v${another.scrubber}
            iget-object v$v, v$v, ${looks.viewsField}
            iget-object v$v, v$v, ${graph.graphField}
            if-eqz v$v, :facebook
            const/4 v$flag, 0x1
            iput-boolean v$flag, v$v, ${graph.hiddenField}
            invoke-virtual { v$v }, $INVALIDATE
        """,
        ExternalLabel("facebook", getInstruction(at)),
    )
}

/**
 * In the light mount, at the start of its branch for another video ([AnotherVideo.at]): hand the
 * extension the scrubber's time label and bar, which Facebook leaves where the last reel stopped until
 * the next one's progress update runs (#90, #120). A views holder that isn't there yet goes straight
 * on. The hook borrows two low registers that nothing reads from there on, locals first, then
 * parameters, which 584's inlined mount needs.
 */
internal fun MutableMethod.startsNextReelOver(looks: ScrubberLooks, another: AnotherVideo) {
    val at = another.at
    val (v, bar) = freeLocalsAt(PATCH, at, 2, parameters = true)
    addInstructions(
        at,
        """
            move-object/from16 v$v, v${another.scrubber}
            iget-object v$v, v$v, ${looks.viewsField}
            if-eqz v$v, :facebook
            iget-object v$bar, v$v, ${looks.barField}
            iget-object v$v, v$v, ${looks.labelField}
            invoke-static { v$v, v$bar }, $NEXT_REEL
        """,
        ExternalLabel("facebook", getInstruction(at)),
    )
}

/**
 * In the Reels scrubber registry's hand-over ([ReelHandOver]), right after it reads the reel's id: take
 * the scrubber off the holder Facebook picked, as Facebook does next, and hand the extension its time
 * label, its bar, the video id of the bar info it holds (null without one) and the reel's id. Then
 * Facebook's test of the id runs as before. A scrubber or views holder that isn't there goes straight
 * on. The hook borrows three low registers that nothing reads from there on, all 583's hand-over has
 * free there: the register that takes the scrubber takes the id after it, and the bar's register holds
 * the bar info first. The id's register is set to null before the info is tested, so it holds a String
 * on both ways onto the call. 584's hand-over has two free locals there, so its third is a parameter
 * Facebook is done with.
 */
internal fun MutableMethod.notesHandOver(handOver: ReelHandOver, looks: ScrubberLooks, another: AnotherVideo) {
    val (held, label, bar) = freeLocalsAt(PATCH, handOver.at, 3, parameters = true)
    addInstructions(
        handOver.at,
        """
            iget-object v$held, v${handOver.holder}, ${handOver.scrubber}
            if-eqz v$held, :facebook
            iget-object v$label, v$held, ${looks.viewsField}
            if-eqz v$label, :facebook
            iget-object v$bar, v$held, ${another.info}
            const/4 v$held, 0x0
            if-eqz v$bar, :ask
            iget-object v$held, v$bar, ${another.id}
            :ask
            iget-object v$bar, v$label, ${looks.barField}
            iget-object v$label, v$label, ${looks.labelField}
            invoke-static { v$label, v$bar, v$held, v${handOver.shown} }, $HANDS_OVER
        """,
        ExternalLabel("facebook", getInstruction(handOver.at)),
    )
}

/**
 * At the hand-over's one `return-void` ([ReelHandOver.end]), which every way on from the hook above
 * reaches: ask the extension whether Facebook left the scrubber on the last reel. It needs nothing
 * from the method, so nothing is borrowed. Nothing past the hook jumps onto the return; 589's jump
 * from before the trace keeps landing on the return itself, past the ask, as it never handed over.
 */
internal fun MutableMethod.checksHandOver(handOver: ReelHandOver) {
    addInstructions(handOver.end, "invoke-static { }, $LEFT_ON_LAST_REEL")
}

/**
 * At each of the hand-over's [ShortStops], ahead of the code that goes on to its return: tell the
 * extension the registry gave up for want of the reel's player, so it can run the hand-over again,
 * or for want of its id. Only the test reaches either, and nothing is borrowed. The later one goes in
 * first so the other's index holds.
 */
internal fun MutableMethod.notesShortStops(stops: ShortStops) {
    addInstructions(stops.noPlayer, "invoke-static { }, $REGISTRY_NO_PLAYER")
    addInstructions(stops.noId, "invoke-static { }, $REGISTRY_NO_ID")
}

/**
 * At the registry's test of its hide flag, or of the reel's key (589) ([RegistryReturns.test]), ahead of [notesRegistryAsk]'s
 * hook once it's in: hand the extension the method's own arguments, still as Facebook got them
 * ([checkHandOverAgain]), so a hand-over that stops short for the reel's player can run again.
 */
internal fun MutableMethod.keepsAsk(returns: RegistryReturns) {
    addInstructions(returns.test, "invoke-static/range { p0 .. p$HAND_OVER_PARAMETERS }, $ASKS_HAND_OVER")
}

/**
 * In the registry's hand-over, between the read of its hide flag and the test of it
 * ([RegistryReturns.test]): hand the extension the flag and the reel's key, both still in their
 * registers, so each call the registry gets is seen ahead of both early returns. Nothing is
 * borrowed, and only the read reaches the test. A registry with no flag (589) is asked at its test
 * of the key, with a free local set to no, and a key past v15 is copied into
 * [RegistryReturns.keyCopy] first.
 */
internal fun MutableMethod.notesRegistryAsk(returns: RegistryReturns) {
    val no = if (returns.hasFlag) "" else "const/4 v${returns.flag}, 0x0\n"
    val copy = returns.keyCopy?.let { "move-object/from16 v$it, v${returns.key}\n" } ?: ""
    addInstructions(returns.test, "$no${copy}invoke-static { v${returns.flag}, v${returns.keyCopy ?: returns.key} }, $REGISTRY_ASKS")
}

/**
 * At the registry's test for a scrubber holder ([RegistryReturns.noHolder]): with none, tell the
 * extension, and hand it the method's own arguments so it can run the hand-over again, then Facebook's
 * test returns as before. A holder goes straight to Facebook's test. Nothing is borrowed, the arguments
 * are still as Facebook got them ([checkHandOverAgain]), and only the instruction before reaches the test.
 */
internal fun MutableMethod.notesNoScrubber(returns: RegistryReturns) {
    addInstructions(
        returns.noHolder,
        """
            if-nez v${returns.holder}, :facebook
            invoke-static { }, $NO_SCRUBBER
            invoke-static/range { p0 .. p$HAND_OVER_PARAMETERS }, $MISSES_HAND_OVER
        """,
        ExternalLabel("facebook", getInstruction(returns.noHolder)),
    )
}

/**
 * In the scrubber's load, right after it stores the bar info of the reel it takes ([ScrubberLoad.at]):
 * hand the extension the scrubber's time label, the scrubber and that reel's id. A views holder that
 * isn't there goes straight on. The reel's id is read first, as the bar info's register may be one of
 * the free locals the hook borrows.
 */
internal fun MutableMethod.reportsLoad(looks: ScrubberLooks, load: ScrubberLoad, another: AnotherVideo) {
    val (label, scrubber, reel) = freeLocalsAt(PATCH, load.at, 3)
    addInstructions(
        load.at,
        """
            iget-object v$reel, v${load.info}, ${another.id}
            move-object/from16 v$label, p0
            iget-object v$label, v$label, ${looks.viewsField}
            if-eqz v$label, :facebook
            iget-object v$label, v$label, ${looks.labelField}
            move-object/from16 v$scrubber, p0
            invoke-static { v$label, v$scrubber, v$reel }, $LOADS
        """,
        ExternalLabel("facebook", getInstruction(load.at)),
    )
}

/**
 * With the switch on, a press of the bar hands the footer its everyday look instead of the seek one.
 * The load's register holds nothing Facebook reads, since the load overwrites it.
 */
internal fun MutableMethod.keepsOverlayOnPress(seek: FooterSeek, visibility: FooterVisibility) {
    val look = seek.register
    addInstructions(seek.at, """
            invoke-static { }, $KEEPS_OVERLAY
            move-result v$look
            if-eqz v$look, :facebook
            sget-object v$look, ${visibility.shown}
            goto :hand
        """, ExternalLabel("facebook", getInstruction(seek.at)), ExternalLabel("hand", getInstruction(seek.at + 1)))
}

/**
 * Ahead of the scrubber's unload clearing the registry's default holder ([HolderClear.store]): ask the
 * extension about what the registry holds and the scrubber's own holder. A yes skips Facebook's clear,
 * so a scrubber unloading late leaves the holder of the one loaded after it.
 */
internal fun MutableMethod.keepsNewerHolder(clear: HolderClear, load: ScrubberLoad, returns: RegistryReturns) {
    val (current, own) = freeLocalsAt(PATCH, clear.store, 2, targets = listOf(clear.store + 1))
    addInstructions(
        clear.store,
        """
            iget-object v$current, v${clear.registry}, ${returns.defaultHolder}
            move-object/from16 v$own, p0
            iget-object v$own, v$own, ${load.ownHolder}
            invoke-static { v$current, v$own }, $KEEPS_DEFAULT_HOLDER
            move-result v$current
            if-nez v$current, :kept
        """,
        ExternalLabel("kept", getInstruction(clear.store + 1)),
    )
}

/**
 * First thing in the light mount, at its trace ([AnotherVideo.start]): hand the extension the
 * scrubber's time label and the scrubber, as the scrubber takes the reel it's given. A views holder
 * that isn't there goes straight on. It goes in after the hooks at the branch for another video, whose
 * index is the unpatched mount's. The hook borrows two low locals that nothing reads from there on,
 * which at the top of the base's own mount is any two.
 */
internal fun MutableMethod.reportsMount(looks: ScrubberLooks, another: AnotherVideo) {
    val (label, scrubber) = freeLocalsAt(PATCH, another.start, 2)
    addInstructions(
        another.start,
        """
            move-object/from16 v$label, v${another.scrubber}
            iget-object v$label, v$label, ${looks.viewsField}
            if-eqz v$label, :facebook
            iget-object v$label, v$label, ${looks.labelField}
            move-object/from16 v$scrubber, v${another.scrubber}
            invoke-static { v$label, v$scrubber }, $MOUNTS
        """,
        ExternalLabel("facebook", getInstruction(another.start)),
    )
}

/** Whether [method] is the extension's [UPDATE_AGAIN_STUB]: static, void, taking one Object. */
internal fun isUpdateAgainStub(method: Method) = method.name == UPDATE_AGAIN_STUB &&
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
    method.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")

/**
 * Refuses unless the scrubber base and its progress update can be reached from the extension's
 * package, the update being the static method taking the base that the stub calls.
 */
internal fun checkUpdateAgain(progress: ProgressUpdate) {
    val base = progress.base
    if (!AccessFlags.PUBLIC.isSet(base.accessFlags)) refuse("${base.type}, the scrubber base, isn't public")
    val update = progress.update
    if (!AccessFlags.PUBLIC.isSet(update.accessFlags) || !AccessFlags.STATIC.isSet(update.accessFlags)) {
        refuse("${base.type}->${update.name}, the progress update, isn't public and static")
    }
}

/**
 * Fills the extension's [UPDATE_AGAIN_STUB] with a run of the scrubber base's progress update on
 * the scrubber it's handed: Facebook's frame callback runs the same update. d8 gives the stub no
 * locals of its own, so the scrubber is cast in p0.
 */
internal fun fillUpdateAgain(progress: ProgressUpdate) {
    checkUpdateAgain(progress)
    val base = progress.base.type
    val stub = mutableClassDefBy(PROGRESS_BAR).methods.singleOrNull(::isUpdateAgainStub)
        ?: refuse("$PROGRESS_BAR has no static void $UPDATE_AGAIN_STUB(Object)")
    stub.addInstructions(
        0,
        """
            check-cast p0, $base
            invoke-static { p0 }, $base->${progress.update.name}($base)V
        """,
    )
}

/**
 * The mark the scrubber's progress update returns on while a list scrolls, and Facebook's own way
 * of clearing it (#426), as smali text: the base's [state] field (585 `LX/0AE0;->A0O`), the [value]
 * method that gives that flow's current state, the state's class ([stateType], `LX/09RG;`) and its
 * [flag] the update tests (`A04`), and the base's [setter] (`A1I(Z)V`). Facebook's scroll listener
 * runs the setter with true as a scroll starts, which stops the update, and with false as the scroll
 * ends, which applies a look held back meanwhile and schedules the update again.
 */
internal class ScrollHide(val state: String, val value: String, val stateType: String, val flag: String, val setter: Method)

/**
 * Finds [ScrollHide] for [progress]: the one `iget-boolean` the update's body tests with `if-nez`
 * right after casting what its state field's flow gives, and the one non-private instance `(Z)V`
 * method of the base that builds a new state without reading that flag (the flag being its
 * argument) and schedules the next update. Refuses unless there's exactly one of each.
 */
internal fun scrollHide(progress: ProgressUpdate, classOf: (String) -> ClassDef? = { null }): ScrollHide {
    val base = progress.base.type
    val body = progress.body
    val code = body.implementation!!.instructions.toList()
    val where = "$base->${body.name}"
    val reads = code.indices.mapNotNull { at ->
        if (at < 2 || code[at].opcode != Opcode.IGET_BOOLEAN) return@mapNotNull null
        val read = code[at] as TwoRegisterInstruction
        val skip = code.getOrNull(at + 1)?.takeIf { it.opcode == Opcode.IF_NEZ } as? OneRegisterInstruction
        // 589 asks a static helper taking the flow for the state (`LX/07cL;->A0N`), which does the
        // ask and the cast itself.
        val helped = stateHelper(code[at - 2], classOf)
        val cast = if (helped != null) null else code[at - 1].takeIf { it.opcode == Opcode.CHECK_CAST } as? OneRegisterInstruction
        val result = code[if (helped != null) at - 1 else at - 2].takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction
        val askAt = if (helped != null) at - 2 else at - 3
        val ask = code.getOrNull(askAt)?.takeIf { it.opcode == Opcode.INVOKE_INTERFACE || helped != null } as? FiveRegisterInstruction
        if (skip?.registerA != read.registerA || (cast == null && helped == null) || result == null || ask == null || ask.registerCount != 1 ||
            (cast != null && result.registerA != cast.registerA) || read.registerB != result.registerA
        ) {
            return@mapNotNull null
        }
        val stateType = helped?.second ?: code[at - 1].reference() ?: return@mapNotNull null
        val flag = (read as ReferenceInstruction).reference as FieldReference
        val value = helped?.first ?: (ask as ReferenceInstruction).reference as MethodReference
        if (flag.definingClass != stateType || value.returnType != "Ljava/lang/Object;" || value.parameterTypes.isNotEmpty()) {
            return@mapNotNull null
        }
        // The flow is the one the base's own field holds, read into the register the ask is made on.
        val load = body.writersReaching(askAt, ask.registerC).singleOrNull()?.let { code.getOrNull(it) }
        val field = (load?.takeIf { it.opcode == Opcode.IGET_OBJECT } as? ReferenceInstruction)?.reference as? FieldReference
        if (field == null || field.definingClass != base || field.type != value.definingClass) return@mapNotNull null
        ScrollHide(field.toString(), value.toString(), stateType, flag.toString(), body)
    }.distinctBy { it.flag }
    val found = reads.singleOrNull()
        ?: refuse("$where tests ${reads.size} flags of its state before moving the bar, expected one, the scroll's")
    fun builds(instruction: Instruction): Boolean {
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
        return (instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE) &&
            call.definingClass == found.stateType && call.returnType == found.stateType
    }
    fun schedules(instruction: Instruction): Boolean {
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
        return instruction.opcode == Opcode.INVOKE_STATIC && call.definingClass == base && call.returnType == "V" &&
            call.parameterTypes.map(CharSequence::toString) == listOf(base, "J")
    }
    val setters = progress.base.methods.filter { method ->
        val instructions = method.implementation?.instructions?.toList() ?: return@filter false
        method.returnType == "V" && method.parameterTypes.map(CharSequence::toString) == listOf("Z") &&
            !AccessFlags.STATIC.isSet(method.accessFlags) && !AccessFlags.PRIVATE.isSet(method.accessFlags) &&
            instructions.any(::builds) && instructions.any(::schedules) &&
            instructions.none { it.opcode == Opcode.IGET_BOOLEAN && it.reference() == found.flag }
    }
    val setter = setters.singleOrNull()
        ?: refuse("$base has ${setters.size} methods setting ${found.flag} from their flag and scheduling the update, expected one")
    return ScrollHide(found.state, found.value, found.stateType, found.flag, setter)
}

/**
 * When [instruction] calls a static helper that only asks the flow it takes for its `()Object` value
 * and casts it (589 `LX/07cL;->A0N`), the flow's call and the state class; otherwise null.
 */
private fun stateHelper(instruction: Instruction, classOf: (String) -> ClassDef?): Pair<MethodReference, String>? {
    val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return null
    if (instruction.opcode != Opcode.INVOKE_STATIC || call.parameterTypes.size != 1 || !call.returnType.startsWith("L")) return null
    val helper = classOf(call.definingClass)?.methods?.singleOrNull {
        AccessFlags.STATIC.isSet(it.accessFlags) && it.name == call.name && it.returnType == call.returnType &&
            it.parameterTypes.map(CharSequence::toString) == call.parameterTypes.map(CharSequence::toString)
    }?.implementation ?: return null
    val steps = helper.instructions.toList()
    if (steps.size != 4) return null
    val ask = steps[0] as? FiveRegisterInstruction ?: return null
    val value = (steps[0] as ReferenceInstruction).reference as? MethodReference ?: return null
    val result = steps[1] as? OneRegisterInstruction ?: return null
    val cast = steps[2] as? OneRegisterInstruction ?: return null
    val back = steps[3] as? OneRegisterInstruction ?: return null
    val held = result.registerA
    if (ask.opcode != Opcode.INVOKE_INTERFACE || ask.registerCount != 1 || ask.registerC != helper.registerCount - 1 ||
        value.parameterTypes.isNotEmpty() || value.returnType != "Ljava/lang/Object;" ||
        steps[1].opcode != Opcode.MOVE_RESULT_OBJECT || steps[2].opcode != Opcode.CHECK_CAST || cast.registerA != held ||
        steps[2].reference() != call.returnType || steps[3].opcode != Opcode.RETURN_OBJECT || back.registerA != held
    ) {
        return null
    }
    return value to call.returnType
}

/** Whether [method] is the extension's [END_SCROLL_STUB]: static, boolean, taking one Object. */
internal fun isEndScrollStub(method: Method) = method.name == END_SCROLL_STUB &&
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Z" &&
    method.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")

/**
 * Refuses unless everything [endScrollHelper] uses is there and public, as redex leaves it: the state
 * field and its flow's class, the state's class and its flag, and the setter. [checkUpdateAgain] covers
 * the base the extension's stub calls.
 */
internal fun checkEndScroll(progress: ProgressUpdate, scroll: ScrollHide, classOf: (String) -> ClassDef?) {
    checkUpdateAgain(progress)
    if (!AccessFlags.PUBLIC.isSet(scroll.setter.accessFlags)) refuse("${progress.base.type}->${scroll.setter.name}, the scroll's setter, isn't public")
    fun publicField(descriptor: String) {
        val owner = descriptor.substringBefore("->")
        val name = descriptor.substringAfter("->").substringBefore(":")
        val type = classOf(owner) ?: refuse("$owner, holding $descriptor, isn't in this APK")
        if (!AccessFlags.PUBLIC.isSet(type.accessFlags)) refuse("$owner, holding $descriptor, isn't public")
        val field = type.fields.singleOrNull { it.name == name } ?: refuse("$descriptor isn't declared on $owner")
        if (!AccessFlags.PUBLIC.isSet(field.accessFlags)) refuse("$descriptor isn't public")
    }
    publicField(scroll.state)
    publicField(scroll.flag)
    val flow = scroll.value.substringBefore("->")
    val flowClass = classOf(flow)
    // A flow class from outside the APK (the framework's or a library's) is public to everyone.
    if (flowClass != null && !AccessFlags.PUBLIC.isSet(flowClass.accessFlags)) refuse("$flow, the scrubber's state flow, isn't public")
}

/**
 * The helper on the scrubber base: when the scrubber it's handed still carries the scroll mark
 * ([ScrollHide.flag]), runs the base's setter with false, as Facebook's scroll listener does when a
 * scroll ends, and answers true, otherwise false. One local for the state, and the scrubber cast in p0.
 */
internal fun endScrollHelper(base: String, scroll: ScrollHide): MutableMethod = ImmutableMethod(
    base,
    END_SCROLL_HELPER,
    listOf(ImmutableMethodParameter("Ljava/lang/Object;", null, null)),
    "Z",
    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(2),
).toMutable().apply {
    addInstructions(
        0,
        """
            check-cast p0, $base
            iget-object v0, p0, ${scroll.state}
            invoke-interface { v0 }, ${scroll.value}
            move-result-object v0
            check-cast v0, ${scroll.stateType}
            iget-boolean v0, v0, ${scroll.flag}
            if-eqz v0, :unmarked
            const/4 v0, 0x0
            invoke-virtual { p0, v0 }, $base->${scroll.setter.name}(Z)V
            const/4 v0, 0x1
            return v0
            :unmarked
            const/4 v0, 0x0
            return v0
        """,
    )
}

/**
 * Adds [endScrollHelper] to the scrubber base and fills the extension's [END_SCROLL_STUB] with a call
 * to it. d8 gives the stub no locals of its own, so the answer goes back in p0.
 */
internal fun fillEndScroll(progress: ProgressUpdate, scroll: ScrollHide) {
    checkEndScroll(progress, scroll) { classDefByOrNull(it) }
    val base = progress.base.type
    val owner = mutableClassDefBy(base)
    if (owner.methods.none { it.name == END_SCROLL_HELPER }) owner.methods.add(endScrollHelper(base, scroll))
    val stub = mutableClassDefBy(PROGRESS_BAR).methods.singleOrNull(::isEndScrollStub)
        ?: refuse("$PROGRESS_BAR has no static boolean $END_SCROLL_STUB(Object)")
    stub.addInstructions(
        0,
        """
            invoke-static { p0 }, $base->$END_SCROLL_HELPER(Ljava/lang/Object;)Z
            move-result p0
            return p0
        """,
    )
}

/** The registry's hand-over takes this many arguments, the reel's key and an int last, after its own instance. */
internal const val HAND_OVER_PARAMETERS = 8

/** Whether [method] is the extension's [HAND_OVER_AGAIN_STUB]: static, void, on [MISSES_HAND_OVER]'s arguments. */
internal fun isHandOverAgainStub(method: Method) = method.name == HAND_OVER_AGAIN_STUB &&
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
    method.parameterTypes.joinToString("") == MISSES_HAND_OVER.substringAfter("(").substringBefore(")")

/** Whether [method] is the extension's [HELD_BAR_INFO_STUB]: static, from an Object to an Object. */
internal fun isHeldBarInfoStub(method: Method) = method.name == HELD_BAR_INFO_STUB &&
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Ljava/lang/Object;" &&
    method.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")

/** Whether [method] is the extension's [SET_BAR_INFO_STUB]: static, void, on two Objects. */
internal fun isSetBarInfoStub(method: Method) = method.name == SET_BAR_INFO_STUB &&
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
    method.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;", "Ljava/lang/Object;")

/**
 * Refuses unless the extension can run the registry's hand-over again: the method takes the arguments
 * [MISSES_HAND_OVER] passes on, nothing overwrites one of them ahead of the test for a holder, and the
 * method, the class, each argument's type that's in this APK, and the scrubber's bar info field with
 * its type are all reachable from the extension's package.
 */
internal fun checkHandOverAgain(
    returns: RegistryReturns,
    another: AnotherVideo,
    classOf: (String) -> ClassDef?,
) {
    val method = returns.method
    val where = "${method.definingClass}->${method.name}"
    val types = method.parameterTypes.map(CharSequence::toString)
    if (types.size != HAND_OVER_PARAMETERS || types[HAND_OVER_PARAMETERS - 2] != "Ljava/lang/Integer;" || types.last() != "I") {
        refuse("$where no longer takes $HAND_OVER_PARAMETERS arguments ending in the reel's key and an int: $types")
    }
    if (!AccessFlags.PUBLIC.isSet(method.accessFlags) || AccessFlags.STATIC.isSet(method.accessFlags)) {
        refuse("$where isn't a public instance method")
    }
    val implementation = method.implementation!!
    val code = implementation.instructions.toList()
    val arguments = (implementation.registerCount - HAND_OVER_PARAMETERS - 1) until implementation.registerCount
    (0 until returns.noHolder).firstOrNull { index -> arguments.any { writes(code[index], it) } }?.let {
        refuse("$where overwrites an argument at $it, ahead of its test for a scrubber holder")
    }
    val infoOwner = another.info.substringBefore("->")
    val infoName = another.info.substringAfter("->").substringBefore(":")
    val infoType = another.info.substringAfter(":")
    (listOf(method.definingClass, infoOwner, infoType) + types).forEach { type ->
        val found = classOf(type) ?: return@forEach
        if (!AccessFlags.PUBLIC.isSet(found.accessFlags)) refuse("$type, which the hand-over's stubs name, isn't public")
    }
    val info = classOf(infoOwner)?.fields?.singleOrNull { it.name == infoName && it.type == infoType }
        ?: refuse("$infoOwner has no field ${another.info}")
    if (!AccessFlags.PUBLIC.isSet(info.accessFlags) || AccessFlags.FINAL.isSet(info.accessFlags)) {
        refuse("${another.info}, the scrubber's bar info, isn't public and writable")
    }
}

/**
 * Fills [HAND_OVER_AGAIN_STUB] with a call of the registry's hand-over on the arguments it's handed, and
 * [HELD_BAR_INFO_STUB] and [SET_BAR_INFO_STUB] with the read and write of the scrubber's bar info. d8
 * gives these stubs no locals of their own, so everything happens in the argument registers.
 */
internal fun fillHandOverAgain(returns: RegistryReturns, another: AnotherVideo) {
    val method = returns.method
    val types = method.parameterTypes.map(CharSequence::toString)
    val extension = mutableClassDefBy(PROGRESS_BAR)
    val again = extension.methods.singleOrNull(::isHandOverAgainStub) ?: refuse("$PROGRESS_BAR has no static void $HAND_OVER_AGAIN_STUB")
    val casts = (listOf(method.definingClass) + types).withIndex().filter { it.value != "I" }
        .joinToString("\n") { "check-cast p${it.index}, ${it.value}" }
    again.addInstructions(
        0,
        """
            $casts
            invoke-virtual/range { p0 .. p$HAND_OVER_PARAMETERS }, ${method.definingClass}->${method.name}(${types.joinToString("")})V
        """,
    )
    val held = extension.methods.singleOrNull(::isHeldBarInfoStub) ?: refuse("$PROGRESS_BAR has no static Object $HELD_BAR_INFO_STUB")
    held.addInstructions(
        0,
        """
            check-cast p0, ${another.info.substringBefore("->")}
            iget-object p0, p0, ${another.info}
            return-object p0
        """,
    )
    val set = extension.methods.singleOrNull(::isSetBarInfoStub) ?: refuse("$PROGRESS_BAR has no static void $SET_BAR_INFO_STUB")
    set.addInstructions(
        0,
        """
            check-cast p0, ${another.info.substringBefore("->")}
            check-cast p1, ${another.info.substringAfter(":")}
            iput-object p1, p0, ${another.info}
        """,
    )
}

/**
 * What the scrubber base's helper for #632 needs to run the registry's hand-over on a scrubber of its
 * own: the load's way to the registry, a static from the scrubber to a context ([context]) and a static
 * from that context and the registry's id ([id]) to the registry ([lookup]); the registry's hide flag
 * ([hideFlag]); and the fields of the base, or a class it extends, holding the registry's arguments:
 * the session, the reel, the host, the surface, the player origin and the reel's index (an Integer).
 */
internal class HeldHandOver(
    val context: String,
    val lookup: String,
    val id: Int,
    /** Null on 589, whose registry has none. */
    val hideFlag: String?,
    val session: String,
    val reel: String,
    val host: String,
    val surface: String,
    val origin: String,
    val index: String,
)

/**
 * 589's load (`LX/0A4V;->onLoad`) stores its holder in what a static of its own class answers on the
 * scrubber (`LX/0A4V;->A04`), which finds the registry the way 588's load does inline and casts it.
 * That static, the index of its cast and the register holding the scrubber there, or null unless the
 * registry at [store] in [method] comes from such a call on [self] and [classOf] has it.
 */
private fun registryFinder(
    method: Method,
    store: Int,
    registry: Int,
    self: Int,
    registryType: String,
    classOf: (String) -> ClassDef?,
): Triple<Method, Int, Int>? {
    val code = method.implementation!!.instructions.toList()
    val result = method.writersReaching(store, registry).singleOrNull()
        ?.takeIf { it > 0 && code[it].opcode == Opcode.MOVE_RESULT_OBJECT } ?: return null
    val call = code[result - 1] as? FiveRegisterInstruction ?: return null
    val called = (code[result - 1] as ReferenceInstruction).reference as? MethodReference ?: return null
    if (code[result - 1].opcode != Opcode.INVOKE_STATIC || call.registerCount != 1 || call.registerC != self ||
        method.writersReaching(result - 1, self) != listOf(-1) || called.returnType != registryType ||
        called.definingClass != method.definingClass || called.parameterTypes.map(CharSequence::toString) != listOf(method.definingClass)
    ) {
        return null
    }
    val finder = classOf(called.definingClass)?.methods?.singleOrNull {
        it.name == called.name && it.returnType == registryType &&
            it.parameterTypes.map(CharSequence::toString) == listOf(method.definingClass) && AccessFlags.STATIC.isSet(it.accessFlags)
    } ?: return null
    val finderCode = finder.implementation?.instructions?.toList() ?: return null
    val back = finderCode.indices.singleOrNull { finderCode[it].opcode == Opcode.RETURN_OBJECT } ?: return null
    val cast = finder.writersReaching(back, (finderCode[back] as OneRegisterInstruction).registerA).singleOrNull()
        ?.takeIf { it > 0 && finderCode[it].opcode == Opcode.CHECK_CAST && finderCode[it].reference() == registryType } ?: return null
    return Triple(finder, cast, finder.implementation!!.registerCount - 1)
}

/**
 * Finds the [HeldHandOver] for [base], whose [load] stores the scrubber's own holder as the registry's
 * default, and whose registry hands a reel over in [returns]' method. The registry is the one the load
 * stores in: a cast of what a static `(Context, int)` call answers on a constant and on what a static
 * `(View)` call answers on the scrubber, in the load or (589) in a static of its own it calls on the
 * scrubber ([registryFinder]). The reel, host and index fields are the ones the registry stores
 * its arguments in (the index boxed), and the session, surface and origin fields the one field of each
 * argument's type in [base] and the classes it extends that [classOf] has. Refuses unless each part is
 * there once and every field is public or [base]'s own.
 */
internal fun heldHandOver(base: ClassDef, load: ScrubberLoad, returns: RegistryReturns, classOf: (String) -> ClassDef?): HeldHandOver {
    val method = load.method
    val where = "${method.definingClass}->${method.name}"
    if (!AccessFlags.PUBLIC.isSet(base.accessFlags)) refuse("${base.type}, which the extension calls for the registry's hand-over, isn't public")
    val code = method.implementation!!.instructions.toList()
    val registryType = returns.method.definingClass
    val types = returns.method.parameterTypes.map(CharSequence::toString)
    val registryAccess = returns.method.accessFlags
    if (types.size != HAND_OVER_PARAMETERS || types[0] != "Landroid/content/Context;" || types[6] != "Ljava/lang/Integer;" || types[7] != "I" ||
        returns.method.returnType != "V" || AccessFlags.STATIC.isSet(registryAccess) || AccessFlags.PRIVATE.isSet(registryAccess) ||
        returns.method.name == "<init>"
    ) {
        refuse("$registryType->${returns.method.name} is no longer a void (Context, ..., Integer, int) method the scrubber can call")
    }
    fun writer(at: Int, register: Int, opcode: Opcode) =
        method.writersReaching(at, register).singleOrNull()?.takeIf { it > 0 && code[it].opcode == opcode }
    val store = code.indices.singleOrNull { code[it].opcode == Opcode.IPUT_OBJECT && code[it].reference() == returns.defaultHolder }
        ?: refuse("$where no longer stores the registry's default holder ${returns.defaultHolder} once")
    val registry = (code[store] as TwoRegisterInstruction).registerB
    val self = method.implementation!!.registerCount - 1 -
        method.parameterTypes.map { if (it.toString() == "J" || it.toString() == "D") 2 else 1 }.sum()
    val (finder, cast, scrubber) = writer(store, registry, Opcode.CHECK_CAST)?.takeIf { code[it].reference() == registryType }
        ?.let { Triple(method, it, self) }
        ?: registryFinder(method, store, registry, self, registryType, classOf)
        ?: refuse("$where no longer stores its holder in a $registryType it has just cast")
    val finderCode = finder.implementation!!.instructions.toList()
    fun finderWriter(at: Int, register: Int, opcode: Opcode) =
        finder.writersReaching(at, register).singleOrNull()?.takeIf { it > 0 && finderCode[it].opcode == opcode }
    val found = finderWriter(cast, (finderCode[cast] as OneRegisterInstruction).registerA, Opcode.MOVE_RESULT_OBJECT)
        ?: refuse("$where no longer casts a call's answer as the registry")
    val lookupCall = finderCode[found - 1] as? FiveRegisterInstruction
    val lookup = (finderCode[found - 1] as? ReferenceInstruction)?.reference as? MethodReference
    if (finderCode[found - 1].opcode != Opcode.INVOKE_STATIC || lookupCall == null || lookupCall.registerCount != 2 || lookup == null ||
        lookup.parameterTypes.map(CharSequence::toString) != listOf("Landroid/content/Context;", "I") || lookup.returnType != "Ljava/lang/Object;"
    ) {
        refuse("$where no longer finds the registry with a static (Context, int) call")
    }
    val idAt = finder.writersReaching(found - 1, lookupCall.registerD).singleOrNull()
    val id = idAt?.takeIf { it >= 0 && finderCode[it].opcode in setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST, Opcode.CONST_HIGH16) }
        ?.let { (finderCode[it] as NarrowLiteralInstruction).narrowLiteral }
        ?: refuse("$where no longer asks for the registry by a constant id")
    val contextAt = finderWriter(found - 1, lookupCall.registerC, Opcode.MOVE_RESULT_OBJECT)
        ?: refuse("$where no longer asks for the registry with a context a call answers")
    val contextCall = finderCode[contextAt - 1] as? FiveRegisterInstruction
    val context = (finderCode[contextAt - 1] as? ReferenceInstruction)?.reference as? MethodReference
    if (finderCode[contextAt - 1].opcode != Opcode.INVOKE_STATIC || contextCall == null || contextCall.registerCount != 1 || context == null ||
        context.parameterTypes.map(CharSequence::toString) != listOf("Landroid/view/View;") || context.returnType != "Landroid/content/Context;" ||
        contextCall.registerC != scrubber || finder.writersReaching(contextAt - 1, scrubber) != listOf(-1)
    ) {
        refuse("$where no longer takes the registry's context from the scrubber with a static (View) call")
    }

    val registryCode = returns.method.implementation!!.instructions.toList()
    val basePackage = base.type.substringBeforeLast('/')
    fun reachable(flags: Int, owner: String) = owner == base.type || !AccessFlags.PRIVATE.isSet(flags) &&
        (AccessFlags.PUBLIC.isSet(flags) || AccessFlags.PROTECTED.isSet(flags) || owner.substringBeforeLast('/') == basePackage)
    // 589's registry has no hide flag to read ([RegistryReturns.hasFlag]).
    val hideFlag = if (!returns.hasFlag) null else {
        val flag = registryCode[returns.test - 1].reference()?.takeIf { it.substringBefore("->") == registryType }
            ?: refuse("$registryType's hide flag is no longer a field of its own")
        val hideField = classOf(registryType)?.fields?.singleOrNull { "${it.definingClass}->${it.name}:${it.type}" == flag }
            ?: refuse("$flag, $registryType's hide flag, went missing")
        if (!reachable(hideField.accessFlags, registryType)) refuse("$flag, $registryType's hide flag, isn't for the scrubber to read")
        flag
    }
    val chain = generateSequence(base) { owner -> owner.superclass?.let(classOf) }.take(32).toList()
    val owners = chain.map { it.type }.toSet()
    fun usable(field: String, what: String): String {
        val owner = chain.firstOrNull { it.type == field.substringBefore("->") }
        val declared = owner?.fields?.singleOrNull { "${it.definingClass}->${it.name}:${it.type}" == field }
            ?: refuse("$field, the scrubber's $what, isn't a field of ${base.type} or a class it extends")
        if (AccessFlags.STATIC.isSet(declared.accessFlags)) refuse("$field, the scrubber's $what, is static")
        if (!reachable(declared.accessFlags, declared.definingClass)) refuse("$field, the scrubber's $what, isn't for the scrubber to read")
        return field
    }
    fun onlyField(type: String, what: String): String {
        val fields = chain.flatMap { owner -> owner.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == type } }
        val field = fields.singleOrNull()
            ?: refuse("${base.type} and the classes it extends hold ${fields.size} field(s) of $type for the scrubber's $what, expected one")
        return usable("${field.definingClass}->${field.name}:${field.type}", what)
    }
    val first = returns.method.implementation!!.registerCount - HAND_OVER_PARAMETERS
    fun unchanged(at: Int, register: Int) = returns.method.writersReaching(at, register) == listOf(-1)
    // 589's Android 9 build (`LX/09aJ;->A03`) copies a parameter past v15 into a low register to store it.
    fun holds(at: Int, value: Int, register: Int): Boolean {
        if (value == register) return unchanged(at, register)
        val writers = returns.method.writersReaching(at, value)
        return writers.isNotEmpty() && writers.all { writer ->
            writer >= 0 && registryCode[writer].opcode in OBJECT_MOVES &&
                (registryCode[writer] as TwoRegisterInstruction).registerB == register && unchanged(writer, register)
        }
    }
    fun stored(argument: Int, what: String): String {
        val register = first + argument
        val fields = registryCode.indices.filter { at ->
            registryCode[at].opcode == Opcode.IPUT_OBJECT && holds(at, (registryCode[at] as TwoRegisterInstruction).registerA, register)
        }.mapNotNull { registryCode[it].reference() }
            .filter { it.substringBefore("->") in owners && it.substringAfter(":") == types[argument] }.distinct()
        val field = fields.singleOrNull()
            ?: refuse("${registryType}->${returns.method.name} stores its $what in ${fields.size} field(s) of the scrubber, expected one")
        return usable(field, what)
    }
    val index = first + HAND_OVER_PARAMETERS - 1
    val boxes = registryCode.indices.filter { at ->
        val field = registryCode[at].reference()
        if (registryCode[at].opcode != Opcode.IPUT_OBJECT || field == null || field.substringBefore("->") !in owners ||
            field.substringAfter(":") != "Ljava/lang/Integer;"
        ) {
            return@filter false
        }
        val result = returns.method.writersReaching(at, (registryCode[at] as TwoRegisterInstruction).registerA).singleOrNull()
        val box = result?.let { registryCode.getOrNull(it - 1) }
        // 589's Android 9 build (`LX/09aJ;->A03`) boxes it with a range call, its index past v15.
        val boxesIndex = when (box) {
            is FiveRegisterInstruction -> box.opcode == Opcode.INVOKE_STATIC && box.registerC == index
            is RegisterRangeInstruction -> box.opcode == Opcode.INVOKE_STATIC_RANGE && box.startRegister == index && box.registerCount == 1
            else -> false
        }
        result != null && registryCode[result].opcode == Opcode.MOVE_RESULT_OBJECT && boxesIndex &&
            box?.reference() == "Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;" && unchanged(result - 1, index)
    }.mapNotNull { registryCode[it].reference() }.distinct()
    val boxed = boxes.singleOrNull()
        ?: refuse("${registryType}->${returns.method.name} stores its reel's index boxed in ${boxes.size} field(s) of the scrubber, expected one")
    return HeldHandOver(
        context = context.toString(),
        lookup = lookup.toString(),
        id = id,
        hideFlag = hideFlag,
        session = onlyField(types[1], "session"),
        reel = stored(2, "reel"),
        host = stored(3, "host"),
        surface = onlyField(types[4], "surface"),
        origin = onlyField(types[5], "player origin"),
        index = usable(boxed, "reel's index"),
    )
}

/** Whether [method] is the extension's [HAND_OVER_HELD_STUB]: static, void, taking one Object. */
internal fun isHandOverHeldStub(method: Method) = method.name == HAND_OVER_HELD_STUB &&
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
    method.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")

/**
 * The helper on the scrubber base for #632: the registry's hand-over of the reel the scrubber it's
 * handed holds, run as the registry runs it on a swipe, on the scrubber's own session, reel, host,
 * surface, origin and index with no key, so the registry takes its default holder, which is the
 * scrubber's own for the call and what it was after. A registry with its hide flag set (589's has none), or a scrubber
 * with no reel, surface or player origin to hand over, is left alone.
 * Ten locals: the registry and its nine arguments' worth in v0 to v8, the old default in v9.
 */
internal fun handOverHeldHelper(base: String, held: HeldHandOver, returns: RegistryReturns, load: ScrubberLoad): MutableMethod {
    val registry = returns.method
    return ImmutableMethod(
        base,
        HAND_OVER_HELD_HELPER,
        listOf(ImmutableMethodParameter("Ljava/lang/Object;", null, null)),
        "V",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(11),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                check-cast p0, $base
                invoke-static { p0 }, ${held.context}
                move-result-object v1
                const v0, ${held.id}
                invoke-static { v1, v0 }, ${held.lookup}
                move-result-object v0
                check-cast v0, ${registry.definingClass}
                ${held.hideFlag?.let { "iget-boolean v2, v0, $it\n                if-nez v2, :hidden" }.orEmpty()}
                iget-object v2, p0, ${held.session}
                iget-object v3, p0, ${held.reel}
                if-eqz v3, :hidden
                iget-object v4, p0, ${held.host}
                iget-object v5, p0, ${held.surface}
                if-eqz v5, :hidden
                iget-object v6, p0, ${held.origin}
                if-eqz v6, :hidden
                const/4 v7, 0x0
                iget-object v8, p0, ${held.index}
                if-eqz v8, :first
                invoke-virtual { v8 }, Ljava/lang/Integer;->intValue()I
                move-result v8
                goto :call
                :first
                const/4 v8, 0x0
                :call
                iget-object v9, v0, ${returns.defaultHolder}
                iget-object p0, p0, ${load.ownHolder}
                iput-object p0, v0, ${returns.defaultHolder}
                invoke-virtual/range { v0 .. v8 }, ${registry.definingClass}->${registry.name}(${registry.parameterTypes.joinToString("")})V
                iput-object v9, v0, ${returns.defaultHolder}
                :hidden
                return-void
            """,
        )
    }
}

/**
 * Adds [handOverHeldHelper] to the scrubber [base] and fills the extension's [HAND_OVER_HELD_STUB]
 * with a call to it.
 */
internal fun fillHandOverHeld(base: String, held: HeldHandOver, returns: RegistryReturns, load: ScrubberLoad) {
    val owner = mutableClassDefBy(base)
    if (owner.methods.none { it.name == HAND_OVER_HELD_HELPER }) owner.methods.add(handOverHeldHelper(base, held, returns, load))
    val stub = mutableClassDefBy(PROGRESS_BAR).methods.singleOrNull(::isHandOverHeldStub)
        ?: refuse("$PROGRESS_BAR has no static void $HAND_OVER_HELD_STUB(Object)")
    stub.addInstructions(0, "invoke-static { p0 }, $base->$HAND_OVER_HELD_HELPER(Ljava/lang/Object;)V")
}

/**
 * First thing in the scrubber's look selector, ahead of the look count: hand the extension the
 * scrubber's time label and the look asked for, and go on with the look it answers, which may be
 * null, a look the selector returns on at once. A views holder that isn't there goes straight on with
 * the look as asked. The range-free moves name the look wherever it sits.
 */
internal fun MutableMethod.asksLook(looks: ScrubberLooks) {
    requireLocals(PATCH, 2)
    addInstructions(
        0,
        """
            move-object/from16 v0, p0
            iget-object v0, v0, ${looks.viewsField}
            if-eqz v0, :facebook
            iget-object v0, v0, ${looks.labelField}
            move-object/from16 v1, p1
            invoke-static { v0, v1 }, $LOOK_FOR
            move-result-object v1
            move-object/from16 p1, v1
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * First thing in the scrubber's minimum length check: while the extension keeps the bar, answer
 * yes, so a short reel gets the passive look (which the hook above turns into the active one)
 * instead of no bar. Otherwise Facebook's own code runs from its first instruction.
 */
internal fun MutableMethod.longEnoughWhileKept() {
    requireLocals(PATCH, 1)
    addInstructions(
        0,
        """
            invoke-static { }, $BARS_EVERY_REEL
            move-result v0
            if-eqz v0, :facebook
            const/4 v0, 0x1
            return v0
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * In the scrubber base's bar info builder, between the info's `new-instance` and its constructor
 * call ([BarInfo.call]): hand the extension the flag saying whether the reel has a bar, and the
 * reel's length, and pass on its answer in the flag's register. Where the builder works the length
 * checks out itself (584), also answer them as the hooks on the checks do elsewhere: scrubbable while
 * the extension gives every reel a bar, and not faded while it keeps short reels from the faded bar.
 * Those two can sit past v15, hence the three-register forms, and a boolean or-ed or and-ed with a
 * boolean stays one for the verifier. The hook has no branch, and nothing jumps between the two
 * instructions. It borrows one low local that nothing reads from there on.
 */
internal fun MutableMethod.hasBarWhileKept(info: BarInfo) {
    val checks = if (info.scrubbable == null || info.faded == null) "" else {
        val v = freeLocalsAt(PATCH, info.call, 1).single()
        """
            invoke-static { }, $BARS_EVERY_REEL
            move-result v$v
            or-int v${info.scrubbable}, v${info.scrubbable}, v$v
            invoke-static { }, $NO_FADED_BAR
            move-result v$v
            xor-int/lit8 v$v, v$v, 0x1
            and-int v${info.faded}, v${info.faded}, v$v
        """
    }
    addInstructions(
        info.call,
        """
            invoke-static { v${info.flag}, v${info.length} }, $HAS_BAR
            move-result v${info.flag}
        """ + checks,
    )
}

internal fun MutableMethod.updateKeptBar(progress: ProgressUpdate, looks: ScrubberLooks) {
    val dragAt = dragCheck(this, progress)
    refreshesTimeWithBar(progress, looks)
    looksAgainFirst(looks, dragAt)
    sampleAfterSeek(progress)
}

/**
 * On the second Search reel the readiness check can stay false until the next loop even as
 * getPosition advances. Keep the scroll and look guards. After a release, let two advancing
 * samples reach the normal duration check. An unchanged position still takes the player test.
 */
private fun MutableMethod.sampleAfterSeek(progress: ProgressUpdate) {
    val body = progress.body
    val code = body.code()
    val owner = progress.base.type
    val self = body.localRegisterCount()
    val move = code.indexOfFirst { it.reference() == SET_PROGRESS }
    val read = (2 until move).singleOrNull { i ->
        val call = code[i] as? FiveRegisterInstruction ?: return@singleOrNull false
        val method = (call as? ReferenceInstruction)?.reference as? MethodReference ?: return@singleOrNull false
        call.opcode == Opcode.INVOKE_STATIC && call.registerCount == 1 && call.registerC == self &&
            method.definingClass == owner && method.returnType == "I" && method.parameterTypes.singleOrNull()?.toString() == owner &&
            code[i + 1].opcode == Opcode.MOVE_RESULT
    } ?: refuse("$owner progress update has no unique playback position")
    // The Android 9 builds inline the player test. Both forms follow the scroll flag and
    // start immediately after its jump over the entire update.
    val scroll = (1 until read).singleOrNull { i ->
        code[i].opcode == Opcode.IF_NEZ && code[i - 1].opcode == Opcode.IGET_BOOLEAN &&
            (code[i] as OneRegisterInstruction).registerA == (code[i - 1] as TwoRegisterInstruction).registerA &&
            (branchTarget(code, i) ?: -1) > move
    } ?: refuse("$owner progress update has no unique scroll guard")
    val at = scroll + 1
    val pos = (code[read + 1] as OneRegisterInstruction).registerA
    if (self > 15 || pos >= self || pos in RegisterLiveness.of(body).liveInto(at)) {
        refuse("$owner has no reusable register for the released bar's position")
    }
    val flag = body.freeLocalsAt(PATCH, at, 1, targets = listOf(read + 2)).single()
    addInstructions(
        at,
        """
            invoke-static { p0 }, $PROGRESS_BAR->checkReleasedBar(Ljava/lang/Object;)Z
            move-result v$flag
            if-eqz v$flag, :player
            invoke-static { p0 }, ${code[read].reference()}
            move-result v$pos
            invoke-static { v$pos }, $PROGRESS_BAR->movingAfterRelease(I)Z
            move-result v$flag
            if-nez v$flag, :sampled
        """,
        ExternalLabel("player", getInstruction(at)),
        ExternalLabel("sampled", getInstruction(read + 2)),
    )
}

/**
 * In the scrubber's progress update, in front of its [dragCheck], so only once Facebook has moved
 * the bar: read the time label and the bar off the scrubber the update takes, and when the extension
 * asks for the time, have Facebook's own writer refresh it, then go on to the drag check as always.
 * The extension also puts back a label Facebook left hidden (#73), which is why it gets the bar. A
 * views holder that isn't there yet goes straight on. The hook borrows two low locals that nothing
 * reads from there on.
 */
internal fun MutableMethod.refreshesTimeWithBar(progress: ProgressUpdate, looks: ScrubberLooks) {
    val at = dragCheck(this, progress)
    val (v, bar) = freeLocalsAt(PATCH, at, 2)
    val base = progress.base.type
    addInstructions(
        at,
        """
            move-object/from16 v$v, p0
            iget-object v$v, v$v, ${looks.viewsField}
            if-eqz v$v, :facebook
            iget-object v$bar, v$v, ${looks.barField}
            iget-object v$v, v$v, ${looks.labelField}
            invoke-static { v$v, v$bar }, $REFRESHES_TIME
            move-result v$v
            if-eqz v$v, :facebook
            invoke-static/range { p0 .. p0 }, $base->${progress.writeTime.name}($base)V
        """,
        ExternalLabel("facebook", getInstruction(at)),
    )
}

/**
 * In the scrubber's progress update, at [at], the index the time refresh took ([refreshesTimeWithBar]
 * goes in first): on a scrubber of [looks]' class, hand the extension the time label, and when it
 * answers yes, run the scrubber's passive look, which the hook in it turns into the active one while
 * the bar is kept. Facebook asks for a look only on a touch or a change of look, so a switch flipped
 * with Reels open left the bar in the look it had: Facebook's thin line after turning it on, or full
 * size with its time stopped after turning it off. A scrubber of another class or a views holder that
 * isn't there yet goes straight on to the refresh. The hook borrows two low locals that nothing reads
 * from there on.
 */
internal fun MutableMethod.looksAgainFirst(looks: ScrubberLooks, at: Int) {
    if (AccessFlags.PRIVATE.isSet(looks.passive.accessFlags) || AccessFlags.STATIC.isSet(looks.passive.accessFlags)) {
        refuse("${looks.type}->${looks.passive.name} is private or static, so the progress update can't run it")
    }
    val (v, flag) = freeLocalsAt(PATCH, at, 2)
    addInstructions(
        at,
        """
            move-object/from16 v$v, p0
            instance-of v$flag, v$v, ${looks.type}
            if-eqz v$flag, :facebook
            iget-object v$flag, v$v, ${looks.viewsField}
            if-eqz v$flag, :facebook
            iget-object v$flag, v$flag, ${looks.labelField}
            invoke-static { v$flag }, $LOOKS_AGAIN
            move-result v$flag
            if-eqz v$flag, :facebook
            check-cast v$v, ${looks.type}
            invoke-virtual { v$v }, ${looks.type}->${looks.passive.name}()V
        """,
        ExternalLabel("facebook", getInstruction(at)),
    )
}

/**
 * First thing in the wait before the scrubber's next progress update: while the extension keeps
 * the bar, answer the extension's [BAR_WAIT_MS], so the bar moves in pixel-sized steps instead of
 * Facebook's 100 ms ones, at most 30 times a second (#364). Otherwise Facebook's own code runs from
 * its first instruction.
 */
internal fun MutableMethod.smoothWhileKept() {
    requireLocals(PATCH, 2)
    addInstructions(
        0,
        """
            invoke-static { }, $SMOOTHS_BAR
            move-result v0
            if-eqz v0, :facebook
            invoke-static { }, $BAR_WAIT_MS
            move-result-wide v0
            return-wide v0
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * The helper the patch adds to the scrubber's render class, handed the viewer's video data, the
 * player registry and the reel's video id. It answers the viewer's data when there is some.
 * Otherwise, while the extension says so ([BORROWS_VIDEO]), it walks the registry's sessions the way
 * Facebook's own look through every player does and answers the video data of the first session for
 * the same video that has some, or null when none has. Three locals and the three arguments.
 */
internal fun reelVideoHelper(read: ReelVideoRead): MutableMethod = ImmutableMethod(
    read.method.definingClass,
    REEL_VIDEO_HELPER,
    listOf(read.dataType, read.registryType, "Ljava/lang/String;").map { ImmutableMethodParameter(it, null, null) },
    read.dataType,
    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(6),
).toMutable().apply {
    addInstructions(
        0,
        """
            if-nez p0, :own
            invoke-static { p2 }, $BORROWS_VIDEO
            move-result v0
            if-eqz v0, :own
            invoke-virtual { p1 }, ${read.sessions}
            move-result-object v0
            invoke-interface { v0 }, Ljava/util/Collection;->iterator()Ljava/util/Iterator;
            move-result-object v0
            :next
            invoke-interface { v0 }, Ljava/util/Iterator;->hasNext()Z
            move-result v1
            if-eqz v1, :own
            invoke-interface { v0 }, Ljava/util/Iterator;->next()Ljava/lang/Object;
            move-result-object v1
            check-cast v1, $MAP_ENTRY
            invoke-interface { v1 }, $MAP_ENTRY->getKey()Ljava/lang/Object;
            move-result-object v2
            check-cast v2, ${read.keyClass}
            iget-object v2, v2, ${read.keyVideo}
            invoke-virtual { p2, v2 }, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
            move-result v2
            if-eqz v2, :next
            invoke-interface { v1 }, $MAP_ENTRY->getValue()Ljava/lang/Object;
            move-result-object v1
            check-cast v1, ${read.sessionClass}
            iget-object v1, v1, ${read.videoData}
            if-eqz v1, :next
            invoke-static { v1 }, $LENT
            return-object v1
            :own
            return-object p0
        """,
    )
}

/**
 * The helper the patch adds to the scrubber's render class, handed the bar the render is about to
 * return. It asks the extension ([SCRUBBER_KEY]) about the bar's video data and, when that was lent
 * by [reelVideoHelper], gives the bar that key through Litho's own `setKey`. One local and the bar.
 */
internal fun reelKeyHelper(read: ReelVideoRead, bar: ReelBarReturn): MutableMethod = ImmutableMethod(
    read.method.definingClass,
    REEL_KEY_HELPER,
    listOf(ImmutableMethodParameter(bar.barClass, null, null)),
    "V",
    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(2),
).toMutable().apply {
    addInstructions(
        0,
        """
            iget-object v0, p0, ${bar.barData}
            invoke-static { v0 }, $SCRUBBER_KEY
            move-result-object v0
            if-eqz v0, :usual
            invoke-virtual { p0, v0 }, ${bar.component}->$SET_KEY
            :usual
            return-void
        """,
    )
}

/**
 * The first Search reel can lose its scrubber when the window unmounts it and the viewer no
 * longer has a player to rebuild it from. Change only the local flag before the scrubber
 * constructor. Through 589 the account sits past the call's reach and goes through the register the
 * next constant overwrites. 591 tests the flag straight after reading it, and keeps the account low.
 */
private fun restoreScrubberHost(scrubber: String) {
    fun missing() = patchLog.warning(
        "$PATCH: no unique PiP check around the Reels scrubber, so the first reel opened from Search can lose its progress bar",
    )
    val flags = classDefByStrings(VIEWER_CONTAINER, StringComparisonType.EQUALS)
        .flatMap { methodsHolding(it, VIEWER_CONTAINER) }
        .flatMap { it.implementation!!.instructions.filter { op -> op.opcode == Opcode.SPUT_BOOLEAN } }
        .mapNotNull { it.reference() }.toSet()
    val key = "swipe_right_nux_key"
    val parent = classDefByStrings(key, StringComparisonType.EQUALS).flatMap { methodsHolding(it, key) }
        .singleOrNull { method ->
            method.name == "render" && method.implementation!!.instructions.any {
                it.opcode == Opcode.NEW_INSTANCE && it.reference() == scrubber
            }
        } ?: return missing()
    val code = parent.implementation!!.instructions.toList()
    val at = code.indices.singleOrNull { i ->
        code[i].opcode == Opcode.SGET_BOOLEAN && code[i].reference() in flags &&
            code.drop(i + 1).take(2).map { it.opcode }.let { it.firstOrNull() == Opcode.IF_NEZ || it == listOf(Opcode.CONST_HIGH16, Opcode.IF_NEZ) }
    } ?: return missing()
    val flag = (code[at] as OneRegisterInstruction).registerA
    val scratch = if (code[at + 1].opcode == Opcode.CONST_HIGH16) (code[at + 1] as OneRegisterInstruction).registerA else null
    val test = if (scratch == null) at + 1 else at + 2
    if (flag > 15 || (scratch != null && scratch > 15) || flag == scratch ||
        (code[test] as OneRegisterInstruction).registerA != flag) return missing()
    val end = branchTarget(code, test) ?: return missing()
    if ((test + 1 until end).none { code[it].reference()?.startsWith("$scrubber-><init>(") == true }) return missing()
    val account = (0 until at - 1).mapNotNull { i ->
        if (code[i].opcode != Opcode.IGET_OBJECT) return@mapNotNull null
        val field = (code[i] as ReferenceInstruction).reference as FieldReference
        if (field.definingClass != parent.definingClass || field.type != "Lcom/facebook/auth/usersession/FbUserSession;") return@mapNotNull null
        val read = (code[i] as TwoRegisterInstruction).registerA
        if (scratch == null) return@mapNotNull read.takeIf { it <= 15 && it != flag && parent.writersReaching(at, it).singleOrNull() == i }
        if (code[i + 1].opcode != Opcode.MOVE_OBJECT_FROM16) return@mapNotNull null
        val copy = code[i + 1] as TwoRegisterInstruction
        copy.registerA.takeIf { copy.registerB == read && parent.writersReaching(at, it).singleOrNull() == i + 1 }
    }.singleOrNull() ?: return missing()
    val hook = mutableListOf<String>()
    if (scratch != null) hook += "move-object/from16 v$scratch, v$account"
    hook += "invoke-static { v$flag, v${scratch ?: account} }, $PROGRESS_BAR->suppressForWindow(ZLjava/lang/Object;)Z"
    hook += "move-result v$flag"
    mutableClassDefBy(parent.definingClass).methods.single { it.sameAs(parent) }.addInstructions(at + 1, hook.joinToString("\n"))
}

private const val CACHED_UPLOAD_ID = "$BASE_MODEL_WITH_TREE->getCachedString(I)Ljava/lang/String;"

/** The render reads the attachment's media ID when the Reels registry's usual video ID is missing.
 * 589 and Android 9 put the last read alone in a static getter. Both paths must feed the same
 * session-key register as the normal ID. Only the missing-ID hook calls the new helper. */
private fun fillUploadVideoId(read: ReelVideoRead) {
    val render = read.method
    val code = render.code()
    val flow = ControlFlow.of(render)
    fun changed(): Nothing = refuse("${render.definingClass} no longer reads the upload's media ID in its scrubber fallback")
    fun call(at: Int) = (code.getOrNull(at) as? ReferenceInstruction)?.reference as? MethodReference ?: changed()
    fun tests(at: Int, op: Opcode, reg: Int) = code[at].opcode == op && (code[at] as OneRegisterInstruction).registerA == reg
    val mediaAt = code.indices.singleOrNull { code[it].reference()?.startsWith("$GRAPHQL_STORY_ATTACHMENT->") == true &&
        code[it].reference()?.endsWith("()$GRAPHQL_MEDIA") == true } ?: changed()
    val story = call(mediaAt - 6)
    val attachment = call(mediaAt - 3)
    val media = call(mediaAt)
    val model = story.definingClass
    val id = mediaAt + 3
    val direct = code[id].opcode == Opcode.CONST_16
    val result = id + if (direct) 2 else 1
    val test = flow.normal[result + 1].singleOrNull() ?: changed()
    val first = mediaAt - 7
    val unit = (code[first] as? OneRegisterInstruction)?.registerA ?: changed()
    if (code[test - 2].opcode != Opcode.INVOKE_STATIC || call(test - 2).parameterTypes.map(CharSequence::toString) != listOf(model) ||
        (code[test - 2] as FiveRegisterInstruction).registerC != unit || first !in flow.normal[test - 4] ||
        !tests(test - 1, Opcode.MOVE_RESULT_OBJECT, read.video) || !tests(test, Opcode.IF_NEZ, read.video) ||
        !tests(result, Opcode.MOVE_RESULT_OBJECT, read.video) || result !in render.writersReaching(read.at, read.video) ||
        story.parameterTypes.isNotEmpty() || attachment.parameterTypes.map(CharSequence::toString) != listOf(story.returnType) ||
        attachment.returnType != GRAPHQL_STORY_ATTACHMENT
    ) changed()
    var source = unit
    for ((offset, op) in listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_STATIC, Opcode.INVOKE_VIRTUAL).withIndex()) {
        val at = first + 3 * offset
        if (!tests(at, Opcode.IF_EQZ, source) || test + 1 !in flow.normal[at] || code[at + 1].opcode != op ||
            (code[at + 1] as FiveRegisterInstruction).registerC != source || code[at + 2].opcode != Opcode.MOVE_RESULT_OBJECT
        ) changed()
        source = (code[at + 2] as OneRegisterInstruction).registerA
    }
    if (!tests(id - 1, Opcode.IF_EQZ, source) || test + 1 !in flow.normal[id - 1]) changed()
    val getter = if (direct) code.subList(id, result) else {
        val wrapper = call(id)
        if (code[id].opcode != Opcode.INVOKE_STATIC || (code[id] as FiveRegisterInstruction).registerC != source ||
            wrapper.parameterTypes.map(CharSequence::toString) != listOf(BASE_MODEL_WITH_TREE)) changed()
        val body = classDefByOrNull(wrapper.definingClass)?.methods?.singleOrNull {
            it.name == wrapper.name && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Ljava/lang/String;" &&
                it.parameterTypes.map(CharSequence::toString) == listOf(BASE_MODEL_WITH_TREE)
        } ?: changed()
        source = body.implementation!!.registerCount - 1
        body.code().also { if (it.size != 4 || it[2].opcode != Opcode.MOVE_RESULT_OBJECT || it[3].opcode != Opcode.RETURN_OBJECT ||
            (it[2] as OneRegisterInstruction).registerA != (it[3] as OneRegisterInstruction).registerA) changed() }
    }
    if ((getter[0] as? NarrowLiteralInstruction)?.narrowLiteral != 3355 || getter[1].opcode != Opcode.INVOKE_VIRTUAL ||
        getter[1].reference() != CACHED_UPLOAD_ID || (getter[1] as FiveRegisterInstruction).registerC != source ||
        (getter[1] as FiveRegisterInstruction).registerD != (getter[0] as OneRegisterInstruction).registerA
    ) changed()

    val helper = ImmutableMethod(
        render.definingClass, "hushfacebookUploadVideoId", listOf(ImmutableMethodParameter("Ljava/lang/Object;", null, null)),
        "Ljava/lang/String;", AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(2),
    ).toMutable()
    helper.addInstructions(0, """
        instance-of v0, p0, $model
        if-eqz v0, :missing
        check-cast p0, $model
        invoke-interface { p0 }, $story
        move-result-object p0
        if-eqz p0, :missing
        invoke-static { p0 }, $attachment
        move-result-object p0
        if-eqz p0, :missing
        invoke-virtual { p0 }, $media
        move-result-object p0
        if-eqz p0, :missing
        const/16 v0, 3355
        invoke-virtual { p0, v0 }, $CACHED_UPLOAD_ID
        move-result-object p0
        return-object p0
        :missing
        const/4 p0, 0x0
        return-object p0
    """)
    mutableClassDefBy(render.definingClass).methods.add(helper)
    val stub = mutableClassDefBy(PROGRESS_BAR).methods.singleOrNull {
        it.name == "uploadVideoId" && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;") && it.returnType == "Ljava/lang/String;"
    } ?: refuse("$PROGRESS_BAR has no static String uploadVideoId(Object)")
    stub.addInstructions(0, """
        invoke-static { p0 }, ${render.definingClass}->${helper.name}(Ljava/lang/Object;)Ljava/lang/String;
        move-result-object p0
        return-object p0
    """)
}

/**
 * Adds [reelVideoHelper] and [reelKeyHelper] to the scrubber's render class. In the render, right
 * after its read of the viewer's video data ([reelVideoRead]), hands that read's result to the first
 * and keeps its answer, so while the bar is kept and the viewer's player has no video data yet, the
 * render draws the bar with another player's data for the same reel. Nothing jumps between the read
 * and its test. Before the render returns the bar it made ([reelBarReturn]), hands the bar to the
 * second, so a bar drawn on lent data is keyed apart from the one the viewer's own data makes next.
 * With [redraw], the render also tells the extension whether it had data to draw ([reportsScrubberDraw]).
 * The last change in the render is made first, so each lands where the stock code was read.
 */
internal fun borrowsReelVideo(read: ReelVideoRead, bar: ReelBarReturn, redraw: ScrubberRedraw?) {
    fillUploadVideoId(read)
    restoreScrubberHost(read.method.definingClass)
    val owner = mutableClassDefBy(read.method.definingClass)
    if (owner.methods.none { it.name == REEL_VIDEO_HELPER }) owner.methods.add(reelVideoHelper(read))
    if (owner.methods.none { it.name == REEL_KEY_HELPER }) owner.methods.add(reelKeyHelper(read, bar))
    val defer = firstReelDefer(read)
    if (defer != null && (defer.at <= read.at + 1 || defer.at >= bar.at)) {
        refuse("${read.method.definingClass}->${read.method.name} stores \"$REELS_VIEW_STATE_POSITION\" outside read..return")
    }
    if (redraw != null && (redraw.at <= read.at + 1 || redraw.at >= bar.at || redraw.at == defer?.at)) {
        refuse("${read.method.definingClass}->${read.method.name} makes its redraw count outside read..return")
    }
    val render = owner.methods.single { it.sameAs(read.method) }
    render.addInstructions(bar.at, "invoke-static/range { v${bar.register} .. v${bar.register} }, ${bar.helper(read)}")
    val reports = redraw?.takeIf { fillDrawCount(it) }
    if (redraw != null && reports == null) {
        patchLog.warning(
            "$PATCH: $REEL_BAR_REDRAW has no $DRAW_COUNT_STUB and $SET_DRAW_COUNT_STUB, so a reel that first shows " +
                "without its progress bar isn't drawn again with one",
        )
    }
    val between = listOfNotNull(
        defer?.let {
            it.at to {
                render.addInstructions(
                    it.at,
                    """
                        invoke-static { v${it.register} }, $DEFER_FIRST_REEL_BAR
                        move-result v${it.register}
                    """,
                )
            }
        },
        reports?.let { it.at to { render.reportsScrubberDraw(it) } },
    )
    between.sortedByDescending { it.first }.forEach { (_, change) -> change() }
    // 590: the registry's register holds a number by the read, so the registry is got again first.
    val registry = read.registryGetter?.let { getter ->
        """
            invoke-static { }, $getter
            move-result-object v${read.registry}
        """
    }.orEmpty()
    render.addInstructions(
        read.at + 1,
        registry + """
            invoke-static { v${read.own}, v${read.registry}, v${read.video} }, ${read.helper}
            move-result-object v${read.own}
        """,
    )
}

/**
 * First thing in the scrubber's short reel check: while the extension keeps the bar, answer no, so
 * a short reel isn't given the look that fades its bar out. Otherwise Facebook's own code runs from
 * its first instruction.
 */
internal fun MutableMethod.notShortWhileKept() {
    requireLocals(PATCH, 1)
    addInstructions(
        0,
        """
            invoke-static { }, $NO_FADED_BAR
            move-result v0
            if-eqz v0, :facebook
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * In the look selector, in front of its skip of a look the bar already has: read the look Facebook
 * parked, and when the extension says the look asked for takes its place, go on past the skip, so
 * Facebook parks this look in its stead (or applies it again). Otherwise the skip runs as before.
 * One low local that nothing reads there carries the parked look and then the answer.
 */
internal fun MutableMethod.replacesParkedLook(skip: SameLookSkip) {
    val free = freeLocalsAt(PATCH, skip.branch, 1).single()
    val look = implementation!!.registerCount - 1
    if (look > 15 || skip.flow > 15) refuse("$definingClass->$name keeps its look or its state flow past v15")
    countParkedWrite(skip, look)
    addInstructions(
        skip.branch,
        """
            invoke-interface { v${skip.flow} }, ${skip.read}
            move-result-object v$free
            check-cast v$free, ${skip.state}
            iget-object v$free, v$free, ${skip.parked}
            invoke-static { v$look, v$free }, $REPLACES_PARKED
            move-result v$free
            if-nez v$free, :replaces
        """,
        ExternalLabel("replaces", getInstruction(skip.branch + 1)),
    )
}

/**
 * The selector can return before parking anything. At the tail that parks its parameter as
 * the state's second Integer, a failed compare-and-set retries from getValue. On success the
 * old state and the result register are dead before the return. Use them to read both old looks.
 */
private fun MutableMethod.countParkedWrite(skip: SameLookSkip, look: Int) {
    val code = implementation!!.instructions.toList()
    val flow = ControlFlow.of(this)
    val bad = "$definingClass->$name no longer parks the requested look with a final state swap"
    val swap = code.lastIndex - 3
    val cas = code.getOrNull(swap) as? FiveRegisterInstruction ?: refuse(bad)
    val call = (cas as? ReferenceInstruction)?.reference as? MethodReference ?: refuse(bad)
    val make = code.getOrNull(swap - 2) as? RegisterRangeInstruction ?: refuse(bad)
    val factory = (make as? ReferenceInstruction)?.reference as? MethodReference ?: refuse(bad)
    val move = code.getOrNull(swap - 3) as? TwoRegisterInstruction ?: refuse(bad)
    val parameters = factory.parameterTypes.map(CharSequence::toString)
    val retry = flow.normal[swap + 2].singleOrNull { it != swap + 3 } ?: refuse(bad)
    val old = cas.registerD
    val result = (code[swap + 1] as? OneRegisterInstruction)?.registerA ?: refuse(bad)
    if (move.opcode != Opcode.MOVE_OBJECT || move.registerB != look || make.opcode != Opcode.INVOKE_STATIC_RANGE ||
        factory.definingClass != skip.state || factory.returnType != skip.state || parameters.count { it == "Ljava/lang/Integer;" } != 2 ||
        parameters.any { it == "J" || it == "D" } || move.registerA != make.startRegister + parameters.lastIndexOf("Ljava/lang/Integer;") ||
        code[swap - 1].opcode != Opcode.MOVE_RESULT_OBJECT || (code[swap - 1] as OneRegisterInstruction).registerA != cas.registerE ||
        cas.opcode != Opcode.INVOKE_INTERFACE || cas.registerCount != 3 || call.returnType != "Z" ||
        call.parameterTypes.map(CharSequence::toString) != listOf("Ljava/lang/Object;", "Ljava/lang/Object;") ||
        code[swap + 1].opcode != Opcode.MOVE_RESULT || code[swap + 2].opcode != Opcode.IF_EQZ ||
        (code[swap + 2] as OneRegisterInstruction).registerA != result || code.last().opcode != Opcode.RETURN_VOID ||
        retry >= swap - 3 || code[retry].opcode != Opcode.INVOKE_INTERFACE || code[retry].reference() != skip.read ||
        (code[retry] as FiveRegisterInstruction).registerC != cas.registerC || code[retry + 1].opcode != Opcode.MOVE_RESULT_OBJECT ||
        (code[retry + 1] as OneRegisterInstruction).registerA != old || result > 15 || setOf(old, result, look).size != 3 ||
        code.indices.any { it != swap + 2 && code.lastIndex in flow.normal[it] }
    ) refuse(bad)
    addInstructions(
        code.lastIndex,
        """
            check-cast v$old, ${skip.state}
            iget-object v$result, v$old, ${skip.current}
            iget-object v$old, v$old, ${skip.parked}
            invoke-static { v$result, v$look, v$old }, $PARKED_WRITTEN
        """,
    )
}

/** First thing in the scrubber's look selector: hand the look to the extension, which only counts it. */
internal fun MutableMethod.countsLook() {
    // The range form names any register, so p1 past v15 is fine.
    addInstructions(0, "invoke-static/range { p1 .. p1 }, $COUNTS_LOOK")
}

/**
 * Once the status holder's constructor is done with the starting status ([StatusHolder.started]):
 * while the extension keeps the bar, store VISIBLE over it, so a reel's footer starts in its lifted
 * layout. The constructor has no branch, so nothing jumps past the code.
 */
internal fun MutableMethod.startsLifted(holder: StatusHolder, status: SeekBarStatus) {
    val at = holder.started
    val self = (getInstruction(holder.initialStore) as TwoRegisterInstruction).registerB
    val free = freeLocalsAt(PATCH, at, 1).single()
    if (self > 15) refuse("$definingClass->$name keeps itself past v15")
    addInstructions(
        at,
        """
            invoke-static { }, $LIFTS_FOOTER
            move-result v$free
            if-eqz v$free, :facebook
            sget-object v$free, ${status.visible}
            iput-object v$free, v$self, ${holder.field}
        """,
        ExternalLabel("facebook", getInstruction(at)),
    )
}

/**
 * Right after the status holder's update stores a new status: when that's HIDDEN and the extension
 * keeps the bar, store VISIBLE instead, which the update then hands on as it would HIDDEN, and
 * return if VISIBLE was already the status. The instruction after the store isn't a branch target
 * on 582, and the code borrows one local nothing reads from there on that isn't the old status.
 */
internal fun MutableMethod.staysLifted(holder: StatusHolder, status: SeekBarStatus) {
    val at = holder.store + 1
    val free = freeAfterStatusStore(holder)
    addInstructions(
        at,
        """
            sget-object v$free, ${status.hidden}
            if-ne v${holder.new}, v$free, :facebook
            invoke-static { }, $LIFTS_FOOTER
            move-result v$free
            if-eqz v$free, :facebook
            sget-object v${holder.new}, ${status.visible}
            iput-object v${holder.new}, v${holder.self}, ${holder.field}
            if-ne v${holder.old}, v${holder.new}, :facebook
            return-void
        """,
        ExternalLabel("facebook", getInstruction(at)),
    )
}

/**
 * Right after the status holder's update stores a new status: when a press of the bar takes a footer
 * from VISIBLE to DRAGGING and the extension keeps the overlay, put VISIBLE back and return, so the
 * caption stays lifted and the name and buttons don't drop about 35 dp for the press. A footer not at
 * VISIBLE isn't lifted to begin with, so its press stays Facebook's, or the press would raise it.
 */
internal fun MutableMethod.staysLiftedOnPress(holder: StatusHolder, status: SeekBarStatus) {
    val at = holder.store + 1
    val free = freeAfterStatusStore(holder)
    addInstructions(
        at,
        """
            sget-object v$free, ${status.dragging}
            if-ne v${holder.new}, v$free, :facebook
            sget-object v$free, ${status.visible}
            if-ne v${holder.old}, v$free, :facebook
            invoke-static { }, $KEEPS_OVERLAY
            move-result v$free
            if-eqz v$free, :facebook
            sget-object v${holder.new}, ${status.visible}
            iput-object v${holder.new}, v${holder.self}, ${holder.field}
            return-void
        """,
        ExternalLabel("facebook", getInstruction(at)),
    )
}

/** A local the code right after the status store can borrow, one nothing reads from there on that isn't the status or the holder. */
private fun MutableMethod.freeAfterStatusStore(holder: StatusHolder): Int {
    val registers = listOf(holder.new, holder.old, holder.self)
    // The old status is dead past the store on 582, so liveness alone could hand it out.
    val live = liveAcrossInjection(holder.store + 1)
    val free = (0 until minOf(localRegisterCount(), 16)).firstOrNull { it !in live && it !in registers }
        ?: refuse("$definingClass->$name has no local free after its status store besides $registers")
    if (registers.any { it > 15 }) refuse("$definingClass->$name keeps the status past v15: $registers")
    return free
}

/**
 * Once the status holder's constructor is done with the starting status, in front of [startsLifted]
 * (which goes in first at the same index): hand the extension the holder, so it can lift the footer
 * of the reel on screen when the switch goes on with Reels open.
 */
internal fun MutableMethod.reportsFooter(holder: StatusHolder) {
    val self = (getInstruction(holder.initialStore) as TwoRegisterInstruction).registerB
    if (self > 15) refuse("$definingClass->$name keeps itself past v15")
    addInstructions(holder.started, "invoke-static { v$self }, $FOOTER_MADE")
}

/**
 * Refuses unless [owner], the status holder's class, and its update can be reached from the
 * extension's package, and the update takes one object, the player event, so a call with none can
 * be told apart.
 */
internal fun checkFooterLift(owner: ClassDef, holder: StatusHolder) {
    if (!AccessFlags.PUBLIC.isSet(owner.accessFlags)) refuse("${holder.type}, the footer's status holder, isn't public")
    val update = holder.update
    if (!AccessFlags.PUBLIC.isSet(update.accessFlags)) refuse("${holder.type}->${update.name} isn't public")
    val parameters = update.parameterTypes.map(CharSequence::toString)
    if (parameters.size != 1 || !(parameters[0].startsWith("L") || parameters[0].startsWith("["))) {
        refuse("${holder.type}->${update.name} takes $parameters, expected one event object")
    }
}

/**
 * First thing in the status holder's update: when it's handed no event, which only the extension's
 * [FOOTER_LIFT_HELPER] does (Facebook's code returns at once for one), and the extension keeps the
 * bar, take a HIDDEN status to VISIBLE through Facebook's own store, hand-on and event, by jumping
 * to the store with VISIBLE as the new status and the status now as the old one. Where the update
 * keeps `this` in a local (588) the code fills that local first, as the jump passes Facebook's copy.
 * Anything else returns, and an update with an event runs Facebook's code from its first instruction.
 * Refuses if Facebook's code past the store reads any other local, which the jump would leave unset.
 * [staysLifted] goes in first, after the store, so the store keeps its index.
 */
internal fun MutableMethod.liftsWhenAsked(holder: StatusHolder, status: SeekBarStatus) {
    val store = getInstruction(holder.store)
    val put = store as? TwoRegisterInstruction
    if (store.opcode != Opcode.IPUT_OBJECT || (store as ReferenceInstruction).reference.toString() != holder.field ||
        put?.registerA != holder.new || put.registerB != holder.self
    ) {
        refuse("$definingClass->$name has no store of its new status at ${holder.store} any more")
    }
    if (listOf(holder.new, holder.old, holder.self).any { it > 15 }) refuse("$definingClass->$name keeps the status past v15")
    val event = holder.receiver + 1
    val unset = liveAcrossInjection(holder.store) - setOf(holder.new, holder.old, holder.self, holder.receiver, event)
    if (unset.isNotEmpty()) refuse("$definingClass->$name reads $unset past its status store, which a jump there leaves unset")
    val takeSelf = if (holder.self == holder.receiver) "" else "move-object/from16 v${holder.self}, v${holder.receiver}"
    addInstructions(
        0,
        """
            if-nez v$event, :facebook
            invoke-static { }, $LIFTS_FOOTER
            move-result v${holder.new}
            if-eqz v${holder.new}, :stays
            $takeSelf
            iget-object v${holder.old}, v${holder.self}, ${holder.field}
            sget-object v${holder.new}, ${status.hidden}
            if-ne v${holder.old}, v${holder.new}, :stays
            sget-object v${holder.new}, ${status.visible}
            goto :apply
            :stays
            return-void
        """,
        ExternalLabel("facebook", getInstruction(0)),
        ExternalLabel("apply", store),
    )
}

/** Whether [method] is the extension's [LIFT_FOOTER_STUB]: static, boolean, taking one Object. */
internal fun isLiftFooterStub(method: Method) = method.name == LIFT_FOOTER_STUB &&
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Z" &&
    method.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")

/**
 * The helper on the status holder's class: runs the holder's update with no event, which
 * [liftsWhenAsked] turns into the lift, and answers whether the status changed. Two locals and the
 * holder.
 */
internal fun footerLiftHelper(holder: StatusHolder): MutableMethod {
    val event = holder.update.parameterTypes.single().toString()
    return ImmutableMethod(
        holder.type,
        FOOTER_LIFT_HELPER,
        listOf(ImmutableMethodParameter("Ljava/lang/Object;", null, null)),
        "Z",
        AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        null,
        null,
        MutableMethodImplementation(3),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                check-cast p0, ${holder.type}
                iget-object v0, p0, ${holder.field}
                const/4 v1, 0x0
                invoke-virtual { p0, v1 }, ${holder.type}->${holder.update.name}($event)V
                iget-object v1, p0, ${holder.field}
                if-eq v0, v1, :same
                const/4 v0, 0x1
                return v0
                :same
                const/4 v0, 0x0
                return v0
            """,
        )
    }
}

/**
 * Adds [footerLiftHelper] to the status holder's class and fills the extension's [LIFT_FOOTER_STUB]
 * with a call to it. d8 gives the stub no locals of its own, so the answer goes back in p0.
 */
internal fun fillFooterLift(holder: StatusHolder) {
    val owner = mutableClassDefBy(holder.type)
    if (owner.methods.none { it.name == FOOTER_LIFT_HELPER }) owner.methods.add(footerLiftHelper(holder))
    val stub = mutableClassDefBy(PROGRESS_BAR).methods.singleOrNull(::isLiftFooterStub)
        ?: refuse("$PROGRESS_BAR has no static boolean $LIFT_FOOTER_STUB(Object)")
    stub.addInstructions(
        0,
        """
            invoke-static { p0 }, ${holder.type}->$FOOTER_LIFT_HELPER(Ljava/lang/Object;)Z
            move-result p0
            return p0
        """,
    )
}

/**
 * Where a Reels footer column works out the lift it adds under itself (588 `LX/09rv;->A0A` for the
 * caption, `LX/09rk;->A00` for the buttons): [test], an `if-ne` of the footer status in [status]
 * against [SeekBarStatus.visible], jumps on to [zero], a `const/4` of 0 into [lift], no lift. A
 * paused reel's lift comes from [liftCall] at [call], a static call taking the column's context
 * from [env], which moves its answer into [lift] too and jumps back to the instruction after
 * [zero], where the column adds it.
 *
 * The footer builder (588 `LX/09qg;->A1B`, 589 `LX/09Lu;->A18`) lifts the whole footer itself, as
 * its pause caption lift, and that's the lift the S22's caption shows (#649). Its test compares a
 * copy of VISIBLE, and its zero runs on into a `move` and a `sub-float/2addr` that empty [lift]
 * ([builder]). After its paused lift's call come Facebook's own tests of it, which jump onto that
 * `move` to drop the lift or onto the subtraction to keep it. A playing reel's lift fails them.
 */
internal class PlayingLift(
    val type: String,
    val method: Method,
    val test: Int,
    val status: Int,
    val zero: Int,
    val lift: Int,
    val call: Int,
    val liftCall: String,
    val env: Int,
    val builder: Boolean,
)

private val gotos = setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32)

private val objectMoves = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)

private val plainMoves = setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16)

/**
 * Whether [zero], a `const/4` of 0 into [lift], runs on into `move vS, lift` and `sub-float/2addr
 * lift, vS`, with vS one a `const/16` can write.
 */
private fun rezeroes(code: List<Instruction>, zero: Int, lift: Int): Boolean {
    val move = code.getOrNull(zero + 1) ?: return false
    val subtract = code.getOrNull(zero + 2) ?: return false
    if (move.opcode !in plainMoves || subtract.opcode != Opcode.SUB_FLOAT_2ADDR) return false
    val spare = (move as TwoRegisterInstruction).registerA
    subtract as TwoRegisterInstruction
    return spare != lift && spare < 256 && move.registerB == lift && subtract.registerA == lift && subtract.registerB == spare
}

/**
 * A footer builder's tests of its paused lift, from [from] to the `goto` that ends them: code that
 * runs straight on, with no return, throw or switch, whose every jump lands on the `move` or the
 * subtraction after [zero]. Null for anything else.
 */
private fun liftTests(code: List<Instruction>, from: Int, zero: Int): IntRange? {
    val exits = setOf(zero + 1, zero + 2)
    for (at in from until minOf(from + 32, code.size)) {
        val opcode = code[at].opcode
        if (opcode in gotos) return (from..at).takeIf { branchTarget(code, at) in exits }
        if (opcode == Opcode.THROW || opcode == Opcode.PACKED_SWITCH || opcode == Opcode.SPARSE_SWITCH ||
            opcode in returns
        ) return null
        val target = branchTarget(code, at)
        if (target != null && target !in exits) return null
    }
    return null
}

private val returns = setOf(Opcode.RETURN, Opcode.RETURN_VOID, Opcode.RETURN_OBJECT, Opcode.RETURN_WIDE)

/**
 * The footer columns' lifts in [owner] ([PlayingLift]): each load of [SeekBarStatus.visible] that
 * the next instruction or the one after tests the status against in an `if-ne`, jumping ahead to a
 * `const/4` of 0, where the method has one static float call of one object, whose answer is moved
 * into the zero's register and followed by a jump to the instruction after the zero. Nothing may
 * jump onto the test, so the hook in front of it sees every status, and the context the call takes
 * must be the one that reaches the zero, so the hook can hand it the same.
 *
 * The footer builder's test may compare a copy of VISIBLE made right after the load, and its call is
 * followed by [liftTests] instead of the jump back. Its zero sits in no try block, so the calls the
 * hook makes there can't throw into a handler Facebook never reaches from it.
 */
internal fun playingLifts(owner: ClassDef, status: SeekBarStatus): List<PlayingLift> = owner.methods.flatMap { method ->
    val code = method.code()
    if (code.none { it.opcode == Opcode.SGET_OBJECT && it.reference() == status.visible }) return@flatMap emptyList()
    val targets = branchTargets(code)
    code.indices.mapNotNull { at -> playingLift(owner.type, method, code, targets, at, status) }
}

private fun playingLift(
    type: String,
    method: Method,
    code: List<Instruction>,
    targets: Set<Int>,
    at: Int,
    status: SeekBarStatus,
): PlayingLift? {
    val load = code[at]
    if (load.opcode != Opcode.SGET_OBJECT || load.reference() != status.visible) return null
    val visible = (load as OneRegisterInstruction).registerA
    // The footer builder tests a copy (588 `move-object/from16 v2, v25`).
    val copy = code.getOrNull(at + 1)?.takeIf { it.opcode in objectMoves && (it as TwoRegisterInstruction).registerB == visible }
    val compared = (copy as? TwoRegisterInstruction)?.registerA ?: visible
    val test = (at + 1..minOf(at + 2, code.lastIndex)).firstOrNull { code[it].opcode == Opcode.IF_NE } ?: return null
    val between = (at + 1 until test).filter { code[it] !== copy }
    if (between.any { writes(code[it], visible) || writes(code[it], compared) } || test in targets) return null
    val compare = code[test] as TwoRegisterInstruction
    val held = when (compared) {
        compare.registerA -> compare.registerB
        compare.registerB -> compare.registerA
        else -> return null
    }
    if (held == compared || held == visible) return null
    val zero = branchTarget(code, test)?.takeIf { it > test } ?: return null
    val constant = code[zero]
    if (constant.opcode != Opcode.CONST_4 || (constant as NarrowLiteralInstruction).narrowLiteral != 0) return null
    val lift = (constant as OneRegisterInstruction).registerA
    val builder = rezeroes(code, zero, lift)
    val calls = code.indices.filter { call ->
        val reference = (code[call] as? ReferenceInstruction)?.reference as? MethodReference
        val argument = liftArgument(code[call])
        val moved = code.getOrNull(call + 1)
        val back = code.getOrNull(call + 2)
        reference != null && argument != null && reference.returnType == "F" && reference.parameterTypes.size == 1 &&
            reference.parameterTypes[0].startsWith("L") &&
            moved?.opcode == Opcode.MOVE_RESULT && (moved as OneRegisterInstruction).registerA == lift &&
            if (builder) back != null && back.opcode !in gotos && liftTests(code, call + 2, zero) != null
            else back?.opcode in gotos && branchTarget(code, call + 2) == zero + 1
    }
    val call = calls.singleOrNull() ?: return null
    val env = liftArgument(code[call])!!
    if (method.writersReaching(zero, env) != method.writersReaching(call, env)) return null
    if (builder && ControlFlow.of(method).exceptional[zero].isNotEmpty()) return null
    return PlayingLift(type, method, test, held, zero, lift, call, code[call].reference()!!, env, builder)
}

/** The one register a static call of one argument hands on, in either form, or null for anything else. */
private fun liftArgument(instruction: Instruction): Int? = when (instruction.opcode) {
    Opcode.INVOKE_STATIC -> (instruction as FiveRegisterInstruction).takeIf { it.registerCount == 1 }?.registerC
    Opcode.INVOKE_STATIC_RANGE -> (instruction as RegisterRangeInstruction).takeIf { it.registerCount == 1 }?.startRegister
    else -> null
}

/**
 * #649: a Reels footer column asks the extension what to add where it adds no lift. The status goes
 * to [FOOTER_STATUS] ahead of its test against VISIBLE, and the zero becomes the column's paused lift,
 * from Facebook's own call with the same context, handed to [PLAYING_ROOM], whose answer is what the
 * column adds: Facebook's 0 unless the bar is kept and, with the time off, the status was a playing
 * reel's HIDDEN, or with the time on, it was anything but VISIBLE, as a short reel's footer never
 * turns VISIBLE (#646). A dragged bar's DRAGGING gets the lift with the time off too, since a drag
 * shows the time and the footer comes back from one in that layout (#690). The test still lands on the zero's place, and the paused lift's jump back still lands
 * on the add, now after the hook.
 *
 * In the footer builder the `move` and subtraction after the zero would empty the answer, and
 * Facebook's own tests after the paused lift's call drop a playing reel's lift (on the S22 the room
 * went through them and the caption never moved), so the hook zeroes the `move`'s register itself
 * and jumps straight onto the subtraction, the path a kept paused lift takes. The columns' room never
 * moved the S22's caption, and with both asked it still sat where the builder's room alone put it.
 */
internal fun MutableMethod.roomWhilePlaying(site: PlayingLift) {
    val subtract = if (site.builder) getInstruction(site.zero + 2) else null
    val spare = if (site.builder) getInstruction<TwoRegisterInstruction>(site.zero + 1).registerA else 0
    replaceInstruction(site.zero, "invoke-static/range { v${site.env} .. v${site.env} }, ${site.liftCall}")
    val asked = """
            move-result v${site.lift}
            invoke-static/range { v${site.lift} .. v${site.lift} }, $PLAYING_ROOM
            move-result v${site.lift}
        """
    if (subtract == null) {
        addInstructions(site.zero + 1, asked)
    } else {
        val zeroed = if (spare < 16) "const/4 v$spare, 0x0" else "const/16 v$spare, 0x0"
        addInstructions(site.zero + 1, asked + "$zeroed\ngoto :kept\n", ExternalLabel("kept", subtract))
    }
    addInstructions(site.test, "invoke-static/range { v${site.status} .. v${site.status} }, $FOOTER_STATUS")
}

/**
 * First thing in the method that shrinks the bar: while the extension keeps it, call [fullSize]
 * with the same two arguments and return, so the bar is made full size instead. Otherwise
 * Facebook's own code runs from its first instruction.
 */
internal fun MutableMethod.fullSizeInstead(plugin: String, fullSize: Method) {
    requireLocals(PATCH, 1)
    addInstructions(
        0,
        """
            invoke-static { }, $KEEPS_REEL_BAR
            move-result v0
            if-eqz v0, :facebook
            invoke-static { p0, p1 }, $plugin->${fullSize.name}($SEEK_BAR$plugin)V
            return-void
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * The same for a shrink [inlined] into its caller (589): while the bar is kept, the SeekBar is made
 * full size and the caller goes on where the shrink would have, past it. The hook goes where nothing
 * jumps, and the local it borrows is dead on both ways out. With the full size inlined beside it
 * (591) there's no method to call, so the caller goes to that run instead, which ends where the
 * shrink does.
 */
internal fun MutableMethod.fullSizeInstead(inlined: InlinedShrink, plugin: String, fullSize: Method?) {
    if (inlined.fullAt != null) {
        addInstructions(
            inlined.at,
            """
                invoke-static { }, $KEEPS_REEL_BAR
                move-result v${inlined.free}
                if-nez v${inlined.free}, :full
            """,
            ExternalLabel("full", getInstruction(inlined.fullAt)),
        )
        return
    }
    if (fullSize == null) refuse("${inlined.method.definingClass}->${inlined.method.name} shrinks the SeekBar with nothing making it full size")
    addInstructions(
        inlined.at,
        """
            invoke-static { }, $KEEPS_REEL_BAR
            move-result v${inlined.free}
            if-eqz v${inlined.free}, :facebook
            invoke-static { v${inlined.seekBar}, v${inlined.plugin} }, $plugin->${fullSize.name}($SEEK_BAR$plugin)V
            goto :after
        """,
        ExternalLabel("facebook", getInstruction(inlined.at)),
        ExternalLabel("after", getInstruction(inlined.after)),
    )
}

/**
 * The newer player's controls hide: its one [POST_DELAYED] call becomes a call to the extension
 * with the same registers, which posts the hide unless the controls are kept. Nothing else in the
 * method changes, so branches that jump there still land on it. On 586 Redex merged the controls
 * extension's method with fifteen other video extensions' into one that picks the extension by
 * class (`LX/0YE3;->A0J`), and a return at its top stopped every one of them while the switch was
 * on, which left a live video's chat folded away (#447).
 */
internal fun MutableMethod.noHidePostWhileKept(extension: String? = null) {
    val code = implementation!!.instructions.toList()
    val posts = if (extension != null) hidePosts(this, extension)
        else code.indices.filter { (code[it] as? ReferenceInstruction)?.reference?.toString() == POST_DELAYED }
    val index = posts.singleOrNull()
        ?: refuse("$definingClass->$name posts ${posts.size} runnables with a delay, expected the one controls hide")
    val post = code[index]
    val call = when (post.opcode) {
        Opcode.INVOKE_VIRTUAL -> (post as FiveRegisterInstruction).let {
            "invoke-static { v${it.registerC}, v${it.registerD}, v${it.registerE}, v${it.registerF} }, $POSTS_CONTROLS_HIDE"
        }
        Opcode.INVOKE_VIRTUAL_RANGE -> (post as RegisterRangeInstruction).let {
            "invoke-static/range { v${it.startRegister} .. v${it.startRegister + it.registerCount - 1} }, $POSTS_CONTROLS_HIDE"
        }
        else -> refuse("$definingClass->$name posts the controls hide with ${post.opcode}, expected an invoke-virtual")
    }
    replaceInstruction(index, call)
}

/**
 * First thing in the fade timer: while the extension keeps the controls, return without setting
 * a timer. Otherwise Facebook's own code runs from its first instruction.
 */
internal fun MutableMethod.noTimerWhileKept() {
    requireLocals(PATCH, 1)
    addInstructions(
        0,
        """
            invoke-static { }, $KEEPS_CONTROLS
            move-result v0
            if-eqz v0, :facebook
            return-void
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * The scrubber's own SeekBar class (582 `LX/9A0;`): the type the scrubber [base] checks the bar
 * against with an `instance-of` straight after reading it from [barField]. The bar is inflated from
 * a layout, so this is where the code names it. Refuses unless that's exactly one type.
 */
internal fun scrubberSeekBar(base: ClassDef, barField: String): String {
    val types = base.methods.flatMap { method ->
        val code = method.code()
        code.indices.mapNotNull { at ->
            val read = code[at].takeIf { it.opcode == Opcode.IGET_OBJECT && it.reference() == barField } ?: return@mapNotNull null
            val check = code.getOrNull(at + 1)?.takeIf { it.opcode == Opcode.INSTANCE_OF } ?: return@mapNotNull null
            val bar = (read as TwoRegisterInstruction).registerA
            ((check as ReferenceInstruction).reference as TypeReference).type.takeIf { (check as TwoRegisterInstruction).registerB == bar }
        }
    }.distinct()
    return types.singleOrNull() ?: refuse("${base.type} checks the bar it reads from $barField against ${types.size} types, expected one")
}

/** Whether [type] is [ancestor] or extends it, through [superOf], which answers null past the APK's own classes. */
internal fun extendsType(type: String, ancestor: String, superOf: (String) -> String?): Boolean =
    generateSequence(type) { superOf(it) }.take(64).any { it == ancestor }

/** The bar's own [ON_TOUCH] in [bar] (582 `LX/9A0;->onTouchEvent`). Refuses when it has none. */
internal fun barTouch(bar: ClassDef): Method =
    bar.methods.singleOrNull {
        "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == ON_TOUCH && it.implementation != null
    } ?: refuse("${bar.type} has no $ON_TOUCH of its own")

/**
 * The bar previews the dragged frame separately from two paths that also seek the player.
 * Guard only the latter calls. The listener clears the same controller's player on release.
 */
internal fun MutableMethod.releaseOnly(release: BarRelease, check: LiveSeekCheck) {
    val code = implementation!!.instructions.toList()
    val calls = code.indices.filter { i ->
        if (i == 0 || code[i].opcode != Opcode.INVOKE_VIRTUAL || code[i - 1].opcode != Opcode.IGET_OBJECT) return@filter false
        val target = (code[i] as ReferenceInstruction).reference as MethodReference
        val field = (code[i - 1] as ReferenceInstruction).reference as FieldReference
        target.returnType == "V" && target.parameterTypes.singleOrNull()?.toString() == "I" &&
            field.definingClass == definingClass && field.type == target.definingClass &&
            (code[i - 1] as TwoRegisterInstruction).registerA == (code[i] as FiveRegisterInstruction).registerC
    }
    if (calls.size != 2 || calls.map { code[it].reference() }.distinct().size != 1 ||
        calls.map { code[it - 1].reference() }.distinct().size != 1) refuse("$definingClass: cannot identify both drag seeks")
    val controller = ((code[calls.first()] as ReferenceInstruction).reference as MethodReference).definingClass
    val body = release.method.implementation!!.instructions.toList()
    val player = body.mapNotNull { op ->
        if (op.opcode != Opcode.IGET_OBJECT) return@mapNotNull null
        val field = (op as ReferenceInstruction).reference as FieldReference
        field.takeIf { it.definingClass == controller && it.type == check.live.definingClass }
    }.distinct().singleOrNull() ?: refuse("$controller: no unique player read on release")
    if (body.none { it.opcode == Opcode.IPUT_OBJECT && it.reference() == player.toString() }) {
        refuse("$controller: the bar no longer releases its player")
    }
    for (at in calls.reversed()) {
        val owner = (code[at] as FiveRegisterInstruction).registerC
        val flag = freeLocalsAt(PATCH, at, 1, targets = listOf(at + 1), parameters = true).single()
        addInstructions(
            at,
            """
                iget-object v$flag, v$owner, $player
                if-eqz v$flag, :stock
                invoke-virtual { v$flag }, ${check.live}
                move-result v$flag
                invoke-static { v$flag }, $PROGRESS_BAR->seekOnRelease(Z)Z
                move-result v$flag
                if-nez v$flag, :preview
            """,
            ExternalLabel("stock", getInstruction(at)),
            ExternalLabel("preview", getInstruction(at + 1)),
        )
    }
}

/** The scrubber's own bar listener's release, and the field it holds the scrubber in. */
internal class BarRelease(val method: Method, val scrubber: String)

/**
 * The release of the one [SEEK_BAR_LISTENER] among [listeners] that holds a scrubber base (585
 * `LX/09RL;`). Refuses unless exactly one does, in one field, with a release of its own.
 */
internal fun barRelease(listeners: List<ClassDef>, base: String): BarRelease {
    val holding = listeners.filter { listener -> listener.fields.any { it.type == base } }
    val owner = holding.singleOrNull() ?: refuse("${holding.size} seek bar listeners hold a $base, expected one")
    val field = owner.fields.singleOrNull { it.type == base } ?: refuse("${owner.type} holds a $base in more than one field")
    val method = owner.methods.singleOrNull {
        "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == ON_STOP_TRACKING && it.implementation != null
    } ?: refuse("${owner.type} has no $ON_STOP_TRACKING of its own")
    return BarRelease(method, "${owner.type}->${field.name}:$base")
}

/**
 * First in the bar's release: the extension gets the scrubber and the bar. Nothing has run yet, so
 * they're read from p0 and p1, which can sit past what these instructions name, into free locals.
 * Refuses when a jump comes back to the start, as the hook would run twice and the locals it writes
 * may be live there.
 */
internal fun MutableMethod.reportsBarRelease(release: BarRelease) {
    val first = implementation!!.instructions[0] as BuilderInstruction
    if (first.location.labels.isNotEmpty()) refuse("$definingClass->$name has a jump back to its start")
    val (scrubber, bar) = freeLocalsAt(PATCH, 0, 2)
    addInstructions(
        0,
        """
            move-object/from16 v$scrubber, p0
            iget-object v$scrubber, v$scrubber, ${release.scrubber}
            move-object/from16 v$bar, p1
            invoke-static { v$scrubber, v$bar }, $BAR_RELEASED
        """,
    )
}

/**
 * The player's final seek dispatcher (590 LX/06dW;->A1j). Its first long is the destination
 * in ms, the second a sequence number. The middle flag switches between exact and keyframe
 * seeks. Verify both the branch on that flag and its use alongside the target in the player.
 */
internal fun playerSeek(holders: List<ClassDef>): Method {
    val seek = holders.flatMap { methodsHolding(it, PLAYER_SEEK) }.singleOrNull {
        AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "V" &&
            it.parameterTypes.map(CharSequence::toString) ==
            listOf(it.definingClass, "Ljava/lang/String;", "J", "J", "Z", "Z", "Z")
    } ?: refuse("expected a single $PLAYER_SEEK dispatcher")
    val target = seek.localRegisterCount() + 2
    val exact = target + 5
    val code = seek.code()
    if (exact > 15 || code.none { it.opcode == Opcode.IF_EQZ && (it as OneRegisterInstruction).registerA == exact } ||
        code.none {
            it.opcode == Opcode.INVOKE_VIRTUAL && it.reference()?.endsWith("(JZ)V") == true &&
                it is FiveRegisterInstruction && it.registerD == target && it.registerE == target + 1 && it.registerF == exact
        }
    ) refuse("$PLAYER_SEEK doesn't apply its exact flag to the target")
    return seek
}

/** Keep the trigger, position, sequence number and the other two flags as the player sent them. */
internal fun MutableMethod.requestsExactTap() {
    addInstructions(
        0,
        """
            invoke-static { p1, p2, p3, p7 }, $EXACT_SEEK
            move-result p7
        """,
    )
}

/**
 * First in the bar's touch handler: the extension sees every touch, and a yes answers true without
 * running Facebook's code, so the bar keeps the gesture. A no runs the handler as it was, which is
 * also how the drag the extension plays back for a tap reaches it. Nothing has run yet at the
 * start, so the bar and the touch are still in p0 and p1. Refuses when a jump comes back to the
 * start, as the hook would run twice and the register it writes may be live there.
 */
internal fun MutableMethod.takesTapsToSeek() {
    val first = implementation!!.instructions[0] as BuilderInstruction
    if (first.location.labels.isNotEmpty()) refuse("$definingClass->$name has a jump back to its start")
    val register = freeLocalsAt(PATCH, 0, 1).single()
    addInstructions(
        0,
        """
            invoke-static/range { p0 .. p1 }, $TAKES_TOUCH
            move-result v$register
            if-eqz v$register, :facebook
            const/4 v$register, 0x1
            return v$register
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/**
 * Facebook's own step of its bar for an accessibility service: the delegate's [method], and [at], the
 * index in it where [register] holds the progress the step lands on and nothing has used it yet.
 */
internal class BarStep(val method: Method, val at: Int, val register: Int)

/**
 * The step in the accessibility delegate [bar] makes for itself in its constructor (591 `LX/0D8s;`).
 * It starts a drag on the bar's listener, sets the progress, reports it as the user's and ends the
 * drag, once each and in that order, which is what moves the video. Before that it works out where
 * the step lands and compares that with where the bar is, and the hook goes between the two. It also
 * has to leave the step out while a finger drags the bar: it reads a flag of the bar's that [touch]
 * writes, and jumps past the drag's end when it's set. Refuses unless one method of one delegate does
 * all of that.
 */
internal fun barStep(bar: ClassDef, touch: Method, classOf: (String) -> ClassDef?): BarStep {
    val made = bar.methods.filter { it.name == "<init>" }.flatMap { it.code() }.mapNotNull { instruction ->
        if (instruction.opcode != Opcode.INVOKE_DIRECT) return@mapNotNull null
        val target = (instruction as ReferenceInstruction).reference as MethodReference
        target.definingClass.takeIf { target.name == "<init>" && target.parameterTypes.map(CharSequence::toString) == listOf(bar.type) }
    }.distinct()
    val methods = made.mapNotNull(classOf).flatMap { it.methods }.filter {
        "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == ON_DELEGATE_ACTION && it.implementation != null
    }
    val method = methods.singleOrNull()
        ?: refuse("${methods.size} accessibility delegates ${bar.type} makes answer an action, expected one")
    val where = "${method.definingClass}->${method.name}"
    val code = method.code()
    fun only(call: String) = code.indices.singleOrNull { code[it].reference() == call } ?: refuse("$where doesn't call $call once")
    val start = only("$SEEK_BAR_LISTENER->$ON_START_TRACKING")
    val set = only(SET_PROGRESS)
    val changed = only("$SEEK_BAR_LISTENER->$ON_PROGRESS_CHANGED")
    val stop = only("$SEEK_BAR_LISTENER->$ON_STOP_TRACKING")
    if (!(start < set && set < changed && changed < stop)) refuse("$where doesn't step the bar as a drag that starts, moves and ends")
    val register = (code[set] as? FiveRegisterInstruction)?.registerD ?: refuse("$where sets the progress with ${code[set].opcode}")
    if ((code[changed] as? FiveRegisterInstruction)?.registerE != register) refuse("$where reports another progress than the one it sets")
    val at = (1 until start).singleOrNull {
        val compared = code[it].takeIf { op -> op.opcode == Opcode.IF_EQ } as? TwoRegisterInstruction ?: return@singleOrNull false
        val worked = code[it - 1].takeIf { op -> op.opcode == Opcode.MOVE_RESULT } as? OneRegisterInstruction ?: return@singleOrNull false
        worked.registerA == register && (compared.registerA == register) != (compared.registerB == register)
    } ?: refuse("$where has no one place where it compares the progress it steps to")
    if (at in branchTargets(code)) refuse("$where jumps onto its comparison of the progress it steps to")
    if (code.subList(at, stop).any { writes(it, register) }) refuse("$where writes the progress it steps to again before its drag ends")
    val flags = touch.code().filter { it.opcode == Opcode.IPUT_BOOLEAN }.map { it.reference() }
    val guarded = (0 until at - 1).any {
        code[it].opcode == Opcode.IGET_BOOLEAN && code[it].reference() in flags && code[it + 1].opcode == Opcode.IF_NEZ &&
            (code[it + 1] as OneRegisterInstruction).registerA == (code[it] as TwoRegisterInstruction).registerA &&
            (branchTarget(code, it + 1) ?: -1) > stop
    }
    if (!guarded) refuse("$where doesn't leave the step out while a finger drags the bar")
    return BarStep(method, at, register)
}

/**
 * Has the step land where the extension says: on the progress TalkBack set, while the extension runs
 * the step for one, or on the step's own spot, handed back as it was. The comparison after it, the
 * drag and everything else stay Facebook's.
 */
internal fun MutableMethod.stepsToTarget(step: BarStep) {
    addInstructions(
        step.at,
        """
            invoke-static { v${step.register} }, $STEP_TARGET
            move-result v${step.register}
        """,
    )
}

/**
 * Gives the bar's class its own [ON_ACTION], which TalkBack's seek and step reach before any
 * accessibility delegate: the extension is asked first, and a no goes on to what the class
 * inherits. Facebook's bar has none of its own on 589 to 591. Refuses when it has, since that one
 * would need the question in front of its own code instead.
 */
internal fun MutableClass.takesActionsToSeek() {
    if (methods.any { "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == ON_ACTION }) {
        refuse("$type has a $ON_ACTION of its own")
    }
    methods.add(
        ImmutableMethod(
            type,
            ON_ACTION.substringBefore('('),
            listOf("I", "Landroid/os/Bundle;").map { ImmutableMethodParameter(it, null, null) },
            "Z",
            AccessFlags.PUBLIC.value,
            null,
            null,
            MutableMethodImplementation(4),
        ).toMutable().apply {
            addInstructions(
                0,
                """
                    invoke-static { p0, p1, p2 }, $TAKES_ACTION
                    move-result v0
                    if-nez v0, :taken
                    invoke-super { p0, p1, p2 }, $superclass->$ON_ACTION
                    move-result v0
                    :taken
                    return v0
                """,
            )
        },
    )
}
