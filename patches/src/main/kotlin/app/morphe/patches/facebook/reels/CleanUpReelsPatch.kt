/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.namedRegisters
import app.morphe.util.readsAfter
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val DECLUTTER = "$EXTENSION_PACKAGE/reels/ReelDeclutter;"
internal const val FILTER_CHIPS = "$DECLUTTER->filterChips(Ljava/lang/Object;)[Ljava/lang/Object;"
internal const val HIDE_AUDIO_LINE = "$DECLUTTER->hideAudioLine(Ljava/lang/Object;)Z"
internal const val HIDE_FOLLOW_BUTTON = "$DECLUTTER->hideFollowButton()Z"
internal const val HIDE_FOLLOWING_BUTTON = "$DECLUTTER->hideFollowingButton()Z"
internal const val SKIP_HOT_COMMENT = "$DECLUTTER->skipHotComment()Z"
internal const val SKIP_SOCIAL_BUBBLES = "$DECLUTTER->skipSocialBubbles()Z"
internal const val SKIP_CAPTION_COMMENT = "$DECLUTTER->skipCaptionComment()Z"

private const val PATCH = "Clean up Reels"

/**
 * Takes three things off the Reels viewer, each behind its own switch, all on once the patch is in:
 * the chips under a reel that prompt you to make something or promote something (and with them the
 * "Made with Edits" line under the caption, #314, see ReelEditsLabel.kt), the Follow button
 * in the author row (with the Following button an author you already follow gets there), and the
 * comment and friends' reaction previews in the footer. A fourth switch, off until it's turned on,
 * takes the "Threads you might like" card out from between reels (see ReelMidCards.kt), a fifth,
 * also off, starts reels and videos in Facebook's own Clean mode (see ReelCleanMode.kt), and a
 * sixth, also off, plays each reel once instead of starting it over at its end (see ReelLoop.kt,
 * whose hook is reelLoopPatch's). A seventh, also off, keeps reels and videos in the audio they
 * were made with instead of a Meta AI dub (see OriginalAudio.kt). An eighth, also off, takes the
 * search pill out from under a reel's caption and off the top of its comments, along with the search
 * bar and send button over a reel opened from a profile (see SearchPill.kt). A ninth, also off, takes the
 * numbers away from under the sidebar's Like, Comment and Share icons (see ReelCounts.kt). A
 * tenth, also off, leaves the Save button out of that sidebar (see ReelSaveButton.kt). An
 * eleventh, also off, opens a video tapped in the feed on its own, with no reels after it (see
 * FeedVideoAlone.kt). A twelfth, also off, leaves the speaker button out of the bottom of the
 * sidebar (see ReelSoundButton.kt). A thirteenth, also off, takes the line naming a reel's sound,
 * "Original audio" or a song, out of the same chip list the first switch filters, and has the row
 * the Reels tab draws it in on its own draw nothing (#200, see ReelAnchors.kt). A fourteenth, also
 * off, keeps a video that's slow to load from showing "This is taking a while. Try checking your
 * network connection." (#222, see ReelSlowConnection.kt). A fifteenth, also off, plays whole reels
 * in the feed's Reels row instead of the short clip each tile repeats (#228, see FeedReelPreviews.kt). A
 * sixteenth, also off, keeps the sidebar's Comment button on a reel whose comments are turned off, so
 * they can still be read (#299, see ReelCommentButton.kt). A seventeenth, also off, leaves the Subscribe
 * pill some authors get in place of Follow out of a full-screen video's author row (#291, see
 * ReelSubscribeButton.kt). An eighteenth, also off, takes Search and the button beside it off the
 * top of a video or reel opened full screen and of the Reels tab (#311, #346, see ViewerTopBar.kt). A nineteenth, Burn-in
 * guard, also off, fades the buttons, caption and bars around a video filling the screen once
 * they're left alone (#288). It has no hook here: the extension's BurnInGuard watches the activity
 * in front from SettingsEntry while this patch is in. A twentieth, also off, shows when a reel or
 * full-screen video was posted under its author, a line Facebook builds behind a server switch
 * that's off for most accounts (#296, see ReelPostDate.kt). A twenty-first, also off, keeps only
 * reels from accounts you follow on the Reels tab, by the follow status the reel's Follow button
 * reads (#349, see FollowedReels.kt). A twenty-second, also off, takes the UP NEXT bar with the next
 * video off the bottom of a video opened from the feed, with the room kept for it (#367, #375, see
 * FeedUpNext.kt). A twenty-third, also off, takes the Fullscreen pill off the space under a wide
 * video (#394, see ReelFullscreenPill.kt). A twenty-fourth, also off, has Watch again at the end of
 * a feed video play it again where it is instead of opening it in Reels (#403, see WatchAgain.kt). A
 * twenty-fifth, also off, plays a video tapped in Saved in the video player instead of Reels (#404,
 * see SavedVideos.kt). A twenty-sixth, also off, keeps reels going without the "Are you still
 * watching?" stop (#427, see StillWatching.kt). A twenty-seventh, also off, plays the reels in Saved
 * one after another, going back to Saved for the next card when one ends or is swiped past (#404,
 * see SavedChain.kt). A twenty-eighth, also off, fills a tall screen with a reel instead of fitting
 * it between black bars (#453, see ReelFill.kt). A twenty-ninth, also off, takes the full-screen and
 * picture-in-picture buttons off videos that play in the feed and in search results (#478, see
 * ReelFullscreenPill.kt); a build where those buttons can't be found keeps them and only warns. A
 * thirtieth, also off, keeps the Add friend sheet from opening over a reel someone who isn't your
 * friend shared (#486, see SharedReelFriendSheet.kt); a build without that sheet's runnable keeps it
 * and only warns. A thirty-first, also off, takes the "AI content" label off reels made with AI by
 * leaving it out of the reel's attributions (#574, see ReelAiLabel.kt). A thirty-second, also off,
 * leaves a reel caption's runs of hashtags off where the caption's builder gets it (#594, see
 * ReelHashtags.kt); a build where that builder can't be found keeps them and only warns. A
 * thirty-third, also off, gives a reel posted in the feed a frame of its own shape instead of the
 * wider one Facebook cuts it to (#581, see FeedReelShape.kt); a build where that frame's helper can't
 * be found keeps Facebook's frame and only warns. A thirty-fourth, which starts at Same as Text size,
 * gives the Reels tab's text a size of its own through the resources of the context Facebook builds
 * that tab in (#649, see ReelsTextSize.kt); a build where that context can't be found keeps Reels
 * text at Text size and only warns. With Debug logging on, it also reports whether a reel that ends
 * is on the player the Reels auto-advance controller holds (see ReelBinding.kt), with no switch.
 *
 * Every anchor is a kept name or literal (see ReelAnchors.kt), and every one of them is required: a
 * build where one can't be found stops the patch with what's missing, rather than shipping a switch
 * that quietly does nothing. The hooks ask the extension, which answers Facebook's own path until
 * the settings are ready, while paused, and whenever it fails.
 *
 * In the default selection, but it changes nothing until it's turned on in Hushfacebook settings:
 * nobody has seen it on a signed-in Reels feed yet.
 */
