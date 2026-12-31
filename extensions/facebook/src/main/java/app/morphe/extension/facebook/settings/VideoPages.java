/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/hushfeed (GPL-3.0).
 */
package app.morphe.extension.facebook.settings;

import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.burnInGuardRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.burnInLevelRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.burnInWaitRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.category;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.cleanReturnRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.reelDateStyleRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.reelsTextSizeRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.downloadActionRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.fileNameRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.folderRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.grayOverRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.info;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.photoNameRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.playbackQualityRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.qualityRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.reelsOrderRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.saveStorageRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.saveToRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.sendAppRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.subfolderRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.subheading;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.mobileDataQualityRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.surfaceQualityRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.toggle;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.videoBufferRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.watchedKeepRow;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceScreen;

import androidx.annotation.Nullable;

import java.util.Set;

import app.morphe.extension.facebook.feed.CaptionBackdrop;
import app.morphe.extension.facebook.feed.ProfilePictures;
import app.morphe.extension.facebook.reels.ReelDeclutter;
import app.morphe.extension.facebook.settings.SettingsRows.Row;
import app.morphe.extension.facebook.download.FullSizePhotos;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.settings.BooleanSetting;

/**
 * The category pages for video: Reels and Watch, Video and audio, and Downloads. Each method adds its section to the page
 * {@link HushfacebookPreferenceFragment#initialize} builds, and leaves it out when the build has none of
 * its patches, but for the sections every build has.
 */
@SuppressWarnings("deprecation")
final class VideoPages {
    private VideoPages() {
    }

    /**
     * Whether this build carries the dark box behind open reel captions (#419). A test that names the
     * families in its build counts it in with Show full post text.
     */
    static boolean captionBackdropInBuild() {
        Set<PatchFamily> forced = PatchFamily.inBuildForTests;
        return forced != null ? forced.contains(PatchFamily.FULL_POST_TEXT) : CaptionBackdrop.inBuild();
    }

    /** Whether this build reaches a reel's author picture (#633), counted in with Hide profile pictures in a test. */
    static boolean reelPicturesInBuild() {
        Set<PatchFamily> forced = PatchFamily.inBuildForTests;
        return forced != null ? forced.contains(PatchFamily.PROFILE_PICTURES) : ProfilePictures.reelPicturesInBuild();
    }

    /** Whether this build draws a reel's author picture square (#633), counted in with Hide profile pictures in a test. */
    static boolean reelSquareInBuild() {
        Set<PatchFamily> forced = PatchFamily.inBuildForTests;
        return forced != null ? forced.contains(PatchFamily.PROFILE_PICTURES) : ProfilePictures.reelSquareInBuild();
    }

    /** Whether this build carries the dark box behind a reel's name (#490), counted in as the caption's is. */
    static boolean reelNamesInBuild() {
        Set<PatchFamily> forced = PatchFamily.inBuildForTests;
        return forced != null ? forced.contains(PatchFamily.FULL_POST_TEXT) : CaptionBackdrop.reelNamesInBuild();
    }

    /** Whether this build carries the dark box behind story names (#490), counted in as the caption's is. */
    static boolean storyNamesInBuild() {
        Set<PatchFamily> forced = PatchFamily.inBuildForTests;
        return forced != null ? forced.contains(PatchFamily.FULL_POST_TEXT) : CaptionBackdrop.storyNamesInBuild();
    }

    /** Whether this build carries the dark box behind a name drawn over a feed video (#533), counted in as the caption's is. */
    static boolean feedVideoNamesInBuild() {
        Set<PatchFamily> forced = PatchFamily.inBuildForTests;
        return forced != null ? forced.contains(PatchFamily.FULL_POST_TEXT) : CaptionBackdrop.feedVideoNamesInBuild();
    }

    /** Whether this build lets a post's name take more lines (#533), counted in as the caption's box is. */
    static boolean fullNamesInBuild() {
        Set<PatchFamily> forced = PatchFamily.inBuildForTests;
        return forced != null ? forced.contains(PatchFamily.FULL_POST_TEXT) : CaptionBackdrop.fullNamesInBuild();
    }

