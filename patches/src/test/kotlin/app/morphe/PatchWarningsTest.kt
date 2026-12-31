/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A patch warning is for something a user can act on. Manager lists every one after patching and
 * leaves the choosing to the patches (morphe-manager#1654), so one nobody can act on makes a clean
 * run look broken. Each warning names the switch or feature that will be missing, or work
 * differently, in the patched app; a step the patch took anyway, a detail of a failure another
 * warning explains, or a target Facebook dropped before the declared build is `info`.
 *
 * <p>Every file's count of `patchLog.warning(` calls is pinned below, so a new warning is a
 * choice someone made and wrote down here, not a line that slipped in. A changed count fails
 * until it's either listed or made `info`.
 */
class PatchWarningsTest {
    /** A `patchLog.warning(` call, however it's spaced. */
    private val call = Regex("""\bpatchLog\.warning\s*\(""")

    /**
     * The warnings each file holds, every one naming what the patched app goes without or does
     * otherwise. Paths are under `patches/src/main/kotlin/app/morphe/patches/`.
     */
    private val listed = mapOf(
        "facebook/ads/affiliate/HideAffiliateLinksPatch.kt" to 1,
        "facebook/ads/sponsoredmarketplace/HideSponsoredMarketplaceListingsPatch.kt" to 5,
        "facebook/ads/sponsoredposts/HideSponsoredPostsPatch.kt" to 3,
        "facebook/ads/sponsoredreels/HideSponsoredReelsPatch.kt" to 3,
        "facebook/chats/OpenMessengerFromTopBarPatch.kt" to 8,
        "facebook/coexist/CloneInstallPatch.kt" to 1,
        "facebook/coexist/ClonedPackage.kt" to 1,
        "facebook/comments/DefaultCommentOrderPatch.kt" to 2,
        "facebook/comments/options/CommentEmoji.kt" to 1,
        "facebook/comments/options/CommentFilter.kt" to 1,
        "facebook/comments/options/CommentKeyboard.kt" to 2,
        "facebook/comments/options/CommentSheetOptionsPatch.kt" to 5,
        "facebook/comments/options/CommentTextTap.kt" to 1,
        "facebook/comments/options/CommenterBadges.kt" to 1,
        "facebook/comments/options/HeldCommentOptions.kt" to 2,
        "facebook/comments/options/HeldCommentSheet.kt" to 1,
        "facebook/comments/options/LiveCommentBar.kt" to 1,
        "facebook/comments/options/MissingReplies.kt" to 2,
        "facebook/comments/options/PostBlockPatch.kt" to 2,
        "facebook/comments/options/ReactorBlockPatch.kt" to 1,
        "facebook/comments/options/ReactorPicturePatch.kt" to 1,
        "facebook/comments/options/ReplyThreadParts.kt" to 2,
        "facebook/comments/summaries/FeedPreviewReplies.kt" to 1,
        "facebook/downloads/photo/AlbumPagesAnchors.kt" to 2,
        "facebook/downloads/photo/FullSizePhotoAnchors.kt" to 1,
        "facebook/downloads/photo/PhotoSizeAnchors.kt" to 2,
        "facebook/downloads/reel/DownloadReelPatch.kt" to 11,
        "facebook/feed/actionrow/ButtonIcons.kt" to 2,
        "facebook/feed/actionrow/PostActionButtonsPatch.kt" to 2,
        "facebook/feed/actionrow/SendMessageCta.kt" to 1,
        "facebook/feed/aidetected/HideAiDetectedPostsPatch.kt" to 1,
        "facebook/feed/autotranslation/TurnOffAutoTranslationPatch.kt" to 1,
        "facebook/feed/confirm/AskBeforeLikePatch.kt" to 5,
        "facebook/feed/confirm/StoryReactions.kt" to 1,
        "facebook/feed/followinghome/FollowingFeedHomePatch.kt" to 1,
        "facebook/feed/hook/HiddenPosts.kt" to 1,
        "facebook/feed/postdates/KeepPostDatesPatch.kt" to 1,
        "facebook/feed/postmenu/PostMenuItemsPatch.kt" to 6,
        "facebook/feed/postmenu/PostMenuSheetHookPatch.kt" to 2,
        "facebook/feed/postprompts/HidePostPromptsPatch.kt" to 10,
        "facebook/feed/postprompts/PostFollowText.kt" to 2,
        "facebook/feed/postprompts/ReactionsOnLikeButton.kt" to 5,
        "facebook/feed/posttext/ShowFullPostTextPatch.kt" to 31,
        "facebook/feed/posttext/TranslatePostsPatch.kt" to 1,
        "facebook/feed/profilepictures/HideProfilePicturesPatch.kt" to 5,
        "facebook/feed/reels/HideFeedReelsPatch.kt" to 1,
        "facebook/feed/refresh/BlockReturnRefreshPatch.kt" to 1,
        "facebook/feed/seen/HideSeenPostsPatch.kt" to 3,
        "facebook/feed/suggested/HideSuggestedPostsPatch.kt" to 28,
        "facebook/feed/words/HidePostsByWordsPatch.kt" to 4,
        "facebook/feed/words/PostPlacesPatch.kt" to 3,
        "facebook/layout/theme/AmoledThemePatch.kt" to 18,
        "facebook/layout/theme/MarkColorsPatch.kt" to 1,
        "facebook/layout/theme/MaterialYouThemePatch.kt" to 7,
        "facebook/layout/theme/PickerTextHooks.kt" to 1,
        "facebook/layout/theme/TextColorsPatch.kt" to 1,
        "facebook/media/audiodelay/AudioDelayPatch.kt" to 1,
        "facebook/media/backgroundplay/BackgroundPlayPatch.kt" to 1,
        "facebook/media/buffer/VideoBufferPatch.kt" to 3,
        "facebook/media/feedsound/KeepFeedVideosMutedPatch.kt" to 5,
        "facebook/media/hdr/Av1ColorRange.kt" to 1,
        "facebook/media/hdr/PlaybackFormatEvidencePatch.kt" to 1,
        "facebook/media/pip/PictureInPicturePatch.kt" to 12,
        "facebook/media/progressbar/KeepProgressBarPatch.kt" to 3,
        "facebook/media/reelspeed/KeepReelSpeedPatch.kt" to 6,
        "facebook/media/silence/SkipSilentPartsPatch.kt" to 2,
        "facebook/media/taptoplay/TapToPlayPatch.kt" to 9,
        "facebook/menu/HideMenuPromotionsPatch.kt" to 9,
        "facebook/menu/MenuSubpagesPatch.kt" to 1,
        "facebook/misc/account/ViewerAccountPatch.kt" to 1,
        "facebook/misc/analytics/AnalyticsEventsPatch.kt" to 1,
        "facebook/misc/analytics/HoldAnalyticsUploadsPatch.kt" to 1,
        "facebook/misc/appicons/LauncherIconStyle.kt" to 1,
        "facebook/misc/extension/PartialTargets.kt" to 1,
        "facebook/misc/externalbrowser/OpenLinksExternallyPatch.kt" to 2,
        "facebook/misc/resignedtrust/FbnsSignersPatch.kt" to 3,
        "facebook/misc/resignedtrust/RestoreTrustPatch.kt" to 3,
        "facebook/misc/screenshots/BlockScreenshotDetectionPatch.kt" to 1,
        "facebook/misc/settings/ModuleDownloadEvidencePatch.kt" to 1,
        "facebook/misc/settings/ModuleDownloaderPatch.kt" to 1,
        "facebook/misc/sharelinks/SanitizeSharingLinksPatch.kt" to 1,
        "facebook/misc/transitions/TurnOffScreenTransitionsPatch.kt" to 7,
        "facebook/misc/upsells/MetaUpsellAnchors.kt" to 2,
        "facebook/navigation/bottomtabbar/BigScreenLayout.kt" to 1,
        "facebook/navigation/bottomtabbar/BottomTabBarPatch.kt" to 7,
        "facebook/navigation/bottomtabbar/LightReelsTabBars.kt" to 1,
        "facebook/navigation/bottomtabbar/LightTabBarInDarkMode.kt" to 1,
        "facebook/navigation/bottomtabbar/LithoPositions.kt" to 1,
        "facebook/navigation/bottomtabbar/ReelsTabBarHidden.kt" to 2,
        "facebook/navigation/bottomtabbar/StatusBarStrip.kt" to 2,
        "facebook/navigation/bottomtabbar/TabBarScrollAwayPatch.kt" to 8,
        "facebook/navigation/tabbadges/HideTabBadgesPatch.kt" to 1,
        "facebook/notifications/PushDiagnosticsPatch.kt" to 1,
        "facebook/profile/BloksNodeFactsPatch.kt" to 1,
        "facebook/profile/HideProfileNotesPatch.kt" to 6,
        "facebook/reels/CleanUpReelsPatch.kt" to 37,
        "facebook/reels/FeedVideoAlone.kt" to 1,
        "facebook/reels/ReelBinding.kt" to 1,
        "facebook/reels/ReelCleanMode.kt" to 1,
        "facebook/reels/doubletapskip/DoubleTapSkipPatch.kt" to 3,
        "facebook/reels/hold/HoldReelFor2xPatch.kt" to 15,
        "facebook/reels/order/ProfileReelsButtons.kt" to 1,
        "facebook/search/history/DontSaveSearchHistoryPatch.kt" to 1,
        "facebook/stories/rings/HideStoryRingsPatch.kt" to 1,
        "facebook/stories/suggested/CreateStoryTiles.kt" to 1,
        "facebook/stories/suggested/MixedStoryRows.kt" to 1,
        "facebook/stories/suggested/StoriesRowPlace.kt" to 1,
        "facebook/stories/suggested/TrayPaging.kt" to 1,
        "facebook/stories/upload/UploadStoriesInHdPatch.kt" to 1,
        "facebooklite/coexist/LiteCloneInstallPatch.kt" to 1,
    )

    @Test
    fun everyWarningIsListed() {
        val base = File(RepoFiles.root, "patches/src/main/kotlin/app/morphe/patches")
        val found = base.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .associate { it.relativeTo(base).invariantSeparatorsPath to call.findAll(it.readText()).count() }
            .filterValues { it > 0 }
            .toSortedMap()
        assertTrue("only ${found.values.sum()} warnings were found, so the scan has lost the tree", found.values.sum() >= 200)
        assertEquals(
            "a file's patchLog.warning( count changed. A warning has to name the switch or feature " +
                "that will be missing or different in the patched app; list it here, or make it info",
            listed.toSortedMap(),
            found,
        )
    }

    @Test
    fun theScanCountsEachCallOnce() {
        val quote = "\""
        val text = "patchLog.warning(" + quote + "a" + quote + ")\n" +
            "    patchLog.warning (\n        " + quote + "b" + quote + ",\n    )\n" +
            "patchLog.info(" + quote + "c" + quote + ")\n" +
            "otherLog.warning(" + quote + "d" + quote + ")\n" +
            "xpatchLog.warning(" + quote + "e" + quote + ")\n"
        assertEquals(2, call.findAll(text).count())
        assertEquals(389, listed.values.sum())
    }
}