@Suppress("unused")
val cleanUpReelsPatch = patch(
    name = "Clean up Reels",
    description = "Hides clutter on reels, such as the Follow button, comment previews, Remix and Use template " +
        "buttons and Threads cards or Meta promos between reels, so more of the video shows, and can play each reel once " +
        "instead of over and over, keep its original audio instead of a Meta AI dub, drop the search suggestions under the caption, over the comments and at the top of a profile's reels, or hide the like, comment and share counts or write them short, 43.8K or 43K, the Like, Comment, Repost, Share, Save or speaker button, the line naming the reel's sound, the \"AI content\" or \"Show your support\" label or the hashtags in its caption. It can also keep the Reels tab to accounts you follow, leave out reels with fewer likes than a number you pick or the photo posts mixed in between them, open a video you tap in the feed on its own, with no reels after it, do the same for a reel you open from a link or a chat, keep the Add friend pop-up off a reel someone who isn't your friend sent you, play a feed video again right there when you tap Watch again instead of opening Reels, play a video you tap in Saved in the video player instead of Reels, go on to the next reel in Saved instead of a suggested one, keep reels playing without stopping to ask \"Are you still watching?\", fill a tall screen with a reel or a full-screen video instead of leaving black bars around it, with a pinch to see one reel whole, take the UP NEXT bar off the bottom of a video you open from the feed, hide the Fullscreen button under a wide video or the full-screen and picture-in-picture buttons on videos in the feed and search results, take the gray circles or the rewind and forward buttons off the buttons over a paused video, or put the speaker right above the play button, stop the \"This is taking a while\" message when a video is slow to load, and play whole reels in the feed's Reels row instead of the same second over and over, or show reels in the feed at their own shape instead of cut down to a wider frame, or keep the Comment button on reels with comments turned off so you can read them, put Like, Comment, Share and Save back beside long videos, and hide the one-tap Subscribe button some authors get instead of Follow, or Search and the button beside it at the top of a video you open and of the Reels tab, and show when a reel or video was posted, or take \"New for you\" off the line under a reel's author, or give text on the Reels tab a size of its own. Its Burn-in guard can fade a reel's buttons, caption and bars when you leave them alone, so they don't burn into the screen. With Turn off HDR brightness patched too, it can show Reels in gray, video and all. Starts off. Turn on the parts you want in Hushfacebook settings > Reels and Watch.",
) {
    category("Reels")
    dependsOn(settingsPatch)
    dependsOn(facebookExtensionPatch, reelLoopPatch, reelBindingPatch, feedVideoOpeningPatch, reelMidCardsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        filterChips()
        // #314: the chip row under a feed video keeps a list of its own (see FeedChipRow.kt).
        filterFeedChipRow()
        // #314: and "Made with Edits" under the caption, which isn't one of the chips.
        hideEditsLabel()
        // #574: the "AI content" label, drawn from the reel's attributions wherever Facebook reads them.
        hideAiLabel()
        // #574: and the button on the line under a reel's author, which Facebook builds from the reel's own AI fields.
        try {
            hideAiLabelWords()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so the AI content label can still show under a reel's author.")
        }
        // #594: the runs of hashtags in a reel's caption, left off where the caption's builder gets it.
        try {
            hideCaptionHashtags()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Hide hashtags in reel captions leaves them in.")
        }
        // The caption builder's sibling some reels' captions are built in behind a server switch.
        try {
            hideOtherCaptionHashtags()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Hide hashtags in reel captions leaves them in captions Facebook builds the other way.")
        }
        try {
            labelReelCaptions()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so screen readers may still read the hashtags in some reel captions.")
        }
        // The open description some reels show their caption in, under a title, draws it on its own.
        try {
            hideDescriptionHashtags()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Hide hashtags in reel captions leaves them in a reel's open description.")
        }
        // #296: the post date under a reel's author, behind a server switch. Its story type is the
        // one the audio line's hide reads its reel by (#490). 590 draws no such line, so there the
        // extension is told so and dates the caption instead.
        val postDateLine = showReelPostDate()
        val storyType = postDateLine.storyType
        if (!postDateLine.underAuthor) {
            mutableClassDefBy(DECLUTTER).methods.single { it.name == AUTHOR_DATE_MISSING }.returnEarly(true)
            patchLog.info("$PATCH: this Facebook draws no post date under a reel's author, so Show the post date on reels dates the caption")
        }
        // #200: the Reels tab draws the audio line in a row of its own, past the chip list. Looked up
        // once: the hide's early return makes the row stop reading as one, and #357 dates it below.
        val audioLine = reelsTabAudioLine()
        val audioStory = storyField(audioLine, storyType)
        if (audioStory == null) {
            patchLog.warning("$PATCH: the audio line keeps its reel's story in no one field, so its hide follows the switches alone.")
        }
        audioLine.returnNullWhenStory(HIDE_AUDIO_LINE, audioStory)
        hideFollowButtons()
        skipFooterQueries()
        // #778: and the hot comment a reels query can bring back with the reels themselves.
        try {
            leaveHotCommentsOutOfQueries()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a reel's comment preview can still show on the first reels opened.")
        }
        // #85, #441: the Threads card and the post carousels between reels go through reelMidCardsPatch's hook.
        startReelsInCleanMode()
        // #304: and its button over a clean reel switches Clean mode off and back on.
        toggleReelCleanMode()
        // #148: the audio language the player picks a video's sound by.
        hookOriginalAudio()
        // #148: and the manifest parser's dubbing reads, which skip that language when Facebook's Languages menu is on.
        hookOriginalAudioTracks()
        // #173: the search pill under a reel's caption.
        hideSearchPill()
        // #197: the same switch, for the search pill over a reel's comments.
        hideCommentSearchPill()
        // #201: and for the search bar and its send button over a reel opened from a profile.
        hideSearchBar()
        // #180: the numbers under the sidebar's Like, Comment and Share icons.
        hideReelCounts()
        // #190, #243, #265: Like, Comment, Share, Save and the direct WhatsApp button, skipped as their icon types come up.
        hideReelSaveButton()
        // #299: the Comment button on a reel whose comments are turned off.
        showReelCommentButton()
        // #357: the date goes in front of the song line, which takes that spot on most reels in the Reels tab.
        dateReelsTabAudioLine(audioLine, storyType)
        // #503: and that song line holds still, so its scroll doesn't carry the date out of sight.
        try {
            stillAudioLine(audioLine)
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a dated song line still scrolls the date out of sight.")
        }
        // #496: and where a recommendation reason would push the date and every label off that line.
        keepPostDateBesideReason()
        // #503: and the line under the author holds on the date instead of flipping to a location or New for you.
        // A build with no date on that line has nothing to hold it on.
        if (postDateLine.underAuthor) {
            try {
                holdFooterOnDate()
            } catch (exception: PatchException) {
                patchLog.warning("${exception.message}, so the line under a reel's author still flips from the date to its other labels.")
            }
        }
        // #503: and Facebook's own date after the caption stays out while that one shows.
        try {
            dropCaptionDate()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so accounts in Facebook's caption date test still see the date after the caption too.")
        }
        // #706: and that date reads the way Show the post date as says, like the one under the author.
        try {
            wordCaptionDates()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so the date after a reel's caption keeps Facebook's wording.")
        }
        // #496: and in front of a silent reel's "Reel has no sound", which takes the song line's place.
        try {
            dateSoundLabels(storyType)
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a reel without sound shows no date beside its sound label.")
        }
        // #520: and after the poster's name on a group's video, whose author row has no date line.
        try {
            dateGroupPoster(storyType)
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a group's video shows no date beside its poster.")
        }
        // #520: "New for you" and the reason Facebook picked a reel, slotted in at the top of that line.
        try {
            slotNewForYou()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Hide New for you on reels leaves that label where Facebook puts it.")
        }
        // #291: the Subscribe pill beside a video's author, in the viewer's row and wherever the shared builder's lands.
        hideSubscribePill()
        // #311: Search and the button beside it at the top of the full-screen player, by the bar's id.
        hideViewerTopButtons()
        // #190: the speaker button under the sidebar, from whichever place a server flag picks:
        // the video controls, through Facebook's own check for it, or the footer, through its null check.
        val controlsSpeaker = hideReelSoundButton()
        val footerSpeaker = hideReelFooterSoundButton()
        // #331: that speaker in the side column, right above the three dots.
        try {
            moveReelSpeakerAboveMenu(footerSpeaker, controlsSpeaker)
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Move the speaker above the three dots leaves it where Facebook puts it.")
        }
        // #665: the gray circle behind the buttons over a paused video, and the rewind and forward skips beside play.
        try {
            hideButtonCircles()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Hide the circles behind video buttons leaves them gray.")
        }
        // #665: the speaker the controls draw as a dark chip, with its own gray background, under a server flag.
        try {
            hideSpeakerChip()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Hide the circles behind video buttons leaves the speaker's gray circle.")
        }
        try {
            hideSkipButtons()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Hide the rewind and forward buttons leaves them.")
        }
        // #161: a feed video's player asks for no more reels after it.
        keepFeedVideosAlone()
        // #403: Watch again at the end of a feed video, which opens the video in Reels, and #404: a video
        // tapped in Saved, which opens in the Reels viewer through the same ask.
        hookWatchAgainAsk().forEach { patchLog.warning(it) }
        try {
            keepNativeSavedVideosInPlayer()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so native Saved videos keep Facebook's viewer.")
        }
        // #222: the "This is taking a while" message a stalled video posts.
        hideSlowConnectionMessage()
        // #394: the Fullscreen pill under a wide video in the Reels viewer.
        hideFullscreenPill()
        // #478: the full-screen and picture-in-picture buttons on a video in the feed or search results,
        // at each button's include check.
        try {
            hideFeedVideoButtons()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Hide the full-screen and PiP buttons leaves them on feed videos.")
        }
        // #486: the Add friend sheet over a reel someone who isn't your friend shared, at the run()
        // of the runnable that opens it.
        try {
            hideSharedReelFriendSheet()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Hide the Add friend pop-up on shared reels leaves it.")
        }
        // #367: the UP NEXT bar under a video opened from the feed, at its lookup and its getter,
        // and #375: the room the player keeps for it under the seek bar.
        hideUpNext()
        // #375: the UP NEXT pill in the Shorts viewer a feed video opens in.
        hideShortsUpNext()
        // #228: the clip each tile of the feed's Reels row plays, and where it stops.
        playFeedReelsWhole()
        // #349: each page of reels, kept to authors the Follow button wouldn't offer to follow.
        try {
            keepFollowedReels()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Only reels from accounts I follow leaves the Reels tab as it is.")
        }
        // #427: the auto-advance controller's idle check, which holds the next video back and asks
        // "Are you still watching?".
        try {
            skipStillWatching()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Skip \"Are you still watching?\" leaves Facebook's prompt as it is.")
        }
        // #525: a long video's side column, which Facebook presets to the three dots alone, built
        // from its usual list with Like, Comment, Share and Save.
        try {
            showLongVideoButtons()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Side buttons on long videos leaves long videos as Facebook draws them.")
        }
        // #525: the first reel opened from Saved, whose whole overlay Facebook holds back until the
        // reel ends on some accounts, given the overlay every other reel has.
        try {
            showFirstReelOverlay()
        } catch (exception: PatchException) {
            patchLog.warning(
                "${exception.message}, so Side buttons on long videos leaves the first reel you open from Saved as Facebook draws it.",
            )
        }
        // #525: whether a reel's side column is drawn before its feedback state comes, for the report.
        try {
            logSideColumnFeedback()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so the report doesn't say whether a side column was drawn before its feedback state.")
        }
        try {
            sortSavedCollections()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so collections keep Facebook's order.")
        }
        // #404: the card a press lands on, for a reel that opens from Saved and goes on to the next one.
        try {
            observeSavedTouches()
        } catch (exception: PatchException) {
            patchLog.warning("$PATCH: ${exception.message}, so Play saved videos in a row leaves Facebook's suggestions after a saved reel.")
        }
        // #453: the helper that works out a player view's size, asked to fill instead of fit.
        try {
            fillReels()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Fill the screen with reels leaves reels sized as Facebook fits them.")
        }
        // #654: a reel filled taller than its player sits in the middle, not where Facebook's placement puts it.
        try {
            centerFilledReels()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a reel Fill every reel makes taller than the screen sits where Facebook places it.")
        }
        // #466: a pinch on a reel shows it whole or fills it, from the touch hook every screen shares.
        try {
            pinchReels()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a pinch on a reel leaves it as Fill the screen with reels has it.")
        }
        // #581: the feed reel's frame helper, asked for the reel's own shape instead of Facebook's wider one.
        try {
            uncropFeedReels()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Show feed reels uncropped leaves feed reels as Facebook frames them.")
        }
        // #581: a tall video posted as a plain feed video, cut by its feed video sizer's frame and held
        // to a wider shape by the rich video component.
        uncropFeedVideos { patchLog.warning(it) }
        // #688: and a reel opened from the feed sits evenly between the status bar and the comment box.
        try {
            evenFeedReelViewer()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Show feed reels uncropped leaves a reel opened from the feed where Facebook places it.")
        }
        // #649: the Reels tab's themed context, whose resources give its text a size of its own.
        try {
            scaleReelsText()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Text size on the Reels tab leaves Reels text at Text size.")
        }
        // #721: the Reels tab's context Facebook makes without that holder while a flag skips it.
        try {
            themePlainReelsContexts()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so Text size on the Reels tab doesn't reach a Reels tab made without its themed context holder.")
        }
        enableStatus("reelDeclutter")
    }
}