    /** Reels and Watch, in every build, with the map of the four places Reels show up. */
    static void reels(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        // In every build: "How do I block Reels?" has four answers in four places (discussion #17),
        // and the tab's answer is Facebook's own setting, so the map is here whatever was patched.
        PreferenceCategory reels = category(screen, L10n.t("Reels and Watch"));
        reels.addPreference(info(context, L10n.t("How to block Reels"),
                L10n.t("Reels show up in four places, and each one has its own control.")));
        reels.addPreference(reelsLink(page, context, build, PatchFamily.FEED_REELS, Settings.HIDE_FEED_REELS,
                L10n.t("Reels in the feed"),
                L10n.t("In News feed, Hide Reels in the feed blocks the rows of reels between posts.")));
        reels.addPreference(reelsLink(page, context, build, PatchFamily.TAP_TO_PLAY, Settings.TAP_TO_PLAY,
                L10n.t("Reels that play by themselves"),
                L10n.t("In Video and audio, Tap to play blocks autoplay, so reels and other videos wait for your tap.")));
        // Without Hide the Reels tab, Facebook's own Hide is the answer, on the accounts that have it.
        if (build.contains(PatchFamily.REELS_TAB)) {
            reels.addPreference(reelsLink(page, context, build, PatchFamily.REELS_TAB, Settings.HIDE_REELS_TAB,
                    L10n.t("The Reels tab"),
                    L10n.t("In Reels and Watch, Hide the Reels tab blocks it after a restart.")));
        } else {
            reels.addPreference(info(context, L10n.t("The Reels tab"),
                    L10n.f("Facebook's own setting blocks it. Open Settings, Tab bar, Customize the bar and choose "
                            + "Hide next to Reels, which some accounts call Video. If neither is listed, choose the "
                            + "%1$s patch in Morphe Manager and patch again.",
                            L10n.isolate(PatchFamily.REELS_TAB.patchName))));
        }
        reels.addPreference(reelsLink(page, context, build, PatchFamily.MARKETPLACE_ONLY, Settings.MARKETPLACE_ONLY,
                L10n.t("Everything except Marketplace"),
                L10n.t("In Opening Facebook, Marketplace only blocks the feed, the Reels tab and the other social "
                        + "tabs after a restart.")));
        subheading(reels, L10n.t("Reels tab and ads"));
        if (build.contains(PatchFamily.REELS_TAB)) {
            // Facebook keeps the tab bar it built, so a change waits for a restart and the page says so.
            reels.addPreference(toggle(context, Settings.HIDE_REELS_TAB,
                    L10n.t("Removes the Reels tab, called Video on some accounts, from the tab bar. Reels in the feed and reel "
                            + "links still open. Restart Facebook to see the change.")));
        }
        if (build.contains(PatchFamily.REELS_TAB_DOT)) {
            reels.addPreference(toggle(context, Settings.HIDE_REELS_TAB_DOT,
                    L10n.t("No dot or new count on the Reels tab, called Video on some accounts. Other tabs keep theirs.")));
        }
        if (build.contains(PatchFamily.REEL_PROMPTS)) {
            reels.addPreference(toggle(context, Settings.HIDE_REEL_PROMPTS,
                    L10n.t("No \"Are you interested in this reel?\" prompt on reels, and no survey card between them "
                            + "asking how well a video matches your interests.")));
        }
        // Both reel filters work on each batch of reels as it arrives, so a change leaves the
        // reels already loaded as they are, and the rows say so.
        if (build.contains(PatchFamily.SPONSORED_REELS)) {
            reels.addPreference(toggle(context, Settings.HIDE_SPONSORED_REELS,
                    L10n.t("Hides ads in Reels, starting with the next batch Facebook loads. Banner ads, mid-video ads and "
                            + "other ads added by the app stay blocked even while paused.")));
        }
        if (build.contains(PatchFamily.AI_DETECTED_POSTS)) {
            reels.addPreference(toggle(context, Settings.HIDE_AI_DETECTED_REELS,
                    L10n.t("Hides reels and Watch videos that Facebook marks as made with AI. Ones only their creator labeled "
                            + "stay, unless Also hide posts labeled as AI is on under News feed. Off by default, since it hasn't been tried on a real account yet.")));
        }
        subheading(reels, L10n.t("On reels and videos"));
        if (build.contains(PatchFamily.REEL_DECLUTTER)) {
            reels.addPreference(toggle(context, Settings.HIDE_REEL_CHIPS,
                    L10n.t("Hides prompts and promos under reels, like Remix, Use template, Add yours, Edits, Stars, games, "
                            + "partner apps and outside links. The song label stays.")));
            reels.addPreference(toggle(context, Settings.HIDE_REEL_FOLLOW_BUTTON,
                    L10n.t("The Follow button next to the reel's author. You can still follow them from their profile.")));
            reels.addPreference(toggle(context, Settings.HIDE_VIDEO_SUBSCRIBE_BUTTON,
                    L10n.t("The Subscribe button some authors get there instead, which subscribes with one tap. "
                            + "Follow buttons stay.")));
            reels.addPreference(toggle(context, Settings.HIDE_REEL_SOCIAL_FOOTER,
                    L10n.t("The comment Facebook previews under a reel and the bubbles of friends who reacted. "
                            + "Open the comments to see them all.")));
            reels.addPreference(toggle(context, Settings.HIDE_REEL_THREADS_CARDS,
                    L10n.t("Hides the \"Threads you might like\" card and other Meta promotions between reels. Off by "
                            + "default, since it hasn't been tried on a real account yet.")));
            reels.addPreference(toggle(context, Settings.HIDE_REEL_POST_CARDS,
                    L10n.t("Hides the carousels of posts Facebook puts between reels, like \"Catch up on "
                            + "conversations\" from your groups. Off by default.")));
            // Read as each batch of reels arrives, so a change shows from the next batch.
            reels.addPreference(toggle(context, Settings.FOLLOWED_REELS_ONLY,
                    L10n.t("The Reels tab only shows reels from people and Pages you follow, starting with the next "
                            + "batch Facebook loads. The tab can take longer to fill. Off by default.")));
            // Read as each batch of reels arrives, so a change shows from the next batch (#693).
            reels.addPreference(toggle(context, Settings.HIDE_FEW_LIKE_REELS,
                    L10n.t("The Reels tab leaves out reels with fewer likes than the number below, starting with the "
                            + "next batch Facebook loads. Reels that come without a like count stay. Off by default.")));
            reels.addPreference(HushfacebookPreferenceFragment.likeFloorRow(context));
            reels.addPreference(HushfacebookPreferenceFragment.reelMinimumRow(context, Settings.REEL_VIEW_FLOOR));
            reels.addPreference(HushfacebookPreferenceFragment.reelMinimumRow(context, Settings.REEL_COMMENT_FLOOR));
            // Read as each batch of reels arrives, so a change shows from the next batch (#267).
            reels.addPreference(toggle(context, Settings.HIDE_REEL_PHOTO_POSTS,
                    L10n.t("The Reels tab leaves out the photo posts and text posts Facebook mixes in between the "
                            + "videos, starting with the next batch Facebook loads. Off by default.")));
            reels.addPreference(toggle(context, Settings.REEL_CLEAN_MODE,
                    L10n.t("Opens reels and videos in Facebook's Clean mode, which hides the buttons down the side. You can "
                            + "still leave Clean mode as usual. Off by default, since it hasn't been tried on a real "
                            + "account yet.")));
            // The button goes in the sidebar the reel Download patch builds into.
            if (build.contains(PatchFamily.REEL_DOWNLOAD)) {
                reels.addPreference(toggle(context, Settings.REEL_CLEAN_BUTTON,
                        L10n.t("Adds a Clean mode button to the buttons down the side of a reel. Tap it to hide them, "
                                + "and Clean mode stays on as you swipe. Facebook's own Clean mode button brings them back.")));
            }
            // Back to Clean mode (#519): read as each reel leaves Clean mode, so a change shows from the next one.
            reels.addPreference(cleanReturnRow(context));
            // Asked each frame of a reel's list, so a change shows right away (#519).
            reels.addPreference(toggle(context, Settings.REEL_CLEAN_EXIT_FAINT,
                    L10n.t("Facebook's button for leaving Clean mode shows faint, so the text in the video under it "
                            + "stays readable. It still works when you tap it.")));
            reels.addPreference(toggle(context, Settings.PLAY_REELS_ONCE,
                    L10n.t("A reel stops on its last frame instead of starting over. Tap it to watch again, or swipe to "
                            + "the next one. Feed videos and stories aren't changed. Off by default, since it hasn't "
                            + "been tried on a real account yet.")
                            + " " + L10n.t("A video in the Reels viewer counts as a reel, even one you opened from a feed.")));
            // Asked as each video's audio is picked, so a change shows from the next video.
            reels.addPreference(toggle(context, Settings.ORIGINAL_AUDIO,
                    L10n.t("Reels and videos play with the sound they were made with, not a version Facebook dubbed "
                            + "into your language with Meta AI. Off by default, since it hasn't been tried on a real "
                            + "account yet.")));
            // The pill is built as each reel's footer is, so a change shows from the next reel.
            reels.addPreference(toggle(context, Settings.HIDE_REEL_SEARCH_PILL,
                    L10n.t("Hides the search suggestion under a reel's caption, the magnifier with a question to look up, "
                            + "the one at the top of its comments and the search bar over reels you open from a profile.")));
            // Asked after each layout of the full-screen player, so a change shows right away.
            reels.addPreference(toggle(context, Settings.HIDE_REELS_TAB_TITLE,
                    L10n.t("Takes the word Reels off the top of the Reels tab. The buttons beside it stay.")));
            reels.addPreference(toggle(context, Settings.HIDE_VIEWER_BACK_BUTTON,
                    L10n.t("Takes the Back arrow off the top of a video or reel you open, and Menu off the top of the "
                            + "Reels tab. Your phone's back gesture or button still goes back.")));
            reels.addPreference(toggle(context, Settings.HIDE_VIEWER_TOP_BUTTONS,
                    L10n.t("Takes Search and the button next to it off the top of a video or reel you open, and off the "
                            + "Reels tab. Back and Menu stay, and so does More at the bottom of the side buttons, where "
                            + "Download is.")));
            // Read as the Reels tab first asks for its resources, so its row says to restart (#649).
            reels.addPreference(reelsTextSizeRow(context));
            // Burn-in guard (#288): read on each pass, so a change shows right away.
            reels.addPreference(burnInGuardRow(context));
            reels.addPreference(burnInWaitRow(context));
            reels.addPreference(burnInLevelRow(context));
            reels.addPreference(toggle(context, Settings.BURN_IN_STAY_DIM,
                    L10n.t("Once Burn-in guard fades the buttons, they stay faded on Reels whatever you tap or swipe, "
                            + "the next reel too. They still work. Leaving Reels brings them back.")));
            reels.addPreference(toggle(context, Settings.BURN_IN_TAP_BACK,
                    L10n.t("Once Burn-in guard fades the buttons, a tap on the video brings them back without pausing "
                            + "it. The next tap pauses as usual.")));
            reels.addPreference(toggle(context, Settings.BURN_IN_FADE,
                    L10n.t("The buttons, caption and bars fade out slowly as they dim and fade back in when they "
                            + "return, rather than changing at once.")));
            // The gray needs the reel's player on a TextureView, a Turn off HDR brightness hook that
            // works as each player is built, and the screen stays in color over one that isn't, so
            // it starts from the next reel.
            if (build.contains(PatchFamily.HDR_BRIGHTNESS)) {
                reels.addPreference(toggle(context, Settings.GRAY_REELS,
                        L10n.t("Reels and their buttons show in black and white, which makes them easier to put down. "
                                + "Your feed, stories, photos and chats keep their colors. It starts from the next reel, "
                                + "and Reels use a little more battery.")));
                reels.addPreference(grayOverRow(context));
                reels.addPreference(toggle(context, Settings.REELS_MINUTES,
                        L10n.t("A small label at the top of Reels shows the minutes you've watched. "
                                + "Time on other tabs doesn't count, and 15 minutes away starts it over.")));
            }
            // The sidebar buttons are built as each reel is, so a change shows from the next reel.
            reels.addPreference(toggle(context, Settings.HIDE_REEL_COUNTS,
                    L10n.t("Takes the numbers away from under a reel's Like, Comment and Share icons. "
                            + "The icons stay where they are. A change shows from the next reel.")));
            reels.addPreference(toggle(context, Settings.SHORT_REEL_COUNTS,
                    L10n.t("Writes big numbers under a reel's Like, Comment and Share icons short: 43.8K for 43,878 "
                            + "and 1.2M for 1,234,567. Hide counts on reels overrules it. A change shows from the next reel.")));
            reels.addPreference(toggle(context, Settings.SHORT_REEL_COUNTS_WHOLE,
                    L10n.t("With Short counts on reels on, leaves out the decimal: 43K for 43,878, and for Facebook's "
                            + "own 43.8K too. A change shows from the next reel."))
                    .needs(Settings.SHORT_REEL_COUNTS));
            reels.addPreference(toggle(context, Settings.REEL_BUTTON_ROW,
                    L10n.t("Moves the buttons beside a reel into a row above the caption. They stay on the side if there isn't room.")));
            reels.addPreference(toggle(context, Settings.REEL_BUTTON_ACCENT,
                    L10n.t("Uses your accent color for the buttons on reels and their counts. Works in a row or on the side.")));
            reels.addPreference(toggle(context, Settings.HIDE_REEL_SAVE_BUTTON,
                    L10n.t("Takes the Save button off the side of reels. The buttons above it move down. "
                            + "A change shows from the next reel.")));
            reels.addPreference(toggle(context, Settings.HIDE_REEL_WHATSAPP_BUTTON,
                    L10n.t("Hides the WhatsApp button beside reels and videos. WhatsApp stays in the Share menu. "
                            + "A change shows from the next video.")));
            for (BooleanSetting hide : new BooleanSetting[] {Settings.HIDE_REEL_LIKE_BUTTON,
                    Settings.HIDE_REEL_COMMENT_BUTTON, Settings.HIDE_REEL_REPOST_BUTTON, Settings.HIDE_REEL_SHARE_BUTTON}) {
                reels.addPreference(toggle(context, hide,
                        L10n.t("Takes this button off the side of reels. The buttons above it move down. "
                                + "A change shows from the next reel.")));
            }
            reels.addPreference(toggle(context, Settings.SHOW_REEL_COMMENT_BUTTON,
                    L10n.t("Keeps the Comment button on reels whose comments are turned off, so you can still read "
                            + "the ones already there. A change shows from the next reel.")));
            reels.addPreference(toggle(context, Settings.LONG_VIDEO_BUTTONS,
                    L10n.t("Brings back Like, Comment, Share and Save on long videos, and shows them from the start on "
                            + "the first reel you open from Saved, where Facebook can hold them back until it ends. "
                            + "A change shows from the next video.")));
            // Facebook 590 draws no date line under a reel's author, so the date only goes after the caption there.
            boolean authorLine = !ReelDeclutter.authorDateMissing();
            reels.addPreference(toggle(context, Settings.SHOW_REEL_POST_DATE, authorLine
                    ? L10n.t("Shows when a reel or a video you open full screen was posted, under the name of "
                            + "who posted it. A change shows from the next reel.")
                    : L10n.t("Shows when a reel or a video you open full screen was posted, at the end of its "
                            + "caption. A change shows from the next reel.")));
            // Asked as each reel's date is worded, so a change shows from the next reel (#357).
            reels.addPreference(reelDateStyleRow(context));
            // Asked as each reel's caption and footer are built, so no restart (#490).
            if (authorLine) {
                reels.addPreference(toggle(context, Settings.REEL_POST_DATE_AFTER_CAPTION,
                        L10n.t("With Show the post date on reels on, puts the date at the end of the caption instead of "
                                + "under the name, where the song and other labels crowd it. A change shows from the next reel.")));
            }
            reels.addPreference(toggle(context, Settings.HIDE_REEL_NEW_FOR_YOU,
                    L10n.t("Takes \"New for you\", and other reasons Facebook gives for showing you a reel, off the line "
                            + "under its author, so the date and the song show right away. A change shows from the next reel.")));
            reels.addPreference(toggle(context, Settings.HIDE_REEL_SOUND_BUTTON,
                    L10n.t("Takes the speaker button off the bottom of the side of reels. "
                            + "A change shows from the next reel.")));
            reels.addPreference(toggle(context, Settings.REEL_SPEAKER_ABOVE_MENU,
                    L10n.t("Puts the speaker button in the side column of reels, right above the three dots. "
                            + "A change shows from the next reel.")));
            reels.addPreference(toggle(context, Settings.VIDEO_SPEAKER_ABOVE_PLAY,
                    L10n.t("Puts the speaker button right above the play button, with the other buttons you get "
                            + "when you tap a reel. A change shows from the next reel.")));
            reels.addPreference(toggle(context, Settings.HIDE_VIDEO_BUTTON_CIRCLES,
                    L10n.t("Takes the gray circle off the play, skip and speaker buttons over a paused reel or "
                            + "video. A change shows from the next video.")));
            reels.addPreference(toggle(context, Settings.HIDE_VIDEO_SKIP_BUTTONS,
                    L10n.t("Takes the rewind and forward buttons away from beside the play button. "
                            + "A double tap on either side still skips. A change shows from the next video.")));
            // The audio line is one of the chips, built as each reel's footer is.
            reels.addPreference(toggle(context, Settings.HIDE_REEL_AUDIO_LINE,
                    L10n.t("Takes the line with the reel's sound, \"Original audio\" or a song, off the bottom of "
                            + "reels. Other info stays. A change shows from the next reel.")));
            // Asked each time Facebook hands out a reel's attributions, which the label is drawn from.
            reels.addPreference(toggle(context, Settings.HIDE_REEL_AI_LABEL,
                    L10n.t("Takes the \"AI content\" or \"AI info\" label off reels Facebook marks as made with AI. "
                            + "A change shows from the next reel.")));
            // Asked with the AI label, and as each reel's chips are built.
            reels.addPreference(toggle(context, Settings.HIDE_REEL_SUPPORT_LABEL,
                    L10n.t("Takes the \"Show your support\" label off reels and Watch videos, under the caption. "
                            + "Other labels stay. A change shows from the next reel.")));
            // Asked each time a reel's caption is built, collapsed or open.
            reels.addPreference(toggle(context, Settings.HIDE_REEL_HASHTAGS,
                    L10n.t("Takes the hashtags off reel captions, like the block of tags at the end. A hashtag "
                            + "that's part of a sentence stays. A change shows from the next reel.")));
            // Asked each time a video stalls long enough for the message, so a change shows right away.
            reels.addPreference(toggle(context, Settings.HIDE_SLOW_CONNECTION_MESSAGE,
                    L10n.t("Stops the \"This is taking a while\" message about your network connection when a video "
                            + "or GIF is slow to load. It keeps loading as before.")));
            // Asked as each video opened from the feed looks up the next one, as the bar is drawn and
            // as the player measures the room it keeps for the bar.
            reels.addPreference(toggle(context, Settings.HIDE_UP_NEXT,
                    L10n.t("Takes the UP NEXT bar with the next video off the bottom of a video you open from the "
                            + "feed, and the empty space kept for it, so the seek bar stays at the bottom. A change "
                            + "shows from the next video you open.")));
            // Asked as the pill draws, so a change shows from the next video (#394).
            reels.addPreference(toggle(context, Settings.HIDE_REEL_FULLSCREEN_PILL,
                    L10n.t("Takes the Fullscreen button off the space under a wide video in Reels. "
                            + "A change shows from the next video.")));
            // Asked as a feed or search video's player adds its buttons, so a change shows from the next video (#478).
            reels.addPreference(toggle(context, Settings.HIDE_FEED_VIDEO_BUTTONS,
                    L10n.t("Takes the full-screen and picture-in-picture buttons off videos that play in the feed "
                            + "and in search results, like a live video that has ended. A change shows from the next video.")));
            // Asked as a feed video's player asks for more and as its Up next is looked up, so a change
            // shows from the next feed video (#681).
            reels.addPreference(toggle(context, Settings.FEED_VIDEOS_ALONE,
                    L10n.t("A video you tap in the feed opens full screen by itself, one video at a time. There's "
                            + "nothing to swipe to after it, and no Up next video plays when it ends. The Reels tab "
                            + "keeps scrolling. Off by default, since it hasn't been tried on a real account yet.")));
            // Asked as a shared reel's viewer opens and asks for more, so a change shows from the next one (#421).
            reels.addPreference(toggle(context, Settings.SHARED_REELS_ALONE,
                    L10n.t("A reel you open from a link in another app or from a chat plays by itself, with no "
                            + "reels to swipe to after it.")));
            // Asked as a shared reel's viewer posts the Add friend sheet, so a change shows from the next one (#486).
            reels.addPreference(toggle(context, Settings.HIDE_SHARED_REEL_FRIEND_SHEET,
                    L10n.t("Opening a reel from someone who isn't your friend yet no longer pops up a sheet asking "
                            + "you to add them. A change shows from the next shared reel.")));
            // Asked as Watch again is tapped, so a change shows on the next tap (#403).
            reels.addPreference(toggle(context, Settings.WATCH_AGAIN_IN_PLACE,
                    L10n.t("Watch again at the end of a feed video plays it again right there, instead of "
                            + "opening it in Reels.")));
            // Asked as a video in Saved is tapped, so a change shows on the next tap (#404).
            reels.addPreference(toggle(context, Settings.SAVED_VIDEOS_IN_PLAYER,
                    L10n.t("A video you tap in Saved plays in the video player instead of Reels, where the next "
                            + "swipe is a suggested reel.")));
            reels.addPreference(toggle(context, Settings.SAVED_COLLECTIONS_AZ,
                    L10n.t("When you save a post or reel, show your collections in alphabetical order. Facebook can still suggest one at the top.")));
            // Asked as a reel opened from Saved ends or is swiped (#404).
            reels.addPreference(toggle(context, Settings.SAVED_VIDEOS_IN_ORDER,
                    L10n.t("A video you open from Saved goes on to the next one in Saved when it ends or when you "
                            + "swipe up, instead of a suggested reel. Swipe down to go back one.")));
            // Asked as each saved video ends (#404).
            reels.addPreference(toggle(context, Settings.SAVED_VIDEOS_STAY_ON_END,
                    L10n.t("A saved video that ends stays on screen instead of opening the next one. Swipe up when "
                            + "you want the next.")));
            // Asked as the row reaches each saved post (#404).
            reels.addPreference(toggle(context, Settings.SAVED_POSTS_IN_ROW,
                    L10n.t("A saved post in the row stays on screen instead of being skipped. Swipe up past its end "
                            + "for the next saved video, or down past its top for the one before.")));
            // Asked as each swipe on a saved post starts (#721).
            reels.addPreference(toggle(context, Settings.SAVED_POSTS_SLIDE,
                    L10n.t("With Show saved posts in the row on, a swipe up or down on a saved post goes straight to "
                            + "the next saved item or the one before, even on a long post you could still scroll."))
                    .needs(Settings.SAVED_POSTS_IN_ROW));
            // Asked as a reel opened from a Reels row in the feed is swiped (#599).
            reels.addPreference(toggle(context, Settings.FEED_REELS_ROW_IN_ORDER,
                    L10n.t("A reel you open from a Reels row in your feed goes on to the next one in that row when you "
                            + "swipe up, instead of a suggested reel. Swipe down to go back one.")));
            // Asked before each next video, so a change shows from the next one (#427).
            reels.addPreference(toggle(context, Settings.SKIP_STILL_WATCHING,
                    L10n.t("Reels and videos keep going to the next one without pausing to ask if you're still "
                            + "watching.")));
            // Asked each time a player view is sized, so a change shows on the next reel (#453). A
            // pinch on a reel shows it whole or fills it while this is on (#466).
            reels.addPreference(toggle(context, Settings.FILL_REELS,
                    L10n.t("Reels and full-screen videos that would leave black bars fill the screen instead, with "
                            + "a little cut off the edges. Pinch in on a reel to see all of it, or pinch out to fill "
                            + "it again.")));
            // Asked each time a player view is sized, like the switch above, which it needs (#571).
            reels.addPreference(toggle(context, Settings.FILL_EVERY_REEL,
                    L10n.t("With Fill the screen with reels on, every reel fills the screen, even when that cuts a lot "
                            + "off the edges. Made for foldables and tablets, where most reels would keep their bars.")));
            // Read on each look, so a change shows within moments (#799).
            reels.addPreference(toggle(context, Settings.REEL_AMBIENT,
                    L10n.t("The black bars around a reel or full-screen video that doesn't fill the screen show a soft, "
                            + "dimmed copy of its colors instead. The whole picture stays.")));
            reels.addPreference(toggle(context, Settings.PINCH_HIDE_REEL_DETAILS,
                    L10n.t("Spread two fingers to hide this reel's buttons and caption. Pinch them together to bring "
                            + "both back. With Pinch to zoom reels on, spreading zooms, so pinch together to hide them "
                            + "and again to bring them back. Fill the screen with reels takes priority.")));
            // Asked as each tile of the feed's Reels row is drawn, so a change shows on the next tiles.
            reels.addPreference(toggle(context, Settings.PLAY_FEED_REELS_WHOLE,
                    L10n.t("The reels in your feed's Reels row play from the start and keep going, instead of "
                            + "repeating a second or two. Tiles drawn after a change pick it up.")));
            // Asked as each feed reel's frame is shaped, so a change shows on the next reels (#581), and
            // as the viewer a feed reel opens in places it (#688).
            reels.addPreference(toggle(context, Settings.UNCROPPED_FEED_REELS,
                    L10n.t("Reels in your feed show the whole picture at their own shape, instead of cut down to "
                            + "Facebook's frame. A reel you open from the feed sits evenly between the status bar "
                            + "and the comment box. Reels drawn after a change pick it up. A reel or video shared "
                            + "into a story shows whole too, when its shape is far from the story's.")));
        }
        // Hide profile pictures' reel half, read as each reel's author line is drawn (#633).
        if (build.contains(PatchFamily.PROFILE_PICTURES) && reelPicturesInBuild()) {
            reels.addPreference(toggle(context, Settings.HIDE_REEL_PROFILE_PICTURES,
                    L10n.t("Takes the profile picture off the bottom of reels, so the author's name starts where the "
                            + "picture was. A change shows from the next reel.")));
            reels.addPreference(HushfacebookPreferenceFragment.reelPictureSizeRow(context));
        }
        if (build.contains(PatchFamily.PROFILE_PICTURES) && reelSquareInBuild()) {
            reels.addPreference(toggle(context, Settings.SQUARE_REEL_PROFILE_PICTURES,
                    L10n.t("Draws the profile picture at the bottom of reels as a rounded square, the shape Facebook "
                            + "gives a Page's picture, with its story or LIVE ring to match. A change shows from the next reel.")));
        }
        // Show full post text's reel half, a switch of its own since #398, read as each caption starts.
        if (build.contains(PatchFamily.FULL_POST_TEXT)) {
            reels.addPreference(toggle(context, Settings.SHOW_FULL_REEL_CAPTIONS,
                    L10n.t("Long captions on reels show all of their text right away. Tap the caption to fold it back. "
                            + "A change shows from the next reel.")));
        }
        // Fold long text's reel half, a list of its own since #506, read as each caption is measured.
        if (build.contains(PatchFamily.FOLD_LONG_TEXT)) {
            reels.addPreference(HushfacebookPreferenceFragment.foldReelCaptionsRow(context));
        }
        if (build.contains(PatchFamily.FULL_POST_TEXT)) {
            // Read as each reel's name is laid out, through Show full names' hook, which tells a reel's
            // header apart through the reel names' hook (#649).
            if (reelNamesInBuild() && fullNamesInBuild()) {
                reels.addPreference(toggle(context, Settings.SHOW_FULL_REEL_NAMES,
                        L10n.t("A long name at the bottom of a reel wraps onto the next line instead of ending in \"...\". "
                                + "A change shows from the next reel.")));
            }
            // Asked as each reel caption is built, so a change shows on the next caption (#419).
            if (captionBackdropInBuild()) {
                reels.addPreference(toggle(context, Settings.DIM_OPEN_REEL_CAPTIONS,
                        L10n.t("An open reel caption sits on a dark box, like subtitles, so it's easy to read over a "
                                + "bright video. A change shows from the next reel.")));
                // The folded caption's box, from the same hook (#472).
                reels.addPreference(toggle(context, Settings.DIM_FOLDED_REEL_CAPTIONS,
                        L10n.t("A folded reel caption, the short one with more at the end, sits on the same dark box. "
                                + "Turn on both to box every caption. A change shows from the next reel.")));
            }
            // Asked as each reel's name is built (#490).
            if (reelNamesInBuild()) {
                reels.addPreference(toggle(context, Settings.DIM_REEL_NAMES,
                        L10n.t("The name at the bottom of a reel, with the date and details under it, sits on the same "
                                + "dark box, so it's easy to read over a bright video. A change shows from the next reel.")));
            }
            // The same hook, for a feed post's header drawn over its video (#533).
            if (feedVideoNamesInBuild()) {
                reels.addPreference(toggle(context, Settings.DIM_FEED_VIDEO_NAMES,
                        L10n.t("When a video in your feed has the poster's name on top of the video, that name and the "
                                + "date under it sit on the same dark box. A change shows on the posts drawn after it.")));
            }
            // Every box's look, story names' included, read as each box is made (#490).
            if (captionBackdropInBuild() || reelNamesInBuild() || storyNamesInBuild() || feedVideoNamesInBuild()) {
                reels.addPreference(HushfacebookPreferenceFragment.boxDarknessRow(context));
                reels.addPreference(toggle(context, Settings.SOFT_TEXT_BOXES,
                        L10n.t("The dark boxes fade out at their edges instead of ending sharp. A change shows from the "
                                + "next reel or story.")));
            }
        }
        if (build.contains(PatchFamily.REEL_WATCH_HISTORY)) {
            // Facebook brings watched reels back once it can't hear about them; the switch that keeps them out is named (#783).
            String keepOut = build.contains(PatchFamily.SEEN_POSTS) && build.contains(PatchFamily.REEL_DECLUTTER)
                    ? " " + L10n.f("Turn on %1$s in News feed to keep them out of Reels.",
                            L10n.isolate(SwitchLabels.title(Settings.SEEN_POSTS_IN_REELS)))
                    : "";
            reels.addPreference(toggle(context, Settings.DONT_SEND_REEL_WATCH_HISTORY,
                    L10n.t("Stops sending Facebook your list of watched reels, and where you stopped in each video and "
                            + "how long you watched it. Facebook ranks your feed with these, so videos you've watched may "
                            + "come back.") + keepOut));
            // Read each time Facebook puts the message together, so a live already playing is left out too (#722).
            reels.addPreference(toggle(context, Settings.WATCH_LIVES_UNCOUNTED,
                    L10n.t("Leaves live videos out of the message Facebook counts viewers with, so the viewer count may be "
                            + "missing on lives you watch. Commenting or reacting still shows you. The host's own viewer "
                            + "list hasn't been checked yet, so you may still be on it.")));
        }
        if (build.contains(PatchFamily.NEWEST_REELS_FIRST)) {
            Preference sort = toggle(context, Settings.NEWEST_REELS_FIRST,
                    L10n.t("The Reels tab plays the reels Facebook has loaded for you in the order picked below, instead "
                            + "of its own pick. It can't fetch more, and reels already placed stay put. Off by default, "
                            + "since it hasn't been tried on a real account yet."));
            // Its title was Newest reels first until it sorted by likes and plays too (#134).
            SettingsRows.alias(sort, L10n.t("Newest reels first"));
            reels.addPreference(sort);
            reels.addPreference(reelsOrderRow(context));
            reels.addPreference(toggle(context, Settings.PROFILE_REELS_MOST_VIEWED,
                    L10n.t("A profile's Reels tab lists its most viewed reels first instead of the newest. Off keeps "
                            + "Facebook's order. Only the reels the tab has loaded are sorted, and a reel with no view count "
                            + "stays after the rest.")));
            reels.addPreference(toggle(context, Settings.PROFILE_REELS_SORT_BUTTONS,
                    L10n.t("A profile's Reels tab gets Facebook's own Latest, Most popular and Oldest buttons above its reels, "
                            + "so you can change the order right there. Facebook sorts all of the profile's reels, not "
                            + "only the ones loaded.")));
        }
        subheading(reels, L10n.t("Video controls"));
        if (build.contains(PatchFamily.DOUBLE_TAP_LIKE)) {
            reels.addPreference(toggle(context, Settings.TURN_OFF_DOUBLE_TAP_LIKE,
                    L10n.t("A double tap on a reel, a video or a photo in the feed no longer likes it or shows a heart. "
                            + "A single tap and the Like button work as before.")));
        }
        if (build.contains(PatchFamily.ASK_BEFORE_LIKE)) {
            // Read on each tap, so a change shows on the next one.
            reels.addPreference(toggle(context, Settings.ASK_BEFORE_LIKING_REELS,
                    L10n.t("A tap on Like beside a reel asks first, and only Continue likes or unlikes it.")));
            reels.addPreference(toggle(context, Settings.ASK_BEFORE_FOLLOWING_REELS,
                    L10n.t("A tap on Follow beside a reel's author asks first, and only Continue follows or unfollows.")));
        }
        if (build.contains(PatchFamily.DOUBLE_TAP_SKIP)) {
            // Read as each player is set up, so a change shows on the next reel or video.
            reels.addPreference(toggle(context, Settings.DOUBLE_TAP_SKIP,
                    L10n.t("A double tap on the left or right edge of a reel or video skips back or forward 10 seconds, "
                            + "or 5 on one under 30 seconds. A double tap in the middle works as before.")));
            // Read on each skip, so a change shows on the next one.
            reels.addPreference(toggle(context, Settings.HIDE_SKIP_SECONDS,
                    L10n.t("A double tap on the edge still skips, but the +5s or -10s over the reel or video stays "
                            + "hidden. It also works when Facebook turned the skip on for you.")));
        }
        if (build.contains(PatchFamily.TAP_SHOWS_CONTROLS)) {
            // Read on each tap, so a change shows on the next one.
            reels.addPreference(toggle(context, Settings.TAP_SHOWS_CONTROLS,
                    L10n.t("A tap on a playing reel shows its controls while it keeps playing, and a second tap hides "
                            + "them. The button in the middle still pauses.")));
        }
        if (build.contains(PatchFamily.REEL_GESTURES)) {
            reels.addPreference(toggle(context, Settings.DOUBLE_TAP_OPENS_COMMENTS,
                    L10n.t("A double tap on a reel opens its comments instead of liking it. Turn off double tap to like "
                            + "still wins when it's on. Off by default, since it hasn't been tried on a real account yet.")));
            reels.addPreference(toggle(context, Settings.LONG_PRESS_OPENS_COMMENTS,
                    L10n.t("Holding a reel opens its comments instead of Facebook's long-press menu or the 2x hold. The "
                            + "reel's more button still opens that menu. Holding a feed post's photo or the line with its "
                            + "name opens that post's comments, and holding its text or a profile picture works as before. "
                            + "Off by default, since it hasn't been tried on a real account yet.")));
            // Read as each touch comes, so no restart (#721).
            reels.addPreference(toggle(context, Settings.DOUBLE_TAP_FEED_COMMENTS,
                    L10n.t("A double tap on a feed post's photo or video opens its comments. A single tap still opens "
                            + "it, a moment later, since it waits to see whether a second tap comes. Double tap to skip "
                            + "on feed videos and Tap shows a pause button on feed videos keep a video's taps when "
                            + "they're on. Off by default, since it hasn't been tried on a real account yet.")));
        }
        if (build.contains(PatchFamily.KEEP_REEL_SPEED)) {
            reels.addPreference(toggle(context, Settings.KEEP_REEL_SPEED,
                    L10n.t("A playback speed you pick in a reel's menu stays for the next reels, after a restart too, "
                            + "until you pick another. Off, every reel starts at normal speed.")));
            reels.addPreference(toggle(context, Settings.KEEP_VIDEO_SPEED,
                    L10n.t("The speed you pick in a feed or Watch video's menu carries over to the next videos. Reels keep "
                            + "their own speed. Off by default, since it hasn't been tried on a real account yet.")));
            reels.addPreference(toggle(context, Settings.FASTER_REEL_SPEEDS,
                    L10n.t("Adds 2.5x and 3x to the speed menu of reels and of feed and Watch videos, for watching "
                            + "faster.")));
            reels.addPreference(toggle(context, Settings.SLOWER_REEL_SPEEDS,
                    L10n.t("Adds 0.1x and 0.25x to the speed menu of reels and of feed and Watch videos, for slowing down a "
                            + "fast moment.")));
            reels.addPreference(toggle(context, Settings.SPEED_ON_REPLAYS,
                    L10n.t("A live video that has ended gets Playback speed in its gear menu, like other videos. "
                            + "Videos that are still live, and ads, keep Facebook's menu.")));
            if (build.contains(PatchFamily.VIDEO_DOWNLOAD)) {
                reels.addPreference(toggle(context, Settings.POST_MENU_SPEED,
                        L10n.t("A feed or Watch video's 3-dot menu gets Playback speed, from 0.5x to 3x, live videos "
                                + "too. Off by default, since it hasn't been tried on a real account yet.")));
                reels.addPreference(toggle(context, Settings.POST_MENU_SPEED_ON_TOP,
                        L10n.t("Puts Playback speed on the menu's first page, with Save and Report, so it's one tap "
                                + "away. Off, it stays under More options.")));
            }
        }
        if (build.contains(PatchFamily.REEL_HOLD)) {
            reels.addPreference(toggle(context, Settings.HOLD_REEL_FOR_2X,
                    L10n.t("Holding a reel plays it at double speed until you let go, in place of Facebook's long-press "
                            + "menu. The reel's more button still opens that menu.")));
            reels.addPreference(toggle(context, Settings.HOLD_REEL_RIGHT_EDGE,
                    L10n.t("With the switch above on, only a hold on the right third of a reel plays it at double "
                            + "speed. Hold anywhere else and Facebook's long-press menu opens.")));
            // Asked as each hold starts, so a change shows from the next hold.
            reels.addPreference(toggle(context, Settings.HOLD_REEL_LOCK,
                    L10n.t("With Hold a reel for 2x on, pull down while you hold a reel and let go to keep it at 2x. "
                            + "Tap the reel to go back. Swiping to another reel puts the speed back too.")));
            reels.addPreference(toggle(context, Settings.HOLD_FEED_VIDEO_FOR_2X,
                    L10n.t("Holding a video in the feed or in Watch plays it at double speed until you let go. Pull down "
                            + "before you let go to keep it at 2x, then tap the video to go back. It works without the "
                            + "switches above.")));
            reels.addPreference(toggle(context, Settings.HIDE_2X_LOCK_HINT,
                    L10n.t("Holding a video for 2x shows the plain 2x pill, without the \"Pull down to lock 2x speed\" "
                            + "hint. Pulling down still locks it. It works without the switches above.")));
            reels.addPreference(toggle(context, Settings.HIDE_2X_POPUPS,
                    L10n.t("Holding a video for 2x shows no pill at all, so no \"Speed: 2x\", \"Release to lock\" or "
                            + "\"Locked at 2x speed\", and feed videos drop the \"2x speed\" tip. The hold and the lock still work.")));
        }
        if (build.contains(PatchFamily.REEL_DOWNLOAD)) {
            subheading(reels, L10n.t("Saving reels"));
            reels.addPreference(toggle(context, Settings.DOWNLOAD_REELS, null));
            reels.addPreference(toggle(context, Settings.SHOW_REEL_DOWNLOAD_BUTTON,
                    L10n.t("Add a Download button to reels, using your download quality. Off or paused, Facebook's own buttons return."))
                    .needs(Settings.DOWNLOAD_REELS));
            reels.addPreference(toggle(context, Settings.QUEUE_REEL_SAVES,
                    L10n.t("Each reel you tap Download on joins a queue that saves one reel at a time in the background. "
                            + "Pause or cancel it from its notification or from Downloads here. A reel already in the queue is "
                            + "skipped, and one that fails gets one more try. The queue lasts until Facebook closes. "
                            + "Hold Download to save that reel and the ones after it, 10 to 150 at a time."))
                    .needs(Settings.DOWNLOAD_REELS));
            reels.addPreference(toggle(context, Settings.REEL_CAST_BUTTON,
                    L10n.t("Adds a cast button to reels, under Download. It hands the reel to a casting app you have, such as Web Video Caster, which sends it to your TV.")));
            reels.addPreference(toggle(context, Settings.REEL_NOT_INTERESTED_BUTTON,
                    L10n.t("Adds a Not interested button beside reels. It does what Facebook's own Not interested does "
                            + "when you hold a reel down, Undo included.")));
            reels.addPreference(toggle(context, Settings.COPY_REEL_CAPTION,
                    L10n.t("A reel's More menu gets Copy caption, which copies the whole caption, even the part behind See more.")));
        }
    }