/**
 * The chip list builder gets the extension's filter before every return. It's looked for in every
 * class holding any chip's name itself: 590's builder (`LX/09Rq;->A00`) asks a string table for
 * [CHIP_ANCHOR] and a few others, so the anchor alone no longer leads to it.
 */
private fun filterChips() {
    val immutableList = classDefByOrNull(IMMUTABLE_LIST)
        ?: throw PatchException("$PATCH: this Facebook build has no $IMMUTABLE_LIST")
    if (!hasCopyOfArray(immutableList)) {
        throw PatchException("$PATCH: ImmutableList has no public static copyOf(Object[]) to rebuild the chip list with")
    }
    val tables = { call: MethodReference -> classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) } }
    val builders = (HIDDEN_CHIPS + SOUNDTRACK_CHIP)
        .flatMap { chip -> classDefByStrings(chip, StringComparisonType.EQUALS) }
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { owner -> chipListBuilders(owner, tables).map { owner to it } }
    val (owner, builder) = builders.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one ImmutableList builder naming every hidden chip (${(HIDDEN_CHIPS + SOUNDTRACK_CHIP).joinToString()}), " +
            "found ${builders.size}",
    )
    mutableClassDefBy(owner).methods.first { it.sameSignatureAs(builder) }.filterChipsBeforeEveryReturn()
}

/**
 * The Reels tab's audio line row, as Facebook ships it, which asks the extension first thing and
 * answers null when it says so, Facebook's own answer for a reel with no sound line. Refuses unless
 * exactly one render fits. Once hooked, its first answer is the hook's, so it's looked up only once.
 */
internal fun reelsTabAudioLine(): MutableMethod {
    val rows = classDefByStrings(SOUNDTRACK_CHIP, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .flatMap { classDef -> classDef.methods.filter(::isAudioLineRender).map { classDef.type to it } }
    val (owner, row) = rows.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one render that picks $SOUNDTRACK_CHIP and answers null first, found ${rows.size}",
    )
    return mutableClassDefBy(owner).methods.first { it.sameSignatureAs(row) }
}

/**
 * Asks [hook] first thing and answers null when it says so. v0 is free there, as in [answerWhen].
 * [patch] names the patch in the refusal when the method has no local to use.
 */
internal fun MutableMethod.returnNullWhen(hook: String, patch: String = PATCH) {
    requireLocals(patch, 1)
    addInstructions(
        0,
        """
            invoke-static { }, $hook
            move-result v0
            if-eqz v0, :facebooks_row
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("facebooks_row", getInstruction(0)),
    )
}

/**
 * [returnNullWhen] for a [hook] handed the reel's story, read from [field] of the method's own object
 * first thing, or null where there's no such field (#490). v0 is free there, and the object comes
 * down to it from p0, which nothing has written yet.
 */
internal fun MutableMethod.returnNullWhenStory(hook: String, field: FieldReference?, patch: String = PATCH) {
    requireLocals(patch, 1)
    if (AccessFlags.STATIC.isSet(accessFlags)) throw PatchException("$patch: $definingClass->$name has no object of its own")
    val story = if (field == null) {
        "const/4 v0, 0x0"
    } else {
        "move-object/from16 v0, v${localRegisterCount()}\niget-object v0, v0, $field"
    }
    addInstructions(
        0,
        """
            $story
            invoke-static { v0 }, $hook
            move-result v0
            if-eqz v0, :facebooks_row
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("facebooks_row", getInstruction(0)),
    )
}