    /** Video and audio, whose route is still Playback, its earlier name. */
    static void playback(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        if (build.contains(PatchFamily.TAP_TO_PLAY) || build.contains(PatchFamily.RESUME_LONG_VIDEOS)
                || build.contains(PatchFamily.FRAME_STEP)
                || build.contains(PatchFamily.PLAYBACK_QUALITY) || build.contains(PatchFamily.PICTURE_IN_PICTURE)
                || build.contains(PatchFamily.BACKGROUND_PLAY) || build.contains(PatchFamily.HDR_BRIGHTNESS) || build.contains(PatchFamily.SKIP_SILENCE)
                || build.contains(PatchFamily.KEEP_FEED_VIDEOS_MUTED) || build.contains(PatchFamily.PROGRESS_BAR)
                || build.contains(PatchFamily.VIDEO_BUFFER) || build.contains(PatchFamily.AUDIO_DELAY)) {
            PreferenceCategory playback = category(screen, L10n.t("Video and audio"));
            subheading(playback, L10n.t("Autoplay and resume"));
            if (build.contains(PatchFamily.TAP_TO_PLAY)) {
                playback.addPreference(toggle(context, Settings.TAP_TO_PLAY,
                        L10n.t("Videos, reels and music wait for your tap instead of playing by themselves. Facebook's own "
                                + "Autoplay setting shows Off while this is on.")));
                playback.addPreference(toggle(context, Settings.TAP_TO_PLAY_REELS_AFTER_FIRST,
                        L10n.t("With the switch above on, after you play one reel, the reels you swipe to play on their own. The "
                                + "feed and Watch always wait.")));
                // Asked at each story video's start, so it applies to the next story you open.
                playback.addPreference(toggle(context, Settings.TAP_TO_PLAY_STORIES,
                        L10n.t("Video stories don't start by themselves. Touch and hold a story, then let go, to play it. "
                                + "Works with Tap to play on or off.")));
                // Asked at each start, so it applies to the next video that tries to play in search.
                playback.addPreference(toggle(context, Settings.TAP_TO_PLAY_SEARCH,
                        L10n.t("Videos in search results don't start by themselves. Tap one to play it. "
                                + "Works with Tap to play on or off.")));
                // Asked at each pause, so it applies the next time a reel's menu opens.
                playback.addPreference(toggle(context, Settings.KEEP_REELS_PLAYING_UNDER_MENU,
                        L10n.t("A reel keeps playing while you look through its three-dot menu, instead of pausing until "
                                + "you close it. Works with Tap to play on or off.")));
                playback.addPreference(toggle(context, Settings.INLINE_FEED_VIDEO_CONTROLS,
                        L10n.t("Adds a play/pause button to feed videos. Tap the video itself to open it full screen. Ads keep their own controls. "
                                + "With Tap to play on too, Facebook's own Autoplay setting stays as you set it so the button can show, and videos still wait for your tap.")));
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_FULL_PLAYER_BUTTON,
                        L10n.t("Adds a button to feed videos that opens the video in Facebook's own full player, with all its controls. "
                                + "Live videos get it too. With Tap to play on, it needs Inline feed video controls on too.")));
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_FULL_PLAYER_CORNER,
                        L10n.t("Puts a feed video's full player button in its bottom corner, next to Facebook's speaker button, which moves over to make room. "
                                + "Live videos, and videos without Facebook's speaker, keep it up with the other buttons. "
                                + "Needs Full player button on feed videos on.")));
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_SKIP_BUTTONS,
                        L10n.t("Adds buttons to feed videos that jump back or ahead 10 seconds, like Facebook's own player has. "
                                + "Live videos and ads keep their own controls. With Tap to play on, it needs Inline feed video controls on too.")));
                // Asked at each press, so it applies to the next tap.
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_DOUBLE_TAP_SKIP,
                        L10n.t("Double tap the right side of a playing feed video to jump ahead 10 seconds, or the left side to go back 10. "
                                + "Keep tapping to go further. Live videos work too when they can be rewound. "
                                + "One tap on a side still opens the video, a moment later than usual. "
                                + "With Tap to play on, it needs Inline feed video controls on too.")));
                // Asked at each press, so it applies to the next tap.
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_TAP_SHOWS_PAUSE,
                        L10n.t("Tapping a feed video shows a pause button in its middle and the video keeps playing, "
                                + "so a tap doesn't open it in Reels. Tap the button to pause or play. "
                                + "Tap the video again while the button shows to open it. Ads keep their own controls. "
                                + "With Tap to play on, it needs Inline feed video controls on too.")));
                // Hold a reel for 2x's patch reaches the player's speed, which the button reads and sets.
                if (build.contains(PatchFamily.REEL_HOLD)) {
                    playback.addPreference(toggle(context, Settings.FEED_VIDEO_SPEED_BUTTON,
                            L10n.t("Adds a button to feed videos that shows their speed. Each tap moves to the next one: 1x, 1.25x, 1.5x, 2x, then 0.5x. "
                                    + "Live videos and ads keep their own controls. With Tap to play on, it needs Inline feed video controls on too.")
                                    + " " + L10n.t("Facebook's full screen player gets it too, at its top right. "
                                    + "With Keep the video speed on, the speed you pick stays for the next videos.")
                                    + " " + L10n.t("So does the screen a feed video opens in when you tap it.")));
                }
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_SEEK_BAR,
                        L10n.t("Shows a bar along the bottom of a feed video. Drag it and let go to jump to that point. Live videos and ads keep their own controls. "
                    + "With Tap to play on, it needs Inline feed video controls on too.")));
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_SEEK_BAR_FADE,
                        L10n.t("While a feed video plays, its seek bar and Facebook's speaker button fade a few seconds after it starts or you last touch them. "
                                + "Touch the bar or pause the video and they come back. Needs Seek bar on feed videos on.")));
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_SEEK_BAR_LOWER,
                        L10n.t("Moves a feed video's seek bar closer to the bottom edge, along with Facebook's speaker and tagged people buttons. "
                                + "Needs Seek bar on feed videos on.")));
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_SEEK_BAR_EDGE,
                        L10n.t("Puts a feed video's seek bar right on its bottom edge, so it's out of the way while you scroll. "
                                + "Facebook's speaker and tagged people buttons move up to sit above it. "
                                + "Wins over Lower the seek bar and speaker. Needs Seek bar on feed videos on.")));
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_SEEK_BAR_THIN,
                        L10n.t("Shows a feed video's seek bar as a thin line right on its bottom edge, like Instagram's, with no dot until you drag it. "
                                + "Live videos get it too while they can be rewound. Let go at the far right end to go back to live. "
                                + "Facebook's speaker and tagged people buttons move up to sit above it. Needs Seek bar on feed videos on.")));
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_SEEK_BAR_FLAT_DRAG,
                        L10n.t("While you drag the thin line, it stays on the video's bottom edge like Instagram's, "
                                + "with the time in the middle, instead of rising into the full bar with a time bubble. "
                                + "Needs Thin line seek bar on.")));
                // Asked as each touch on the bar starts (#650).
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_SEEK_BAR_SIDEWAYS,
                        L10n.t("A swipe up or down that starts on a feed video's seek bar scrolls the feed, and the bar "
                                + "only rises and moves the video once you drag sideways. A tap on the bar still jumps there. "
                                + "Needs Seek bar on feed videos on.")));
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_SEEK_BAR_TIMES,
                        L10n.t("Shows how far into a feed video you are at the left end of its seek bar, and how much is left at the right end. "
                                + "Needs Seek bar on feed videos on.")));
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_SEEK_BAR_LENGTH,
                        L10n.t("Shows a feed video's full length at the right end of its seek bar, in place of the time left. "
                                + "Needs Times on the seek bar on.")));
                playback.addPreference(toggle(context, Settings.FEED_VIDEO_SEEK_BAR_TIMES_TOGETHER,
                        L10n.t("Shows a feed video's time so far and its length together at the left end of its seek bar, "
                                + "like 0:03 / 2:27, in place of one at each end. Needs Times on the seek bar on.")));
                // The tap hands over the file the video patch's player record found.
                if (build.contains(PatchFamily.VIDEO_DOWNLOAD)) {
                    playback.addPreference(toggle(context, Settings.FEED_VIDEO_CAST_BUTTON,
                            L10n.t("Adds a cast button to feed videos. It hands the video to a casting app you have, such as Web Video Caster, which sends it to your TV. Facebook has no casting of its own anymore.")));
                }
                // Asked as the full screen player sets each video up, so it applies to the next one you open.
                playback.addPreference(toggle(context, Settings.CENTER_FULL_SCREEN_VIDEOS,
                        L10n.t("Videos you open full screen, from a comment or a link, start with their details and comments folded away, "
                                + "so the video sits in the middle of the screen. The arrow under it still brings them back.")));
            }
            if (build.contains(PatchFamily.RESUME_LONG_VIDEOS)) {
                playback.addPreference(toggle(context, Settings.RESUME_LONG_VIDEOS,
                        L10n.t("Videos over two minutes pick up where you left off. Drag the bar to start elsewhere. Short reels, "
                                + "live videos and ads start as usual.")));
                // Asked at each start and each story card, so a change shows from the next one (#183).
                playback.addPreference(toggle(context, Settings.RECENTLY_WATCHED,
                        L10n.t("Keeps a list on this phone of the reels, videos and stories you watch, so you can find one "
                                + "again after the feed refreshes. Nothing leaves your phone.")));
                playback.addPreference(RecentlyWatchedScreen.row(page, context));
                // Usable with recording off too, since what's listed goes on aging.
                playback.addPreference(watchedKeepRow(context));
            }
            subheading(playback, L10n.t("Video quality"));
            if (build.contains(PatchFamily.PLAYBACK_QUALITY)) {
                playback.addPreference(toggle(context, Settings.DEFAULT_PLAYBACK_QUALITY,
                        L10n.t("Play videos, reels and stories at the quality below. A quality picked in a video's own menu still wins.")));
                playback.addPreference(playbackQualityRow(context));
                playback.addPreference(surfaceQualityRow(context, true));
                playback.addPreference(surfaceQualityRow(context, false));
                playback.addPreference(mobileDataQualityRow(context));
            }
            // Asked at each player's start and loading checks, so a change shows within a moment (#526).
            if (build.contains(PatchFamily.VIDEO_BUFFER)) playback.addPreference(videoBufferRow(context));
            if (build.contains(PatchFamily.HDR_BRIGHTNESS)) {
                // Asked as each screen comes to the front, so a change shows from the next one.
                playback.addPreference(toggle(context, Settings.TURN_OFF_HDR_BRIGHTNESS,
                        L10n.t("HDR videos and photos stay at your screen's usual brightness instead of turning it up to "
                                + "full. They keep their resolution.")));
                // Asked as each video's manifest is read, so a change shows from the next new video.
                playback.addPreference(toggle(context, Settings.PREFER_SDR_RENDITIONS,
                        L10n.t("When Facebook also sends an HDR video in SDR at the same size, play that version instead. "
                                + "The screen doesn't brighten and the picture stays as sharp. Works with the switch above "
                                + "on or off.")));
                // Asked as each video's player is set up, so a change shows from the next video.
                playback.addPreference(toggle(context, Settings.AV1_COLOR_RANGE,
                        L10n.t("Facebook's AV1 videos sometimes don't tell the screen their color range, so they show "
                                + "pale. This puts it back and costs no battery. If videos still look pale with it on, try the "
                                + "switch below.")));
                // Asked as each player picks its view, so a change shows from the next video.
                playback.addPreference(toggle(context, Settings.DRAW_VIDEOS_WITH_THE_SCREEN,
                        L10n.t("Videos and reels draw together with the rest of the screen, like Disable HW overlays "
                                + "in developer options. Try it if reels look pale until something covers them. "
                                + "Uses a little more battery and can make videos stutter, mostly high frame rate ones.")));
            }
            subheading(playback, L10n.t("Sound"));
            if (build.contains(PatchFamily.SKIP_SILENCE)) {
                // Asked as each player's sound starts, so a change shows from the next seek or video.
                playback.addPreference(toggle(context, Settings.SKIP_SILENT_PARTS,
                        L10n.t("Videos, reels and stories jump past the quiet stretches in their sound, so talks and "
                                + "how-tos get to the point sooner.")));
            }
            if (build.contains(PatchFamily.AUDIO_DELAY)) {
                // Asked at each read of a player's clock, so a change shows on the video that's playing (#696).
                playback.addPreference(toggle(context, Settings.AUDIO_DELAY,
                        L10n.t("Plays the sound of videos and reels later or earlier than the picture, by the delay "
                                + "below, for a video whose sound doesn't match what you see. A change shows on the "
                                + "video that's playing. Off by default.")));
                playback.addPreference(HushfacebookPreferenceFragment.audioDelayRow(context));
            }
            if (build.contains(PatchFamily.KEEP_FEED_VIDEOS_MUTED)) {
                // Asked as each session starts and each time something turns the sound on, so a restart shows it.
                playback.addPreference(toggle(context, Settings.KEEP_FEED_VIDEOS_MUTED,
                        L10n.t("Videos in your feed start with the sound off every time you open Facebook, and only you "
                                + "turn it on. Tap a video's speaker or press volume up to hear it.")));
                // Asked at each story's volume, so the next story you open shows it.
                playback.addPreference(toggle(context, Settings.MUTE_STORIES,
                        L10n.t("Stories start with the sound off every time you open Facebook. Tap a speaker or press "
                                + "volume up to hear them, and they stay on until you mute again.")));
                // Asked as each opened video closes, so the next one you open shows it.
                playback.addPreference(toggle(context, Settings.RESTORE_FEED_SOUND,
                        L10n.t("A video you open plays with its sound as usual. Back in the feed, the sound is what it "
                                + "was before you opened it, even after a long watch.")));
            }
            subheading(playback, L10n.t("Controls and picture-in-picture"));
            if (build.contains(PatchFamily.FRAME_STEP)) {
                // Asked on each tap, so a change shows from the next one.
                playback.addPreference(toggle(context, Settings.FRAME_STEP,
                        L10n.t("With a reel or video paused, tap its right side to step one frame forward and its left "
                                + "side to step one frame back. Tap the middle to play.")));
            }
            if (build.contains(PatchFamily.PROGRESS_BAR)) {
                playback.addPreference(toggle(context, Settings.KEEP_PROGRESS_BAR,
                        L10n.t("A reel's progress bar stays full size, ready to drag. A full-screen video's controls "
                                + "stay until you tap.")));
                playback.addPreference(toggle(context, Settings.KEEP_PROGRESS_BAR_TIME,
                        L10n.t("With Keep the progress bar on, a reel's elapsed and total time stay above the bar. "
                                + "Off, they show only while you drag it.")));
                // Asked as the time draws, so it moves on the next frame.
                playback.addPreference(toggle(context, Settings.KEEP_PROGRESS_BAR_TIME_BESIDE,
                        L10n.t("With Show a reel's time on, the time sits at the end of the bar, on the same line, "
                                + "instead of above it, so it can't land on the caption.")));
                // Asked on every press of the bar, so it works from the next one.
                playback.addPreference(toggle(context, Settings.KEEP_REEL_OVERLAY,
                        L10n.t("Pressing a reel's progress bar leaves the name, caption and buttons on screen. "
                                + "Off, Facebook clears them until you let go.")));
                // Asked on every press of the bar, so it works from the next tap.
                playback.addPreference(toggle(context, Settings.TAP_TO_SEEK,
                        L10n.t("Tap anywhere on a reel's or video's progress bar to jump there, instead of dragging "
                                + "the dot.")));
            }
            if (build.contains(PatchFamily.PICTURE_IN_PICTURE)) {
                playback.addPreference(toggle(context, Settings.PICTURE_IN_PICTURE,
                        L10n.t("A playing reel or full-screen video keeps going in a small window when you leave Facebook. Android 12 or later.")));
                // Asked as each window is armed and on each tap of the row, so a change shows from the next reel.
                playback.addPreference(toggle(context, Settings.PICTURE_IN_PICTURE_FROM_MENU,
                        L10n.t("Leaving Facebook doesn't open the window. Tap Picture-in-picture in a reel's More menu "
                                + "(the three dots) when you want one.")));
                // Asked as each screen is armed and as the screen changes, so a change shows within a moment.
                playback.addPreference(toggle(context, Settings.PICTURE_IN_PICTURE_BUTTON,
                        L10n.t("Shows a small button at the left edge of a reel or video that has the window ready. Tap it to open "
                                + "the window right away. Works with Picture-in-picture on.")));
                // Asked as each reel in the window ends, so a change counts from the next one.
                playback.addPreference(toggle(context, Settings.NEXT_REEL_IN_WINDOW,
                        L10n.t("When a reel in the picture-in-picture window ends, the next reel from Reels plays in the window "
                                + "instead of the same one again. Works with Picture-in-picture on.")));
            }
            if (build.contains(PatchFamily.BACKGROUND_PLAY)) {
                // Asked on each stop of a Facebook screen, so a change counts from the next time you leave.
                playback.addPreference(toggle(context, Settings.KEEP_PLAYING_IN_BACKGROUND,
                        L10n.t("A video you started with a tap, or a reel you swiped to in Reels, keeps its sound "
                                + "after you leave Facebook, and its notification can pause it. Swiping the "
                                + "notification away or taking a call stops it.")));
                // Asked as each background reel nears its end, so a change counts right away.
                playback.addPreference(toggle(context, Settings.NEXT_REEL_IN_BACKGROUND,
                        L10n.t("When a reel playing in the background ends, the next reel plays instead of the same one "
                                + "again, and Reels keeps loading more as it goes. Works with Keep playing in the "
                                + "background on.")));
                if (build.contains(PatchFamily.PICTURE_IN_PICTURE)) {
                    // Asked as each window's buttons are made, so a change shows from the next window.
                    playback.addPreference(toggle(context, Settings.BACKGROUND_PLAY_BUTTON,
                            L10n.t("Adds a headphones button to the picture-in-picture window. Tap it to close the window "
                                    + "and keep the sound playing, with a notification to pause it.")));
                }
            }
        }
    }

    /**
     * Downloads, where the saves running now are listed too. Answers the section, or null when no
     * download patch is in.
     */
    @Nullable
    static PreferenceCategory downloads(PreferenceScreen screen, Context context, Set<PatchFamily> build) {
        boolean media = build.contains(PatchFamily.STORY_DOWNLOAD) || build.contains(PatchFamily.REEL_DOWNLOAD)
                || build.contains(PatchFamily.VIDEO_DOWNLOAD) || build.contains(PatchFamily.PHOTO_DOWNLOAD);
        if (media || build.contains(PatchFamily.FILE_DOWNLOADS)) {
            PreferenceCategory downloads = category(screen, L10n.t("Downloads"));
            if (build.contains(PatchFamily.VIDEO_DOWNLOAD)) {
                downloads.addPreference(toggle(context, Settings.DOWNLOAD_VIDEOS,
                        L10n.t("Add Download to phone to feed and Watch video menus. Uses the quality below. Off or paused, Facebook's menu returns.")
                                + " " + L10n.t("A video comment gets Save video when you long-press it.")));
                downloads.addPreference(toggle(context, Settings.CLIPBOARD_DOWNLOAD,
                        L10n.t("With Download feed and Watch videos on, coming back to Facebook with a reel or video link copied offers to download it, once per link. Off, Facebook doesn't look at what you copied.")));
            }
            if (build.contains(PatchFamily.VIDEO_DOWNLOAD)) {
                downloads.addPreference(toggle(context, Settings.OPEN_IN_ANOTHER_APP,
                        L10n.t("Adds Open in another app to feed and Watch video menus. It hands the video to a player or casting app, such as VLC or Web Video Caster. A video with no single file to hand over says so.")));
            }
            if (build.contains(PatchFamily.VIDEO_DOWNLOAD) || build.contains(PatchFamily.PHOTO_DOWNLOAD)) {
                downloads.addPreference(toggle(context, Settings.POST_MENU_DOWNLOAD_FIRST,
                        L10n.t("Moves Download to phone and Save photo out of More options onto the first page of a post's three-dot menu, above Playback speed. A post with nothing to save gets neither.")));
            }
            if (build.contains(PatchFamily.PHOTO_DOWNLOAD)) {
                downloads.addPreference(toggle(context, Settings.DOWNLOAD_PHOTOS,
                        L10n.t("Shows Save photo on every photo you open, even where saving is turned off, and saves the biggest "
                                + "size. Off or paused, Facebook decides again.")
                                + " " + L10n.t("A GIF comment gets Save GIF when you long-press it.")));
                if (FullSizePhotos.inBuild()) {
                    downloads.addPreference(toggle(context, Settings.FULL_SIZE_PHOTOS,
                            L10n.t("Opens photos at the biggest size Facebook has instead of about your screen's size, so you can zoom in further. Uses more data.")));
                }
                downloads.addPreference(toggle(context, Settings.POST_MENU_PHOTO_SAVE,
                        L10n.t("With Save any photo on, a post with photos gets Save photo in its three-dot menu too. A post with several saves each one, one after another.")));
                downloads.addPreference(toggle(context, Settings.POST_MENU_PHOTO_SEARCH,
                        L10n.t("With Save any photo on, a post with one photo gets Search photo in its three-dot menu. It hands the photo to the app you pick, such as Google Lens, to look up what's in it or copy its text.")));
                downloads.addPreference(toggle(context, Settings.COPY_TEXT_LENS,
                        L10n.t("From the three-dot menu, pick an app to read text in one photo or the current video frame. Turn off Allow screenshots first.")));
                downloads.addPreference(toggle(context, Settings.MARKETPLACE_PHOTO_SAVE,
                        L10n.t("With Save any photo on, a long press on a photo you open from a Marketplace listing saves it.")));
                downloads.addPreference(toggle(context, Settings.COPY_FEED_PHOTOS,
                        L10n.t("With Save any photo on, a long press on a photo in the feed offers Copy photo, which puts the photo on the clipboard to paste into a chat or another app.")));
            }
            if (build.contains(PatchFamily.FILE_DOWNLOADS)) {
                downloads.addPreference(toggle(context, Settings.SAVE_FILES_TO_DOWNLOADS,
                        L10n.t("A PDF, document or other file you download from a post goes to your phone's Downloads "
                                + "folder, where a file manager can open it. Off, Facebook keeps it where no file manager can reach it.")));
            }
            // The rows below shape a video or photo save, which a build with only Save files to
            // Downloads doesn't have.
            if (!media) return downloads;
            // Every save reads these, a story's and a reel's as much as a feed video's, so they're here
            // whichever download patch is in, the compatible ones above the quality they keep within.
            downloads.addPreference(toggle(context, Settings.ASK_BEFORE_DOWNLOAD,
                    L10n.t("A reel's Download button, the Download button under a post and a video's Download to phone "
                            + "ask first, so a stray tap saves nothing. With Choose quality on each save on, a video's "
                            + "list of qualities does the asking.")));
            downloads.addPreference(toggle(context, Settings.DOWNLOAD_QUIET,
                    L10n.t("No toast when a save starts, finishes or is canceled. A save that fails still says why.")));
            downloads.addPreference(toggle(context, Settings.DOWNLOAD_COMPATIBLE,
                    L10n.t("Fixes saved videos that play without sound in WhatsApp, video editors such as CapCut and InShot, or "
                            + "some galleries and players. May lower quality.")));
            downloads.addPreference(toggle(context, Settings.DOWNLOAD_CONVERT,
                    L10n.t("With Save videos other apps can open on, a full size video Facebook only has as VP9 or AV1 is "
                            + "converted to H.264 on your phone instead of saved smaller. Slower, and videos over 10 minutes "
                            + "stay smaller.")));
            downloads.addPreference(toggle(context, Settings.DOWNLOAD_QUALITY_ASK,
                    L10n.t("A reel's Download button and a video's Download to phone show the qualities first, and the save "
                            + "takes the one you pick. Download quality stays as it is.")));
            downloads.addPreference(qualityRow(context));
            downloads.addPreference(saveStorageRow(context));
            downloads.addPreference(saveToRow(context));
            downloads.addPreference(folderRow(context));
            downloads.addPreference(fileNameRow(context));
            if (build.contains(PatchFamily.PHOTO_DOWNLOAD)) downloads.addPreference(photoNameRow(context));
            // Reels and feed and Watch videos can go to another app as a link (#41). A story can't:
            // its link opens only for someone signed in, so no downloader could fetch it.
            if (build.contains(PatchFamily.REEL_DOWNLOAD) || build.contains(PatchFamily.VIDEO_DOWNLOAD)) {
                downloads.addPreference(downloadActionRow(context));
                downloads.addPreference(sendAppRow(context));
            }
            // Last, so the names stay next to the folder and what Download does stays under them.
            downloads.addPreference(subfolderRow(context, true));
            if (build.contains(PatchFamily.PHOTO_DOWNLOAD)) downloads.addPreference(subfolderRow(context, false));
            return downloads;
        }
        return null;
    }

    /**
     * One line of the Reels map. A tap goes to [setting]'s own row, and changes nothing. Without
     * [family] in the build there's no row to go to, so the line names the patch to add instead
     * and can't be tapped.
     */
    private static Preference reelsLink(HushfacebookPreferenceFragment page, Context context, Set<PatchFamily> build,
                                        PatchFamily family, BooleanSetting setting, String title, String summary) {
        if (!build.contains(family)) {
            return info(context, title, L10n.f("Not in this build. To block this, choose the %1$s patch in "
                    + "Morphe Manager and patch again.", L10n.isolate(family.patchName)));
        }
        Row row = new Row(context);
        row.setKey("action_show_" + setting.key);
        row.setPersistent(false);
        row.setTitle(title);
        row.setSummary(summary);
        row.setOnPreferenceClickListener(ignored -> {
            Preference target = page.findPreference(setting.key);
            return target != null && page.jumpTo(target);
        });
        return row;
    }
}