/**
 * Sends the list at every `return-object` through [hook], the extension's chip filter unless another
 * list filter of the same shape is named (#574 hands a reel's attributions to its AI label filter). A null answer keeps
 * Facebook's list, and an array is rebuilt into an ImmutableList with Facebook's own copyOf. Each
 * hook goes in at the return's own control-flow label, so a branch that jumped to the return runs
 * it too. At a return nothing else is live, so one local other than the returned one holds the
 * answer. The branch lands on a nop of the hook's own, right before the return.
 */
internal fun MutableMethod.filterChipsBeforeEveryReturn(hook: String = FILTER_CHIPS) {
    val implementation = implementation ?: throw PatchException("$PATCH: $definingClass->$name has no body")
    val returns = implementation.instructions.withIndex()
        .filter { it.value.opcode == Opcode.RETURN_OBJECT }
        .map { it.index to (it.value as OneRegisterInstruction).registerA }
    if (returns.isEmpty()) throw PatchException("$PATCH: $definingClass->$name returns no chip list")
    val locals = localRegisterCount()

    returns.asReversed().forEach { (index, list) ->
        val answer = (0 until locals).firstOrNull { it != list }
            ?: throw PatchException("$PATCH: $definingClass->$name has no local besides v$list to hold the filter's answer")
        addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static/range { v$list .. v$list }, $hook
                move-result-object v$answer
                if-eqz v$answer, :facebooks_chips
                invoke-static/range { v$answer .. v$answer }, $COPY_OF
                move-result-object v$list
                :facebooks_chips
                nop
            """,
        )
    }
}

/**
 * The author row's two buttons for following, both behind the Follow switch. Facebook's Follow
 * check answers no when the switch is on, so no Follow button is built for an author you don't
 * follow, and its config getter for removing the Following button answers true, so an author you
 * already follow gets none either. See ReelAnchors.kt for why one hook alone missed the first.
 */
private fun hideFollowButtons() {
    val dumpers = classDefByStrings(WATCH_FEED_DUMP, StringComparisonType.EQUALS)
        .flatMap { methodsHolding(it, WATCH_FEED_DUMP) }
    val dumper = dumpers.singleOrNull()
        ?: throw PatchException("$PATCH: expected one method holding \"$WATCH_FEED_DUMP\", found ${dumpers.size}")
    val found = followButtonGetter(dumper) { classDefByOrNull(it) }
    if (found.flags.isNotEmpty()) return hideFollowButtonsByFlags(found.flags)
    val getter = found.getter ?: throw PatchException("$PATCH: ${found.problem}")

    val readers = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(getter.definingClass)) { classDef ->
        classDef.methods.filterTo(readers) { calls(it, getter) }
    }
    followReaderProblem(readers, dumper)?.let { throw PatchException("$PATCH: $it") }

    val author = authorRow(readers, dumper)
        ?: throw PatchException("$PATCH: no single reader of the Follow getter holds \"$AUTHOR_COMPONENT\"")
    val asked = followCheck(author) { call -> classDefByOrNull(call.definingClass)?.let { resolveCalled(it, call) } }
    val check = asked.check ?: throw PatchException("$PATCH: ${asked.problem}")

    val method = mutableClassDefByOrNull(getter.definingClass)?.methods?.singleOrNull {
        it.name == getter.name && it.returnType == "Z" && it.parameterTypes.isEmpty() &&
            !AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null
    } ?: throw PatchException("$PATCH: ${getter.definingClass} declares no ${getter.name}()Z with a body")
    method.returnTrueWhen(HIDE_FOLLOWING_BUTTON)
    mutableClassDefBy(check.definingClass).methods.first { it.sameSignatureAs(check) }.returnFalseWhen(HIDE_FOLLOW_BUTTON)
}

/**
 * The same two buttons from 583 on, where the Following button's config is two flag reads in a merged
 * lambda rather than one getter: each read answers true when the switch is on, and the author row,
 * the one method holding [AUTHOR_COMPONENT], asks the Follow check as before.
 */
private fun hideFollowButtonsByFlags(flags: List<FollowFlag>) {
    val authors = classDefByStrings(AUTHOR_COMPONENT, StringComparisonType.EQUALS).flatMap { methodsHolding(it, AUTHOR_COMPONENT) }
    val author = authors.singleOrNull()
        ?: throw PatchException("$PATCH: expected one method holding \"$AUTHOR_COMPONENT\", found ${authors.size}")
    val asked = followCheck(author) { call -> classDefByOrNull(call.definingClass)?.let { resolveCalled(it, call) } }
    val check = asked.check ?: throw PatchException("$PATCH: ${asked.problem}")
    // Hooked in each lambda's invoke() by the flag's key, since 585 writes one flag's read into a switch with no method to hook.
    for (flag in flags) {
        val keyField = lambdaKeyField(classDefBy(flag.lambda))
            ?: throw PatchException("$PATCH: ${flag.lambda}'s invoke() reads no key before its switch")
        mutableClassDefBy(flag.lambda).methods.single {
            it.name == "invoke" && it.parameterTypes.isEmpty() && it.returnType == "Ljava/lang/Object;" && it.implementation != null
        }.returnTrueObjectForKeyWhen(keyField, flag.key, HIDE_FOLLOWING_BUTTON)
    }
    mutableClassDefBy(check.definingClass).methods.first { it.sameSignatureAs(check) }.returnFalseWhen(HIDE_FOLLOW_BUTTON)
}

/**
 * Asks [hook] first thing and answers a boxed true when this lambda was made with [key] and the hook
 * says so; any other key, or a no, runs Facebook's own switch. v0 and v1 are free at the first
 * instruction, and the lambda reaches v0 through a 16-bit move, since `this` may sit above v15.
 */
internal fun MutableMethod.returnTrueObjectForKeyWhen(keyField: FieldReference, key: Int, hook: String) {
    requireLocals(PATCH, 2)
    addInstructions(
        0,
        """
            move-object/from16 v0, p0
            iget v0, v0, ${keyField.definingClass}->${keyField.name}:I
            const v1, $key
            if-ne v0, v1, :facebooks_answer
            invoke-static { }, $hook
            move-result v0
            if-eqz v0, :facebooks_answer
            sget-object v0, Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;
            return-object v0
        """,
        ExternalLabel("facebooks_answer", getInstruction(0)),
    )
}

/** Asks [hook] first thing and answers true when it says so. */
internal fun MutableMethod.returnTrueWhen(hook: String) = answerWhen(hook, true)

/**
 * Asks [hook] first thing and answers false when it says so. [patch] names the patch in the refusal
 * when the method has no local to use.
 */
internal fun MutableMethod.returnFalseWhen(hook: String, patch: String = PATCH) = answerWhen(hook, false, patch)

/**
 * Asks [hook] first thing and answers [answer] when it says so. At the first instruction no local
 * holds anything yet, so v0 is free, and `const/4` and `return` both reach it.
 */
private fun MutableMethod.answerWhen(hook: String, answer: Boolean, patch: String = PATCH) {
    requireLocals(patch, 1)
    addInstructions(
        0,
        """
            invoke-static { }, $hook
            move-result v0
            if-eqz v0, :facebooks_answer
            const/4 v0, ${if (answer) "0x1" else "0x0"}
            return v0
        """,
        ExternalLabel("facebooks_answer", getInstruction(0)),
    )
}

/**
 * The footer runnables return before they query when the switch is on. The footer builds one of two
 * hot comment runnables as a MobileConfig flag says. 586's each hold their query, plain or MFC, but
 * 587's `$2` (arm64 `LX/0CT7;`) only hands a lambda the plain or XAR query beside the MFC `$1`
 * (`LX/0WKq;`), so they're found by name, every one a build has, and at least one has to be there
 * (#464). The bubbles runnable is found by the one literal it loads. The author and caption row's
 * own comment runnable, which swaps a comment in for the caption a few seconds in, goes under the
 * same switch (#464).
 */
private fun skipFooterQueries() {
    val bubbles = classDefByStrings(VIDEO_ID, StringComparisonType.EQUALS)
        .mapNotNull { owner -> footerRunnable(owner, SOCIAL_BUBBLES_RUNNABLE, VIDEO_ID)?.let { owner to it } }
    val (bubblesOwner, bubblesRun) = bubbles.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one Runnable named $SOCIAL_BUBBLES_RUNNABLE whose run() holds \"$VIDEO_ID\", found ${bubbles.size}",
    )
    // Found by their kept names, which reads no code, and changed once the walk is done.
    val hotComments = mutableListOf<Pair<ClassDef, Method>>()
    val captionRows = mutableListOf<ClassDef>()
    classDefForEach { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEach
        namedRunnable(classDef, HOT_COMMENT_RUNNABLE)?.let { hotComments += classDef to it }
        if (namedRunnable(classDef, CAPTION_ROW_RUNNABLE) != null) captionRows += classDef
    }
    // Read after the walk, since 588's asks a string table for its query's name.
    val captionComments = captionRows.mapNotNull { owner ->
        captionCommentRunnable(owner) { call -> classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) } }?.let { owner to it }
    }
    if (hotComments.isEmpty()) throw PatchException("$PATCH: expected a Runnable named $HOT_COMMENT_RUNNABLE and a number, found none")
    val caption = captionComments.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one Runnable named $CAPTION_ROW_RUNNABLE and a number whose run() holds " +
            CAPTION_COMMENT_QUERIES.joinToString(" or ") { "\"$it\"" } + ", found ${captionComments.size}",
    )
    val skips = hotComments.map { it to SKIP_HOT_COMMENT } + ((bubblesOwner to bubblesRun) to SKIP_SOCIAL_BUBBLES) +
        (caption to SKIP_CAPTION_COMMENT)
    for ((found, hook) in skips) {
        val (owner, run) = found
        mutableClassDefBy(owner).methods.first { it.sameSignatureAs(run) }.returnVoidWhen(hook)
    }
}

/**
 * Asks [hook] first thing and returns when it says so. The runnable only starts its query and
 * attaches the callback that draws the answer, so returning leaves nothing half done.
 */
internal fun MutableMethod.returnVoidWhen(hook: String) {
    requireLocals(PATCH, 1)
    addInstructions(
        0,
        """
            invoke-static { }, $hook
            move-result v0
            if-eqz v0, :facebooks_query
            return-void
        """,
        ExternalLabel("facebooks_query", getInstruction(0)),
    )
}

private fun MutableMethod.sameSignatureAs(other: MethodReference) =
    name == other.name && returnType == other.returnType &&
        parameterTypes.map { it.toString() } == other.parameterTypes.map { it.toString() }

/**
 * The two parameters a reels query asks the server for each reel's hot comment with (#778). 589's
 * queries send "should_fetch_hot_comment" = the opposite of a MobileConfig flag (arm64
 * `LX/05j5;->A01`, `LX/06LE;->BbB`); 591's first page, the one `VideoAppInits` prefetches at start
 * (`LX/05ym;->A00`), still does, and its later pages send "skip_fb_shorts_hot_comment" = that flag
 * and a second one (`LX/0E5Y;->A00`, called from `LX/05yl;->A04`, `A05`, `A07`, `A08`). Where the
 * account's flag is off, the comment comes back with the reels and the footer draws it without
 * starting the query runnables [skipFooterQueries] holds back. So each put of either name gets its
 * value from the extension first.
 */
internal const val HOT_COMMENT_FETCH_PARAM = "should_fetch_hot_comment"
internal const val HOT_COMMENT_SKIP_PARAM = "skip_fb_shorts_hot_comment"
private const val BOOLEAN_OBJECT = "Ljava/lang/Boolean;"
internal const val HOT_COMMENT_FETCH = "$DECLUTTER->hotCommentInReels(Z)Z"
internal const val HOT_COMMENT_SKIP = "$DECLUTTER->hotCommentSkippedInReels(Z)Z"
internal const val HOT_COMMENT_FETCH_BOXED = "$DECLUTTER->hotCommentInReels($BOOLEAN_OBJECT)$BOOLEAN_OBJECT"
internal const val HOT_COMMENT_SKIP_BOXED = "$DECLUTTER->hotCommentSkippedInReels($BOOLEAN_OBJECT)$BOOLEAN_OBJECT"

/**
 * A put of a hot comment parameter: the method, the put's index, the register holding its value, and
 * the hook that answers it, a boolean's or (for a Boolean put, 591's `GraphQlQueryParamSet`) an object's.
 */
internal class HotCommentPut(val method: Method, val index: Int, val value: Int, val hook: String) {
    val boxed get() = hook.endsWith(BOOLEAN_OBJECT)
}

/**
 * The puts of [name] in [method]: a const-string of it, then straight after a call taking
 * (..., String, boolean or Boolean) whose last two registers are the name and the value. [hooks]
 * answers a boolean put's hook first and a Boolean put's second. Another use of the name is no put
 * and is left alone. Refuses a put whose value register is read after it, since the extension's
 * answer replaces it there.
 */
internal fun hotCommentPuts(method: Method, name: String, hooks: Pair<String, String>): List<HotCommentPut> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.mapNotNull { at ->
        val load = code[at]
        if (load.opcode != Opcode.CONST_STRING && load.opcode != Opcode.CONST_STRING_JUMBO) return@mapNotNull null
        if (((load as ReferenceInstruction).reference as? StringReference)?.string != name) return@mapNotNull null
        val put = code.getOrNull(at + 1) ?: return@mapNotNull null
        val call = (put as? ReferenceInstruction)?.reference as? MethodReference ?: return@mapNotNull null
        val parameters = call.parameterTypes.map(CharSequence::toString)
        if (!put.opcode.name.startsWith("invoke-") || call.returnType != "V" || parameters.size < 2) return@mapNotNull null
        val hook = when (parameters.takeLast(2)) {
            listOf("Ljava/lang/String;", "Z") -> hooks.first
            listOf("Ljava/lang/String;", BOOLEAN_OBJECT) -> hooks.second
            else -> return@mapNotNull null
        }
        val registers = put.namedRegisters()
        if (registers[registers.size - 2] != (load as OneRegisterInstruction).registerA) return@mapNotNull null
        val value = registers.last()
        if (method.readsAfter(at + 1, value).isNotEmpty()) {
            throw PatchException("$PATCH: ${method.definingClass}->${method.name} reads \"$name\"'s value v$value again after its put")
        }
        HotCommentPut(method, at + 1, value, hook)
    }
}

/** Every put of either hot comment parameter in the methods [holders] finds holding its name. */
internal fun hotCommentPuts(holders: (String) -> List<Method>): List<HotCommentPut> =
    listOf(
        HOT_COMMENT_FETCH_PARAM to (HOT_COMMENT_FETCH to HOT_COMMENT_FETCH_BOXED),
        HOT_COMMENT_SKIP_PARAM to (HOT_COMMENT_SKIP to HOT_COMMENT_SKIP_BOXED),
    ).flatMap { (name, hooks) -> holders(name).flatMap { hotCommentPuts(it, name, hooks) } }

/** Has [put] take its hook's answer for its value instead of Facebook's, in this method (the put's own). */
internal fun MutableMethod.askBeforePut(put: HotCommentPut) {
    val value = put.value
    val call = if (value < 16) "invoke-static { v$value }, ${put.hook}" else "invoke-static/range { v$value .. v$value }, ${put.hook}"
    val result = if (put.boxed) "move-result-object v$value" else "move-result v$value"
    addInstructions(put.index, "$call\n$result")
}

/**
 * Asks before every put of a hot comment parameter, so with the switch on each reels query asks for
 * no hot comment. A build sending neither name just keeps its separate query, which
 * [skipFooterQueries] holds back. String tables (a static (int) -> String) are not puts.
 */
private fun leaveHotCommentsOutOfQueries() {
    val puts = hotCommentPuts { name ->
        classDefByStrings(name, StringComparisonType.EQUALS).flatMap { methodsHolding(it, name) }
            .filterNot { it.parameterTypes.map(CharSequence::toString) == listOf("I") && it.returnType == "Ljava/lang/String;" }
    }
    if (puts.isEmpty()) {
        patchLog.info("$PATCH: no reels query here asks for its hot comments, so the footer's own query is the one held back")
        return
    }
    // Later puts first, so an earlier index in the same method stays where it was found.
    puts.groupBy { "${it.method.definingClass}->${it.method.name}${it.method.parameterTypes}" }.values.forEach { inMethod ->
        val mutable = mutableClassDefBy(inMethod.first().method.definingClass).methods.first { candidate ->
            candidate.name == inMethod.first().method.name && candidate.returnType == inMethod.first().method.returnType &&
                candidate.parameterTypes.map(CharSequence::toString) == inMethod.first().method.parameterTypes.map(CharSequence::toString)
        }
        inMethod.sortedByDescending { it.index }.forEach { mutable.askBeforePut(it) }
    }
}
