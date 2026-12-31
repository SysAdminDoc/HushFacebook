/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.SystemClock;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.util.SparseArray;
import android.view.View;
import android.widget.FrameLayout;

import com.facebook.common.util.TriState;
import com.facebook.graphql.model.GraphQLComment;
import com.facebook.graphql.model.GraphQLPagesYouMayLikeFeedUnit;
import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphservice.tree.TreeJNI;
import com.facebook.timeline.api.RelationshipType;
import com.facebook.timeline.dashboard.tab.TimelineTab;
import com.facebook.timeline.fragment.ProfileFragment;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.facebook.ads.AffiliateLinks;
import app.morphe.extension.facebook.ads.GameAds;
import app.morphe.extension.facebook.ads.MarketplaceAdFilterForTests;
import app.morphe.extension.facebook.ads.ProfileAdFilterForTests;
import app.morphe.extension.facebook.ads.FeedAdPills;
import app.morphe.extension.facebook.ads.ReelsAdFilter;
import app.morphe.extension.facebook.ads.SearchAdFilterForTests;
import app.morphe.extension.facebook.chats.ChatList;
import app.morphe.extension.facebook.chats.ChatListForTests;
import app.morphe.extension.facebook.chats.MessengerCardForTests;
import app.morphe.extension.facebook.chats.MessengerHandoffForTests;
import app.morphe.extension.facebook.chats.MessengerIconForTests;
import app.morphe.extension.facebook.chats.OriginalChatMediaForTests;
import app.morphe.extension.facebook.chats.AppearOffline;
import app.morphe.extension.facebook.chats.ReadReceipts;
import app.morphe.extension.facebook.chats.ShareToChatsForTests;
import app.morphe.extension.facebook.chats.TypingIndicator;
import app.morphe.extension.facebook.download.ClipboardLinkForTests;
import app.morphe.extension.facebook.download.CommentGifForTests;
import app.morphe.extension.facebook.download.CommentPhotoForTests;
import app.morphe.extension.facebook.download.CommentVideoForTests;
import app.morphe.extension.facebook.download.FileDownloadsForTests;
import app.morphe.extension.facebook.download.FullSizePhotosForTests;
import app.morphe.extension.facebook.download.ListingPhotoForTests;
import app.morphe.extension.facebook.download.MediaDownload;
import app.morphe.extension.facebook.download.PhotoMenuItemForTests;
import app.morphe.extension.facebook.download.PhotoSave;
import app.morphe.extension.facebook.download.PlayerSourcesForTests;
import app.morphe.extension.facebook.download.PostActionButtonsForTests;
import app.morphe.extension.facebook.download.ReactorPictures;
import app.morphe.extension.facebook.download.ReelCaptionForTests;
import app.morphe.extension.facebook.download.ReelDownload;
import app.morphe.extension.facebook.download.SaveRulesForTests;
import app.morphe.extension.facebook.download.StoryPhoto;
import app.morphe.extension.facebook.download.VideoMenuItemForTests;
import app.morphe.extension.facebook.emoji.SystemEmoji;
import app.morphe.extension.facebook.feed.AutoTranslationForTests;
import app.morphe.extension.facebook.feed.DefaultGroupOrderForTests;
import app.morphe.extension.facebook.feed.FeedFilter;
import app.morphe.extension.facebook.feed.FindFriendsCard;
import app.morphe.extension.facebook.feed.ReturnRefreshForTests;
import app.morphe.extension.facebook.feed.SeenPostsForTests;
import app.morphe.extension.facebook.feed.SuggestedGroupsCard;
import app.morphe.extension.facebook.feed.FeedsHeader;
import app.morphe.extension.facebook.feed.FollowingHome;
import app.morphe.extension.facebook.feed.GroupPosts;
import app.morphe.extension.facebook.feed.HomeBack;
import app.morphe.extension.facebook.feed.PhotoCarousel;
import app.morphe.extension.facebook.feed.PhotoUploadForTests;
import app.morphe.extension.facebook.feed.PostButtonIcons;
import app.morphe.extension.facebook.feed.RoundedFeedMediaForTests;
import app.morphe.extension.facebook.feed.SensitiveCoversForTests;
import app.morphe.extension.facebook.feed.ReturnRefresh;
import app.morphe.extension.facebook.feed.FeedGuardForTests;
import app.morphe.extension.facebook.feed.FullPostText;
import app.morphe.extension.facebook.feed.PostTranslation;
import app.morphe.extension.facebook.feed.PostTranslationForTests;
import app.morphe.extension.facebook.feed.MetaAiQuestions;
import app.morphe.extension.facebook.feed.SendMessageCta;
import app.morphe.extension.facebook.feed.NotificationFooter;
import app.morphe.extension.facebook.feed.PostDates;
import app.morphe.extension.facebook.feed.PostPrompts;
import app.morphe.extension.facebook.feed.LikeButtonFaces;
import app.morphe.extension.facebook.feed.ReactionsLeftOut;
import app.morphe.extension.facebook.feed.AskBeforeLike;
import app.morphe.extension.facebook.feed.ProfilePictures;
import app.morphe.extension.facebook.feed.FriendsTabSuggestionsForTests;
import app.morphe.extension.facebook.feed.ProfileSuggestionsForTests;
import app.morphe.extension.facebook.feed.RelatedPosts;
import app.morphe.extension.facebook.feed.TranslateCommentsForTests;
import app.morphe.extension.facebook.misc.AppLockForTests;
import app.morphe.extension.facebook.feed.TypedFeedUnit;
import app.morphe.extension.facebook.feed.WhoSharedForTests;
import app.morphe.extension.facebook.font.OwnFont;
import app.morphe.extension.facebook.comments.DefaultCommentOrderForTests;
import app.morphe.extension.facebook.comments.CommentBlock;
import app.morphe.extension.facebook.comments.CommentSheetOptions;
import app.morphe.extension.facebook.comments.FakeReplyPager;
import app.morphe.extension.facebook.comments.FullHeightComments;
import app.morphe.extension.facebook.comments.HeldComment;
import app.morphe.extension.facebook.comments.LiveCommentBar;
import app.morphe.extension.facebook.comments.MetaAiSummaries;
import app.morphe.extension.facebook.comments.PostBlockForTests;
import app.morphe.extension.facebook.comments.ReactorBlock;
import app.morphe.extension.facebook.composer.TagSuggestionsForTests;
import app.morphe.extension.facebook.media.AudioDelay;
import app.morphe.extension.facebook.media.HdrBrightnessForTests;
import app.morphe.extension.facebook.media.BackgroundPlayForTests;
import app.morphe.extension.facebook.media.PictureInPictureForTests;
import app.morphe.extension.facebook.media.CenteredFullscreenForTests;
import app.morphe.extension.facebook.media.FeedSound;
import app.morphe.extension.facebook.media.FrameStepForTests;
import app.morphe.extension.facebook.media.LiveViewerCount;
import app.morphe.extension.facebook.media.PinchZoomForTests;
import app.morphe.extension.facebook.media.ProgressBar;
import app.morphe.extension.facebook.media.ProgressBarForTests;
import app.morphe.extension.facebook.media.QualityChoiceForTests;
import app.morphe.extension.facebook.media.SkipSilence;
import app.morphe.extension.facebook.media.ReelSpeedForTests;
import app.morphe.extension.facebook.media.ReplaySpeed;
import app.morphe.extension.facebook.media.RecentlyWatchedForTests;
import app.morphe.extension.facebook.media.ResumePlaybackForTests;
import app.morphe.extension.facebook.media.TapToPlay;
import app.morphe.extension.facebook.media.TapToPlayForTests;
import app.morphe.extension.facebook.media.TapToSeek;
import app.morphe.extension.facebook.menu.MenuPanel;
import app.morphe.extension.facebook.menu.MenuSectionsForTests;
import app.morphe.extension.facebook.menu.MenuShortcuts;
import app.morphe.extension.facebook.misc.MetaUpsells;
import app.morphe.extension.facebook.misc.AnalyticsUploads;
import app.morphe.extension.facebook.misc.CarrierBanners;
import app.morphe.extension.facebook.misc.Haptics;
import app.morphe.extension.facebook.misc.PhotoMetadata;
import app.morphe.extension.facebook.misc.LocationPrompts;
import app.morphe.extension.facebook.misc.ScreenshotDetection;
import app.morphe.extension.facebook.misc.ScreenTransitionsForTests;
import app.morphe.extension.facebook.misc.Screenshots;
import app.morphe.extension.facebook.misc.ExternalBrowser;
import app.morphe.extension.facebook.misc.LinkCleaner;
import app.morphe.extension.facebook.misc.OwnPostLink;
import app.morphe.extension.facebook.misc.PostMenuItems;
import app.morphe.extension.facebook.misc.ShareSheetGroups;
import app.morphe.extension.facebook.misc.ShareSheetPeople;
import app.morphe.extension.facebook.navigation.BottomTabBar;
import app.morphe.extension.facebook.navigation.ClassicTabsForTests;
import app.morphe.extension.facebook.navigation.TopBarButtons;
import app.morphe.extension.facebook.navigation.ProfileTabHold;
import app.morphe.extension.facebook.navigation.SearchTab;
import app.morphe.extension.facebook.navigation.TabBarScrollAway;
import app.morphe.extension.facebook.navigation.TranslucentBarsForTests;
import app.morphe.extension.facebook.navigation.RoundedTabBarForTests;
import app.morphe.extension.facebook.navigation.MarketplaceOnlyForTests;
import app.morphe.extension.facebook.navigation.MarketplaceSellerProfileForTests;
import app.morphe.extension.facebook.navigation.ListingGapForTests;
import app.morphe.extension.facebook.navigation.HiddenTabsForTests;
import app.morphe.extension.facebook.navigation.ReelsTabForTests;
import app.morphe.extension.facebook.navigation.TabBadgesForTests;
import app.morphe.extension.facebook.navigation.StartTabRouteForTests;
import app.morphe.extension.facebook.notifications.NotificationKindsForTests;
import app.morphe.extension.facebook.profile.FriendListForTests;
import app.morphe.extension.facebook.profile.OwnPostsForTests;
import app.morphe.extension.facebook.profile.ProfileNotesForTests;
import app.morphe.extension.facebook.reels.DoubleTapLike;
import app.morphe.extension.facebook.reels.DoubleTapSkip;
import app.morphe.extension.facebook.reels.OriginalAudio;
import app.morphe.extension.facebook.reels.ReelGesturesForTests;
import app.morphe.extension.facebook.reels.FeedVideoHoldForTests;
import app.morphe.extension.facebook.reels.ReelHold;
import app.morphe.extension.facebook.reels.ReelHoldForTests;
import app.morphe.extension.facebook.reels.FeedVideoAlone;
import app.morphe.extension.facebook.reels.FeedVideoAloneForTests;
import app.morphe.extension.facebook.reels.FollowedReelsForTests;
import app.morphe.extension.facebook.reels.ReelCleanMode;
import app.morphe.extension.facebook.reels.ReelDeclutter;
import app.morphe.extension.facebook.reels.ReelFillForTests;
import app.morphe.extension.facebook.reels.ReelLoopForTests;
import app.morphe.extension.facebook.reels.NewestReelsForTests;
import app.morphe.extension.facebook.reels.ReelMidCardsForTests;
import app.morphe.extension.facebook.reels.ReelPrompts;
import app.morphe.extension.facebook.reels.SavedVideos;
import app.morphe.extension.facebook.reels.SeenStateSendForTests;
import app.morphe.extension.facebook.reels.StillWatching;
import app.morphe.extension.facebook.reels.TapShowsControls;
import app.morphe.extension.facebook.reels.WatchAgain;
import app.morphe.extension.facebook.search.MetaAiSearchForTests;
import app.morphe.extension.facebook.search.PreSearchSections;
import app.morphe.extension.facebook.search.PreSearchSectionsForTests;
import app.morphe.extension.facebook.search.ProfileSearchTest;
import app.morphe.extension.facebook.search.SearchDateRange;
import app.morphe.extension.facebook.search.SearchDateRangeForTests;
import app.morphe.extension.facebook.search.SearchDateRangeTest;
import app.morphe.extension.facebook.search.SearchHistory;
import app.morphe.extension.facebook.search.SearchPostsTabForTests;
import app.morphe.extension.facebook.search.SearchSavedButtonTest;
import app.morphe.extension.facebook.stories.StoryAdvance;
import app.morphe.extension.facebook.stories.StorySeenForTests;
import app.morphe.extension.facebook.stories.StoryMusic;
import app.morphe.extension.facebook.stories.StoryUpload;
import app.morphe.extension.facebook.stories.SuggestedStoriesForTests;
import app.morphe.extension.facebook.theme.AccentColor;
import app.morphe.extension.facebook.theme.AmoledTheme;
import app.morphe.extension.facebook.theme.DarkMode;
import app.morphe.extension.facebook.theme.FeedGapsForTests;
import app.morphe.extension.facebook.theme.ForceDarkModeForTests;
import app.morphe.extension.facebook.theme.MaterialYouForTests;
import app.morphe.extension.facebook.theme.PickerTextForTests;
import app.morphe.extension.facebook.updates.UpdatePrompts;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * What Pause and safe mode promise: every hook a switch runs takes Facebook's own path, and every
 * saved value stays as it is. Lock Facebook is the one switch that keeps working ({@link #kept}).
 *
 * <p>Each probe is one hook with its switch on. It must change Facebook's behaviour while
 * Hushfacebook runs, which is the control, and leave it alone while paused. A family that gains a
 * switch without a probe here fails the first test.
 *
 * <p>Also at sdk 37, Android 17, which reaches Samsung phones from One UI 9.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {30, 37})
public class PausedHooksTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stands in for GraphQLFeedStoryCategory: only the constant names matter to the guard. */
    enum Category { ORGANIC, SPONSORED, PROMOTION, FB_SHORTS, SHOWCASE }

    /** Stands in for the showcase story type enum: only the constant names matter to the rule. */
    enum ShowcaseStoryType { SHOWCASE_SHORT_VIDEO }

    /** Stands in for Facebook's icon enum: only the constant names matter to Classic search icon. */
    enum TabIcon { GEN_AI_MAGNIFYING_GLASS, MAGNIFYING_GLASS }

    /** Stands in for Facebook's font family enum: only the constant's name matters to the swap. */
    enum FontFamily { OPTIMISTIC_TEXT_APP_BOLD }

    /** Stands in for the obfuscated ad item base class; the patch passes its binary name. */
    public static class AdBase {
    }

    public static final class VideoAd extends AdBase {
    }

    public static final class Reel {
    }

    /** A section wrapper: the screen reads the list it holds. */
    public static final class Section {
        List<Object> items;

        Section(List<Object> items) {
            this.items = items;
        }
    }

    /**
     * A story card. Hushfacebook's save asks it for its media before anything else, so a card
     * nobody asked was left to Facebook's own save.
     */
    public static final class StoryCard {
        boolean asked;

        public Object getMedia() {
            asked = true;
            return null;
        }
    }

    /**
     * A photo Story with music's card: its node holds the tree Facebook's card kind asks for
     * (StoryPhoto.MADE_FROM_PHOTO), and its media the video and the photo it was made from.
     */
    public static final class MusicPhotoStoryCard {
        final TreeJNI story = new TreeJNI().with(0xaa18ee7f, new TreeJNI());
        final TreeJNI media = new TreeJNI().with("playable_url", "https://video.xx.fbcdn.net/v/t42/story.mp4")
                .with("stories_photo_uri", new TreeJNI().with("uri", "https://scontent.xx.fbcdn.net/v/t39/story.jpg"));
    }

    /** The same media on a node without that tree, which Facebook plays and labels as a video (#38). */
    public static final class UnmarkedPhotoStoryCard {
        final TreeJNI story = new TreeJNI();
        final TreeJNI media = new MusicPhotoStoryCard().media;
    }

    /** A post menu row's metadata, whose A01 is the row's kind. */
    public static final class PostMenuMeta {
        Object A01;
    }

    /** A post menu Facebook sorted for two steps: Save post first, the rest under More options (#629). */
    public static final class TwoStepPostMenu {
        public boolean A05 = true;
        public final List<Object> A07 = new ArrayList<>();
        public final List<Object> A08 = new ArrayList<>();
    }

    /** One hook with its switch on: true when it changed what Facebook would have done. */
    interface Probe {
        boolean changedFacebook();
    }

    /** A Stories tray probe run with Show only watched stories off, which would take its friend's unwatched story too. */
    private static Probe allStories(Probe probe) {
        return () -> {
            Settings.SHOW_ONLY_WATCHED_STORIES.save(false);
            try {
                return probe.changedFacebook();
            } finally {
                Settings.SHOW_ONLY_WATCHED_STORIES.save(true);
            }
        };
    }

    private static final String AD = AdBase.class.getName();

    /** A reel overlay call-to-action kind named like Facebook's storefront card. */
    private enum ReelCta { STOREFRONT }

    /** Stands in for Facebook's enum of Create story tools: the hook goes by the constant's name. */
    private enum StoryTool { TEXT_BASE, IMAGINE }

    /** Stands in for Facebook's enum of share sheet items, named the same way. */
    private enum ShareItem { SHARE_NOW, SHARE_TO_HATCH, SHARE_TO_THREADS }

    /** Stands in for Facebook's enum of Facebook Plus entry points, named the same way. */
    private enum PlusEntry { FB_STORY_TRAY_LONG_PRESS_SHEET_UPSELL }

    /** Stands in for Facebook's Forum interstitial, which hands out its activity as androidx's Fragment does. */
    public static final class ForumScreen {
        private final Activity activity = Robolectric.buildActivity(Activity.class).setup().get();

        public Activity getActivity() {
            return activity;
        }
    }

    /** Whether the Forum offer hook answered a view or finished a fresh screen's activity. */
    private static boolean forumOfferSkipped() {
        ForumScreen screen = new ForumScreen();
        View answer = MetaUpsells.forumOfferView(screen, android.view.LayoutInflater.from(screen.getActivity()));
        return answer != null || screen.getActivity().isFinishing();
    }

    /** Stands in for a Bloks node, which keeps its attributes in a SparseArray. */
    static final class BloksNode {
        private final SparseArray<Object> attributes = new SparseArray<>();
    }

    /** Stands in for the Bloks layout of the Groups tab's Forum card: its root node holds the card's line. */
    public static final class ForumCard {
        private final BloksNode root = new BloksNode();

        public ForumCard() {
            root.attributes.put(1, "Dedicated app for going deeper on your groups and interests");
        }
    }

    /** Stands in for Facebook's icon enum, whose constants the reel sidebar walks one button each. */
    private enum SidebarIcon { LIKE, BOOKMARK, APP_WHATSAPP }

    /** Stands in for FDS's colour token enum: the theme goes by the constant's name. */
    private enum Surface { CARD_BACKGROUND, VERIFIED_BADGE }

    /** Stands in for Facebook's story navigation reasons, which the last-card tap goes by. */
    private enum NavigationReason { TAP_FORWARD }

    /** Stands in for Facebook's kinds of option a held comment offers (#607). */
    private enum HeldOption { REPLY }

    @After
    public void restore() {
        PauseForTests.resume();
        for (BooleanSetting setting : settingsSwitches()) setting.resetToDefault();
        Settings.HIDDEN_WORDS.resetToDefault();
        Settings.HIDE_POSTS_OVER_REACTIONS.resetToDefault();
        Settings.HIDE_POSTS_OLDER_THAN.resetToDefault();
        Settings.COMMENTS_HEIGHT.resetToDefault();
        FeedFilterCounters.clear();
        ReleaseCheckForTests.forget();
    }

    /**
     * The settings entry's own switches, which no family owns, one probe each, held to the same
     * promise as a family's: paused, or before the settings are ready, a start makes no request.
     */
    private static Map<BooleanSetting, Probe> entryProbes() {
        Map<BooleanSetting, Probe> probes = new LinkedHashMap<>();
        // Loads the check's own settings here, with the context, so a probe run without one reads
        // them rather than loading them.
        ReleaseCheck.Stored.CHECKED_AT.savedValue();
        // A Facebook start a day after the last try asks GitHub for the newest release.
        probes.put(Settings.CHECK_FOR_RELEASES, ReleaseCheckForTests::aStartAsksGitHub);
        probes.put(Settings.SAVED_SHORTCUT, SavedShortcutTest::aStartPublishes);
        probes.put(Settings.WATCH_HISTORY_SHORTCUT, WatchHistoryShortcutTest::aStartPublishes);
        probes.put(Settings.LIKES_SHORTCUT, LikesShortcutTest::aStartPublishes);
        probes.put(Settings.STORIES_SHORTCUT, StoriesShortcutTest::aStartPublishes);
        probes.put(Settings.FREE_STUFF_SHORTCUT, FreeStuffShortcutTest::aStartPublishes);
        // A start puts the Hushfacebook settings shortcut in the launcher icon's menu.
        probes.put(Settings.SETTINGS_SHORTCUT, SettingsEntryTest::aStartPublishes);
        // A finger on the logo is timed for a long press, and the Menu list gets the Hushfacebook row.
        probes.put(Settings.SETTINGS_LOGO_PRESS, LogoPressTest::aPressIsTimed);
        probes.put(Settings.SETTINGS_MENU_ROW, app.morphe.extension.facebook.menu.MenuSettingsRowTest::aListGetsTheRow);
        // The settings home draws its sections as tiles, and a switch's description goes behind its "i".
        probes.put(Settings.CATEGORY_GRID, CategoryGrid::wanted);
        probes.put(Settings.CATEGORY_OWN_PAGE, SettingsNavigation::ownPages);
        probes.put(Settings.DESCRIPTIONS_BEHIND_INFO, DescriptionInfo::chosen);
        // A cold start on a phone with a screen lock covers Facebook and asks for it.
        probes.put(Settings.APP_LOCK, AppLockForTests::aStartLocks);
        // A crash that ends the app writes its file to Downloads.
        probes.put(Settings.SAVE_CRASH_FILE, app.morphe.extension.shared.settings.preference.CrashFileForTests::aCrashWritesAFile);
        // Leaving Facebook ends its processes a few seconds later.
        probes.put(Settings.CLOSE_WHEN_LEFT, app.morphe.extension.facebook.misc.CloseWhenLeftForTests::aLeaveCloses);
        // A start from Facebook's icon puts the countdown cover over its first screen.
        probes.put(Settings.OPENING_PAUSE, app.morphe.extension.facebook.misc.OpeningPauseForTests::aLaunchCovers);
        // An hour of feed browsing puts a break over the feed.
        probes.put(Settings.TAKE_BREAKS, app.morphe.extension.facebook.misc.BreakTimerForTests::aBreakCovers);
        // That break's cover offers 5 more minutes.
        probes.put(Settings.BREAK_SNOOZE, app.morphe.extension.facebook.misc.BreakTimerForTests::aBreakOffersASnooze);
        // With Lock breaks on, that break is locked.
        probes.put(Settings.BREAK_LOCK, app.morphe.extension.facebook.misc.BreakTimerForTests::aBreakIsLocked);
        // The last minutes before that break turn the feed gray.
        probes.put(Settings.BREAK_FADE, app.morphe.extension.facebook.misc.BreakTimerForTests::aBreakFades);
        // A day whose time is used up, and an hour of the night hours, put the cover over a feed.
        probes.put(Settings.BREAK_DAILY, app.morphe.extension.facebook.misc.BreakTimerForTests::aUsedUpDayCovers);
        // The day's count shows at the top of a feed.
        probes.put(Settings.BREAK_TODAY_READOUT, app.morphe.extension.facebook.misc.BreakTimerForTests::todaysTimeShows);
        probes.put(Settings.BREAK_NIGHT, app.morphe.extension.facebook.misc.BreakTimerForTests::aNightCovers);
        // The pictures on Facebook's Blocking page go.
        probes.put(Settings.HIDE_BLOCKED_LIST_PICTURES,
                app.morphe.extension.facebook.misc.BlockedListPicturesTest::aBlockingPageHides);
        probes.put(Settings.BLOCKED_LIST_COUNT,
                app.morphe.extension.facebook.misc.BlockedListPicturesTest::aBlockingPageCounts);
        probes.put(Settings.CANCEL_SENT_REQUESTS, SentRequests::enabled);
        return probes;
    }

    /**
     * The switches the download patches share, one probe each, held to the same promise: paused,
     * or before the settings are ready, a save picks what it would with the switch off.
     */
    private static Map<BooleanSetting, Probe> downloadProbes() {
        Map<BooleanSetting, Probe> probes = new LinkedHashMap<>();
        // A save takes the H.264 picture over the sharper AV1 one.
        probes.put(Settings.DOWNLOAD_COMPATIBLE, SaveRulesForTests::picksAFileOtherAppsOpen);
        // With it, the sharper AV1 picture is converted rather than the H.264 one kept.
        probes.put(Settings.DOWNLOAD_CONVERT, SaveRulesForTests::convertsTheFullSize);
        // A finished save goes without its Saved to toast.
        probes.put(Settings.DOWNLOAD_QUIET, SaveRulesForTests::finishesQuietly);
        // A reel's or a video's save asks for the quality before it starts.
        probes.put(Settings.DOWNLOAD_QUALITY_ASK, SaveRulesForTests::asksForTheQuality);
        // A tap on a download button asks before it saves.
        probes.put(Settings.ASK_BEFORE_DOWNLOAD, SaveRulesForTests::asksBeforeDownloading);
        return probes;
    }

    /**
     * The switches that keep working while paused. Lock Facebook guards the phone's owner rather
     * than changing Facebook, and every way to pause is in reach of someone holding the phone: the
     * Pause switch, a marker file left over USB, safe mode after a few quick crashes. The settings
     * shortcut, the logo press and the Menu row are ways back to the screen where a pause is lifted (#146). The tiles and the
     * info button are looks of that screen, which change nothing in Facebook. A method, not a field, so
     * the class doesn't load Settings before the rule hands it a context.
     */
    private static Set<BooleanSetting> kept() {
        return new HashSet<>(Arrays.asList(Settings.APP_LOCK, Settings.SETTINGS_SHORTCUT, Settings.SETTINGS_LOGO_PRESS,
                Settings.SETTINGS_MENU_ROW, Settings.CATEGORY_GRID, Settings.CATEGORY_OWN_PAGE, Settings.DESCRIPTIONS_BEHIND_INFO));
    }

    /** The probes whose switch is in [kept] when [keep], and the others otherwise. */
    private static Map<BooleanSetting, Probe> keptOrNot(Map<BooleanSetting, Probe> probes, boolean keep) {
        Map<BooleanSetting, Probe> picked = new LinkedHashMap<>();
        for (Map.Entry<BooleanSetting, Probe> entry : probes.entrySet()) {
            if (kept().contains(entry.getKey()) == keep) picked.put(entry.getKey(), entry.getValue());
        }
        return picked;
    }

    /** Adds a line to [wrong] for every entry probe that didn't answer [changes]. */
    private static void everyEntryProbe(Map<BooleanSetting, Probe> probes, boolean changes, String when,
                                        List<String> wrong) {
        for (Map.Entry<BooleanSetting, Probe> entry : probes.entrySet()) {
            if (entry.getValue().changedFacebook() != changes) {
                wrong.add(entry.getKey().key + ", " + when + (changes ? ": left Facebook alone" : ": still changed Facebook"));
            }
        }
    }

    private static Map<PatchFamily, List<Probe>> probes() {
        Map<PatchFamily, List<Probe>> probes = new EnumMap<>(PatchFamily.class);
        // A sponsored and a promoted edge at the funnel, and an ad swapped into the feed over another edge.
        probes.put(PatchFamily.SPONSORED_POSTS, Arrays.asList(
                () -> FeedGuardForTests.hides(Category.SPONSORED, new Object()),
                () -> FeedGuardForTests.hides(Category.PROMOTION, new Object()),
                () -> FeedGuardForTests.swapHides(Category.SPONSORED, new Object()),
                // A feed ad's comments open without the floating ad button.
                () -> FeedAdPills.holdsAdPill(
                        "com.facebook.feedback.comments.plugins.indicatorpill.permalinkadsfloatingcta.PermalinkAdsFloatingCtaPlugin")));
        probes.put(PatchFamily.SUGGESTED_POSTS, Arrays.asList(
                () -> FeedGuardForTests.hides(Category.ORGANIC, new GraphQLPagesYouMayLikeFeedUnit()),
                // A story Facebook's own recommendation flag marks as suggested for you.
                () -> FeedGuardForTests.hidesRecommended(Category.ORGANIC, new GraphQLStory(),
                        FeedGuardForTests.recommendationContext(true)),
                () -> FeedGuardForTests.hides(Category.ORGANIC, TypedFeedUnit.peopleYouMayKnow()),
                () -> FeedGuardForTests.hides(Category.ORGANIC, TypedFeedUnit.suggestedGroups()),
                // A friend's post in a public group you're not in.
                () -> FeedGuardForTests.hidesGroupPost(Category.ORGANIC, FeedGuardForTests.group(),
                        FeedGuardForTests.JoinState.CAN_JOIN),
                // Home is asked for each group's join state where Facebook wouldn't ask.
                () -> GroupPosts.askForJoinState(false),
                // A row of Stories from people you aren't connected to.
                () -> FeedGuardForTests.hides(Category.ORGANIC, FeedGuardForTests.storiesRow(true)),
                // Your own profile's People you may know carousel builds nothing.
                ProfileSuggestionsForTests::hidesTheCarousel,
                // The Friends tab's list goes without its People you may know section.
                FriendsTabSuggestionsForTests::dropsTheSuggestions,
                // A post opened from a notification is asked for without its list of more posts.
                () -> !NotificationFooter.show(true),
                // And its comments are drawn without that list when the comments bring it.
                () -> !NotificationFooter.drawn(true),
                // The end of the feed is built without its Find friends card.
                () -> FindFriendsCard.unit("card") == null,
                // The bottom of Home says Hush hid the suggestions after it.
                FeedGuardForTests::endOfHomeSaysWhy,
                // The Groups tab's suggested groups card lays out as nothing.
                SuggestedGroupsCard::hide,
                // So does the row of groups the Groups tab closes its feed with.
                SuggestedGroupsCard::hideDiscoverRow,
                // A joined group's feed draws nothing for a row of groups to join.
                FeedGuardForTests::leavesGroupsRowOutOfAGroup,
                // The search screen draws its For you section as an empty row.
                PreSearchSectionsForTests::drawsForYouEmpty,
                // So does the grid of reels it suggests there.
                PreSearchSectionsForTests::drawsReelsGridEmpty,
                // The search screen is built from rows where Facebook would draw it as one server page.
                () -> !PreSearchSections.serverPage(true),
                // The socket under a post's buttons gets a no for the Related posts list.
                () -> RelatedPosts.holds(RelatedPosts.PLUGIN),
                // So does the comment screen's socket under the comments.
                () -> RelatedPosts.holds(RelatedPosts.COMMENT_PLUGIN),
                // A post's request goes without asking for the list.
                RelatedPosts::keepsOutOfRequest));
        // Each of the feed's two Stories tray adapters, and the composer row's, new to the hook,
        // counts no rows.
        probes.put(PatchFamily.STORIES_TRAY, Arrays.asList(
                () -> FeedFilter.storiesTrayCount(new Object(), FeedFilter.LEGACY_TRAY, 1) == 0,
                () -> FeedFilter.storiesTrayCount(new Object(), FeedFilter.UNIFIED_TRAY, 1) == 0,
                () -> FeedFilter.storiesTrayCount(new Object(), FeedFilter.HOME_COMPOSER, 1) == 0));
        // A row of reels between posts, by its category and by its showcase story type, and the
        // Reels row the pre-EOF injector builds without passing the edge guard.
        probes.put(PatchFamily.FEED_REELS, Arrays.asList(
                () -> FeedGuardForTests.hidesReels(Category.FB_SHORTS, new Object()),
                () -> FeedGuardForTests.hidesShowcaseReels(Category.SHOWCASE, ShowcaseStoryType.SHOWCASE_SHORT_VIDEO),
                FeedFilter::hidePreEofReels,
                // The header over a row of reels is handed an empty title and no icon (#706).
                () -> FeedFilter.reelsRowTitle("Reels").isEmpty(),
                () -> FeedFilter.reelsRowIcon(new Object()) == null));
        // The refresh controller's resume callback, the feed's warm-start check and the foreground
        // auto-scroll, each the first check of a return, the feed teardown while away, and the
        // hot-start check, stale-post executor, tab AUTO_REFRESH and the friendly feed's HOT_LOAD a
        // tab switch back to Home reaches.
        probes.put(PatchFamily.RETURN_REFRESH, Arrays.asList(
                () -> {
                    // Past the launch, whose checks go to Facebook whatever the switch says (#493).
                    ReturnRefreshForTests.launched();
                    ReturnRefresh.uiHidden();
                    return ReturnRefresh.skip();
                },
                () -> {
                    ReturnRefresh.uiHidden();
                    return ReturnRefresh.holdWarmStart();
                },
                () -> {
                    ReturnRefresh.uiHidden();
                    return ReturnRefresh.holdAutoScroll();
                },
                ReturnRefresh::keepFeedWhileAway,
                () -> {
                    // Past the return the probes above started, so these are a tab switch inside the app.
                    SystemClock.sleep(60_000);
                    ReturnRefresh.hotStart();
                    return ReturnRefresh.holdWarmStart();
                },
                ReturnRefresh::holdStalePost,
                ReturnRefresh::holdTabAutoRefresh,
                ReturnRefresh::holdTabEntryHotLoad,
                // A friend's profile left as it is when your own picture syncs (#637).
                () -> ReturnRefresh.keepProfileOnPictureSync(new ProfileFragment(RelationshipType.FRIEND), "A04"),
                () -> {
                    // A Back on a scrolled Home (#247, #675), past the last one's two seconds so it's a first Back.
                    SystemClock.sleep(3_000);
                    return HomeBack.backScrolled();
                }));
        // A story Facebook's own detection marked as made with AI, one only its creator labelled as AI,
        // and a reel whose GenAI attribution carries the detected flag, at both levels a page of reels
        // enters.
        probes.put(PatchFamily.AI_DETECTED_POSTS, Arrays.asList(
                () -> FeedGuardForTests.hides(Category.ORGANIC, new GraphQLStory(), FeedGuardForTests.detectedInfo(true)),
                () -> FeedGuardForTests.hidesLabelled(Category.ORGANIC, new GraphQLStory(),
                        FeedGuardForTests.detectedInfo(false), FeedGuardForTests.selfDisclosureInfo(true)),
                () -> FeedGuardForTests.hidesAiReel(new FeedGuardForTests.ReelItem(FeedGuardForTests.reelModel(true))),
                () -> {
                    FeedGuardForTests.ReelItem reel = new FeedGuardForTests.ReelItem(FeedGuardForTests.reelModel(true));
                    Section section = new Section(new ArrayList<>(Arrays.asList(new Reel(), reel)));
                    FeedGuardForTests.aiReelSections(Collections.singletonList(section));
                    return !section.items.contains(reel);
                }));
        // A story whose own words hold a phrase from the hide list, and one drawn as a photo, which
        // the kinds of post switches read without any list. Paused, the list reads empty too. The
        // last is a story that shares another, with no words on either.
        // Saved here, with the context, so a probe run without one reads it rather than loading it.
        Settings.HIDDEN_WORDS.save("spoiler");
        Settings.HIDE_POSTS_OVER_REACTIONS.save(app.morphe.extension.facebook.feed.ReactionCeiling.K1);
        Settings.HIDE_POSTS_OLDER_THAN.save(app.morphe.extension.facebook.feed.PostAge.ONE_DAY);
        probes.put(PatchFamily.POST_WORDS, Arrays.asList(
                () -> FeedGuardForTests.hidesByWords(Category.ORGANIC, new GraphQLStory(),
                        FeedGuardForTests.postText("Big SPOILER inside")),
                () -> FeedGuardForTests.hidesPhotoPost(Category.ORGANIC),
                () -> FeedGuardForTests.hidesPopularPost(Category.ORGANIC),
                () -> FeedGuardForTests.hidesRepost(Category.ORGANIC),
                () -> FeedGuardForTests.hidesOldPost(Category.ORGANIC)));
        // A story with a bumper is answered as one without, so no strip is drawn and no room kept, and a
        // header whose title plugin would add "Follow" is told it has nothing to add. A button's count
        // builder is told to give its zero answer, so the button shows its word.
        probes.put(PatchFamily.POST_PROMPTS, Arrays.asList(
                () -> !PostPrompts.keep(true),
                () -> !PostPrompts.showFollowLink(true),
                // A header the subscribe check said no to isn't given a Follow text by the plugin picker.
                () -> {
                    PostPrompts.showFollowLink(false);
                    return PostPrompts.hideFollowRoute();
                },
                // A collab or partnership header's own " · Follow" comes back empty.
                () -> PostPrompts.followText(" · Follow").length() == 0,
                // A header the X check says yes to is drawn as one without the X.
                () -> !PostPrompts.showPostX(true),
                // So is the Reels row's header in the feed.
                () -> !PostPrompts.showReelsRowX(true),
                // A group reel's author line hears its Join button's flag is off (#649).
                () -> PostPrompts.reelJoinButton(1) == 0,
                PostPrompts::hidePostCounts,
                // The reaction preview is left undrawn only while the patch runs.
                PostPrompts::hideReactionPreview,
                () -> PostPrompts.hideReactionPreview(true),
                // So is the count beside a comment's faces (#483).
                () -> PostPrompts.commentReactionCount(12, true) == 0,
                // A Like button's icon is noted, and with a count it takes the post's faces (#541).
                // Hide the reaction preview on posts overrules it, so it's off for this probe.
                () -> {
                    Settings.HIDE_POST_REACTIONS.save(false);
                    try {
                        Object thumb = new Object();
                        LikeButtonFaces.remember(thumb, null);
                        return LikeButtonFaces.remembering() && LikeButtonFaces.facesFor(thumb, "12") != null;
                    } finally {
                        Settings.HIDE_POST_REACTIONS.save(true);
                    }
                },
                // Only the bling bar's reaction segments go, its comment and share counts staying (#721).
                () -> PostPrompts.blingBarSegment(0b111, 0),
                // A button's number reads short (#721).
                () -> !"43,878".equals(PostPrompts.postCountNumber(43878, "43,878")),
                // So is the count beside a post's faces, which Keep the reaction count would keep (#721).
                () -> countHidden(() -> PostPrompts.reactionCount("56") == null),
                // And the count under a post card in search results.
                () -> countHidden(() -> PostPrompts.searchReactionCount("13") == null),
                // Keep the reaction count keeps it, the faces still going (#721).
                () -> PostPrompts.blingBarSegment(0b111 | (0b100 << 16), 0) && !PostPrompts.blingBarSegment(0b111 | (0b100 << 16), 2),
                // A reaction picked in Reactions to leave out of previews is left out of them (#721).
                () -> {
                    Settings.PREVIEW_LEFT_OUT_REACTIONS.save("haha");
                    try {
                        return ReactionsLeftOut.leaveOut(new Object(), "115940658764963");
                    } finally {
                        Settings.PREVIEW_LEFT_OUT_REACTIONS.save("");
                    }
                },
                // The friend bubbles over a post's media are left out.
                PostPrompts::hideReactionBubbles,
                // So is the line naming who reacted.
                PostPrompts::hideReactorNames));
        // A post header gets no person to draw a picture from, a comment row no picture to add, and a
        // reel's author line takes Facebook's no-picture layout. A group reel's member picture gets a
        // Page's corner.
        probes.put(PatchFamily.PROFILE_PICTURES, Arrays.asList(
                () -> ProfilePictures.feedPicture("person") == null,
                () -> ProfilePictures.commentPicture("picture") == null,
                () -> ProfilePictures.reelPictureHidden(false),
                () -> ProfilePictures.reelGroupPictureCorner() != 0));
        // A post the store remembers is dropped by the feed guard while the switch is on, and a reel
        // on screen a second goes on the list with Count reels you swipe past (#783).
        probes.put(PatchFamily.SEEN_POSTS, Arrays.asList(SeenPostsForTests::hidesARememberedPost,
                SeenPostsForTests::countsAReelSwipedPast));
        // The pill socket's yes for Meta AI's questions is answered as a no, so it draws no row for
        // them, and its default way of drawing a pill drops one typed meta_ai. The call-to-action
        // selector hears Meta AI's question chips don't apply, and the caption deep dive reads as missing.
        probes.put(PatchFamily.META_AI_QUESTIONS, Arrays.asList(
                () -> !MetaAiQuestions.keep(1, MetaAiQuestions.META_AI_PILL),
                () -> MetaAiQuestions.dropsDefaultPill(MetaAiQuestions.META_AI_TYPE),
                () -> MetaAiQuestions.hidesQuestionButton(MetaAiQuestions.QUESTION_BUTTON),
                MetaAiQuestions::hidesQuestionsBelowCaption));
        // A post header's yes to rotating its subtitle is answered as a no, so it keeps the one line.
        probes.put(PatchFamily.POST_DATES, Collections.singletonList(() -> !PostDates.cycling(true)));
        // A post's cut text is answered with null, so Facebook keeps the whole text with no See more,
        // and a post starts whole, so the first tap folds it. A reel caption starts whole too (#268),
        // and an open one gets its dark box (#419).
        probes.put(PatchFamily.FULL_POST_TEXT, Arrays.asList(
                () -> FullPostText.cut(new SpannableString("x"), "a story") == null,
                () -> !FullPostText.allowTruncation(true),
                () -> FullPostText.reelCaptionExpanded(false),
                () -> app.morphe.extension.facebook.feed.CaptionBackdrop.forCaption(Integer.MAX_VALUE, "Sunset at the lake") != null,
                // A long reel name keeps all its letters (#649).
                () -> app.morphe.extension.facebook.feed.CaptionBackdrop.reelNameChars("Aurora Borealis Observatory", 16) != 16,
                // A bold heading loses its bold (#639).
                () -> {
                    Spannable heading = new SpannableString("So Beautiful");
                    heading.setSpan(new StyleSpan(Typeface.BOLD), 0, heading.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    return FullPostText.plain(heading) != heading;
                },
                // A styled post's own size goes (#639).
                () -> FullPostText.plainSize(64) == 0));
        probes.put(PatchFamily.TRANSLATE_POSTS, Collections.singletonList(() -> {
            PostTranslationForTests.noNetwork();
            Spannable post = new SpannableString("Una frase en otro idioma");
            return PostTranslation.shown(PostTranslation.text(post)) != post;
        }));
        // A shared post's menu gets the See who shared row below Facebook's.
        probes.put(PatchFamily.WHO_SHARED, Collections.singletonList(WhoSharedForTests::addsARow));
        // The swipeable row's no from its feed check is answered as a yes, and a layout the poster
        // picked answers that it doesn't apply, and a photo post's media frame gets rounded corners (#690).
        probes.put(PatchFamily.PHOTO_CAROUSEL, Arrays.asList(() -> PhotoCarousel.carousel(0),
                () -> PhotoCarousel.skipLayout("com.facebook.feedplugins.attachments.album.PhotoLayoutFramePlugin"),
                RoundedFeedMediaForTests::roundsAFrame));
        // A graphic post with a Learn more button loses its cover, and its older flags don't bring it back.
        probes.put(PatchFamily.SENSITIVE_COVERS, Arrays.asList(SensitiveCoversForTests::uncoversAPost,
                SensitiveCoversForTests::ignoresItsFlags));
        // A post marked for automatic translation reads as one to translate on request, the reels
        // footer hears a caption can't be translated by itself, so it asks for nothing, a Reels
        // query asks the server for captions as written, an auto-translated comment reads as one
        // shown as written, and a comment's See translation handler is tapped once the main thread
        // is free.
        probes.put(PatchFamily.AUTO_TRANSLATION, Arrays.asList(AutoTranslationForTests::keepsThePost,
                AutoTranslationForTests::keepsTheCaption, AutoTranslationForTests::asksForCaptionsAsWritten,
                AutoTranslationForTests::keepsTheComment, TranslateCommentsForTests::tapsTheLink,
                // A post's See translation link is left out (#638).
                AutoTranslationForTests::hidesTheLink));
        // The Feeds tab's yes to a title row is answered as a no, its filters go to a container
        // that's never on screen, and its posts get no room for them. The room follows what the
        // tab did with its filters, so that probe builds a tab first.
        probes.put(PatchFamily.FEEDS_HEADER, Arrays.asList(
                () -> !FeedsHeader.navBar(true),
                () -> FeedsHeader.hidesFilters(new FrameLayout(RuntimeEnvironment.getApplication())),
                () -> {
                    FeedsHeader.hidesFilters(new FrameLayout(RuntimeEnvironment.getApplication()));
                    return !FeedsHeader.roomForFilters(true);
                }));
        probes.put(PatchFamily.SPONSORED_STORIES, Collections.singletonList(FeedFilter::hideSponsoredStories));
        // A tray of a friend's bucket, a suggested one and one labelled SUGGESTED keeps only the friend's,
        // a Page's bucket leaves it, and so does a bucket you've watched.
        // A friend's bucket leaves and yours stays (#616).
        // With Show only watched stories on, the tray keeps only what you've watched (#340).
        // The Create story tile leaves the tray's tile list (#445).
        // Facebook's own trip back to the row's start is held (#764).
        probes.put(PatchFamily.SUGGESTED_STORIES, Arrays.asList(allStories(SuggestedStoriesForTests::hidesSuggestions),
                allStories(SuggestedStoriesForTests::hidesPageStories), allStories(SuggestedStoriesForTests::hidesSeenStories),
                allStories(SuggestedStoriesForTests::hidesPeopleStories),
                SuggestedStoriesForTests::keepsOnlyWatchedStories, SuggestedStoriesForTests::hidesCreateStory,
                SuggestedStoriesForTests::keepsTheRowsPlace));
        // A forward tap on a bucket's last card gets the completion's reason (#380).
        probes.put(PatchFamily.STORY_AUTO_ADVANCE, Arrays.asList(StoryAdvance::waitForTap, StoryAdvance::loop,
                () -> StoryAdvance.lastCardTap(NavigationReason.TAP_FORWARD)));
        // The story viewer's report of the stories you viewed goes out whole, and with Mark as seen
        // on a marked card goes alone and the button follows the card on screen.
        probes.put(PatchFamily.STORY_SEEN, Arrays.asList(
                StorySeenForTests::holdsABatch,
                StorySeenForTests::sendsOnlyTheMarked,
                StorySeenForTests::pointsTheButton));
        // A Story video's upload asks for high quality.
        probes.put(PatchFamily.PINCH_TO_ZOOM, Collections.singletonList(PinchZoomForTests::zoomsAPhoto));
        probes.put(PatchFamily.STORY_UPLOAD_HD, Collections.singletonList(() -> "high".equals(StoryUpload.quality("standard"))));
        // A feed photo's upload takes Facebook's HD path.
        probes.put(PatchFamily.PHOTO_UPLOAD_HD,
                Collections.singletonList(PhotoUploadForTests::raisesAFeedPhoto));
        // A tile in the stories row comes out round.
        probes.put(PatchFamily.STORIES_TRAY_CIRCLES,
                Collections.singletonList(app.morphe.extension.facebook.stories.StoriesTrayCirclesForTests::rounds));
        // A single tap in a story waits to see whether a second one comes.
        probes.put(PatchFamily.STORY_TAPS,
                Collections.singletonList(app.morphe.extension.facebook.stories.StoryTapsForTests::holdsATap));
        // A story's credit line leaves its credits out, its suggested replies draw nothing, the "Add to
        // story" card stays out of the list, the viewer's list loses every create card (#521), its
        // card gets a progress bar and the cube between people stays flat (#521).
        probes.put(PatchFamily.STORY_VIEWER_CLEANUP, Arrays.asList(
                app.morphe.extension.facebook.stories.StoryViewerCleanup::hideCredits,
                app.morphe.extension.facebook.stories.StoryViewerCleanup::hideReplySuggestions,
                app.morphe.extension.facebook.stories.StoryViewerCleanup::hideCreateStoryCard,
                app.morphe.extension.facebook.stories.StoryViewerCleanup::hideFollow,
                app.morphe.extension.facebook.stories.StoryViewerCleanup::hideReplyBar,
                () -> !app.morphe.extension.facebook.stories.StoryViewerCleanup.showUpNext(true),
                app.morphe.extension.facebook.stories.StoryViewerCleanup::hideUpNextChooser,
                app.morphe.extension.facebook.stories.StoryViewerCleanup::hideInterestPrompt,
                () -> !app.morphe.extension.facebook.stories.StoryViewerCleanup.hideTime(true),
                () -> app.morphe.extension.facebook.stories.StoryViewerCleanup.showsTimeLine("10h"),
                app.morphe.extension.facebook.stories.StoryViewerCleanupForTests::dropsACreateCard,
                app.morphe.extension.facebook.stories.StoryProgressBarForTests::drawsABar,
                app.morphe.extension.facebook.stories.StoryViewerCleanupForTests::flattensACubeTurn));
        // A profile picture in the feed, beside a comment and on a profile draws without its ring.
        probes.put(PatchFamily.STORY_RINGS, Arrays.asList(
                () -> !app.morphe.extension.facebook.stories.StoryRings.feedRing(1),
                app.morphe.extension.facebook.stories.StoryRings::hideCommentRing,
                () -> app.morphe.extension.facebook.stories.StoryRings.profileRing("ring") == null));
        // A photo's song gets the longer clip.
        probes.put(PatchFamily.STORY_MUSIC_LENGTH, Collections.singletonList(() -> StoryMusic.clipLength(15000) == 30000));
        probes.put(PatchFamily.SPONSORED_REELS, Arrays.asList(
                () -> {
                    VideoAd ad = new VideoAd();
                    return !ReelsAdFilter.withoutAds(Arrays.asList(new Reel(), ad), AD).contains(ad);
                },
                () -> {
                    VideoAd ad = new VideoAd();
                    Section section = new Section(new ArrayList<>(Arrays.asList(new Reel(), ad)));
                    ReelsAdFilter.withoutAdSections(Collections.singletonList(section), AD);
                    return !section.items.contains(ad);
                },
                () -> ReelsAdFilter.holdsAdPill(
                        "com.facebook.feedback.comments.plugins.indicatorpill.reelsadsfloatingcta.ReelsAdsFloatingCtaPlugin"),
                // A profile's Reels tab sends no query for its ads.
                ReelsAdFilter::holdProfileReelAds,
                // The feed's Reels row gets no ad tile from its pool.
                ReelsAdFilter::holdRowAd,
                ReelsAdFilter::holdPromotion));
        // A search results page leaves its SEARCH_ADS module out.
        probes.put(PatchFamily.SPONSORED_SEARCH, Collections.singletonList(SearchAdFilterForTests::dropsAnAd));
        // A timeline story with sponsored data isn't drawn on a profile.
        probes.put(PatchFamily.SPONSORED_PROFILE_POSTS,
                Collections.singletonList(ProfileAdFilterForTests::hidesASponsoredStory));
        // The note bubble over a profile picture is left out of its Bloks children.
        // So are Add friend and Follow on a person in search results.
        probes.put(PatchFamily.PROFILE_NOTES, Arrays.asList(ProfileNotesForTests::hidesANote,
                () -> app.morphe.extension.facebook.profile.ProfileButtons.searchAddFriend(new Object()) == null,
                () -> app.morphe.extension.facebook.profile.ProfileButtons.searchFollow(new Object()) == null));
        // Your own profile's count line shows the number you typed.
        probes.put(PatchFamily.LOCAL_PROFILE_COUNTS,
                Collections.singletonList(app.morphe.extension.facebook.profile.LocalProfileCountsForTests::swapsAFriendsCount));
        // Your own friends list, read to its end, is kept on the phone.
        probes.put(PatchFamily.FRIEND_LIST, Collections.singletonList(FriendListForTests::keepsAList));
        // A post of yours your profile's timeline draws is kept for the delete list.
        probes.put(PatchFamily.DELETE_OWN_POSTS, Collections.singletonList(OwnPostsForTests::keepsAPost));
        // A post's row loses Facebook's own Save and Like, a video post's row gets Download, and the
        // row goes without its own tap. With every switch on, hiding Save wins over adding it (#541).
        probes.put(PatchFamily.POST_ACTION_BUTTONS, Arrays.asList(
                PostActionButtonsForTests::hidesSave,
                PostActionButtonsForTests::hidesLike,
                PostActionButtonsForTests::hidesStars,
                PostActionButtonsForTests::addsDownload,
                PostActionButtonsForTests::leavesTheTapOff,
                // The row's count picker writes Save's count (#721).
                PostActionButtonsForTests::countsSaves,
                // A row with Save added keeps its counts before Save's word (#721).
                PostActionButtonsForTests::keepsCountsBeforeWords,
                // The classic row goes straight to its icons (#778).
                PostButtonIcons::iconsOnly,
                // The Send message bar under a post is told it doesn't apply (#609).
                () -> SendMessageCta.hidesSendMessage(SendMessageCta.SEND_MESSAGE)));
        // Marketplace's feed query asks to skip its ads, an ads-only query isn't sent, and a search
        // answer loses its ad.
        probes.put(PatchFamily.SPONSORED_MARKETPLACE, Arrays.asList(
                MarketplaceAdFilterForTests::asksTheFeedToSkipAds,
                MarketplaceAdFilterForTests::holdsBackAnAdsQuery,
                MarketplaceAdFilterForTests::dropsASearchAd));
        // A game's ad load is answered with no ad.
        probes.put(PatchFamily.GAME_ADS, Collections.singletonList(
                () -> GameAds.heldPromise("{\"type\":\"loadadasync\",\"content\":{\"promiseID\":\"1\"}}") != null));
        // A reel's product card is answered away, and so are a feed post's product footer, the
        // comment sheet's floating card, a reel's storefront card and a profile's shop banner tag.
        probes.put(PatchFamily.AFFILIATE_LINKS, Arrays.asList(
                () -> !AffiliateLinks.keepReelCard(true),
                () -> AffiliateLinks.keepFooter("footer") == null,
                () -> AffiliateLinks.keepCommentCard(new Object()) == null,
                () -> AffiliateLinks.keepReelCtas(null, Collections.singletonList(ReelCta.STOREFRONT)) != null,
                () -> AffiliateLinks.keepProfileEntry("REELS_VDD") == null));
        // A Remix chip under a reel, the Follow and Following buttons beside its author, both
        // footer queries, a Threads card between reels, and a reel starting outside Clean mode.
        probes.put(PatchFamily.REEL_DECLUTTER, Arrays.asList(
                () -> ReelDeclutter.filterChips(Arrays.asList(new TypedFeedUnit("XFBFBShortsRemixAttribution"))) != null,
                // The audio line goes under its own switch.
                () -> ReelDeclutter.filterChips(Arrays.asList(new TypedFeedUnit("XFBFBShortsSoundtrackTitle"))) != null,
                // So does the Reels tab's own audio line row. With Show the post date on reels on as
                // well the row stays to carry the date (#496), so it's off for this probe.
                () -> {
                    Settings.SHOW_REEL_POST_DATE.save(false);
                    try {
                        return ReelDeclutter.hideAudioLine(null);
                    } finally {
                        Settings.SHOW_REEL_POST_DATE.save(true);
                    }
                },
                // And "Made with Edits" under the caption.
                ReelDeclutter::hideEditsLabel,
                // A reel's "AI info" label, left out of its attributions (#574).
                () -> ReelDeclutter.filterAiLabel(Arrays.asList(new TypedFeedUnit("XFBFBShortsGenAITransparencyAttribution"))) != null,
                // And the "Show your support" label, the Stars attribution, in the same lists (#689).
                () -> ReelDeclutter.filterAiLabel(Arrays.asList(new TypedFeedUnit("XFBFBShortsSendStarsAttribution"))) != null,
                // And its words on the line under the author.
                () -> ReelDeclutter.aiLabelWords("AI content") == null,
                // And the button on that line, built from the reel's own AI fields.
                () -> ReelDeclutter.hideAiLabelButton(new Object()),
                // A reel caption's runs of hashtags (#594).
                () -> !"Drive #a #b".contentEquals(ReelDeclutter.captionText("Drive #a #b")),
                // And from the label screen readers get for it.
                () -> !"Drive #a #b".contentEquals(ReelDeclutter.captionLabel("Drive #a #b")),
                // And the "Made with Edits" pill over a feed video (#314).
                ReelDeclutter::hideEditsPill,
                // A stalled video's slow connection message.
                ReelDeclutter::hideSlowConnectionMessage,
                // A feed or search video's full-screen and picture-in-picture buttons (#478).
                ReelDeclutter::hideFeedVideoFullscreen,
                ReelDeclutter::hideFeedVideoPip,
                // The Add friend sheet over a reel a non-friend shared (#486).
                ReelDeclutter::hideSharedReelFriendSheet,
                // The UP NEXT bar's lookup and the videos it hands out (#367), and its room (#375).
                ReelDeclutter::skipUpNextFetch,
                ReelDeclutter::hideUpNextVideos,
                ReelDeclutter::skipUpNextRoom,
                ReelDeclutter::hideFollowButton,
                ReelDeclutter::hideFollowingButton,
                ReelDeclutter::skipHotComment,
                ReelDeclutter::skipSocialBubbles,
                ReelDeclutter::skipCaptionComment,
                ReelMidCardsForTests::dropsAThreadsCard,
                FollowedReelsForTests::dropsANotFollowedReel,
                () -> ReelCleanMode.startClean(false),
                // Its button takes the sticky way, and a reel taken out keeps it (#304).
                () -> ReelCleanMode.stickyClean(false),
                () -> ReelCleanMode.cleanButtonState(ReelCleanMode.markLeftClean(new Object[] {Boolean.FALSE})[0]) == Boolean.TRUE,
                // And that kept button is laid over the details, not under them (#329).
                () -> ReelCleanMode.cleanButtonState(ReelCleanMode.markLeftClean(new Object[] {Boolean.FALSE})[0]) == Boolean.TRUE
                        && ReelCleanMode.floatCleanButton(),
                ReelLoopForTests::stopsAReel,
                // A video whose audio Facebook would pick in Spanish is asked for no language.
                () -> !"es".equals(OriginalAudio.language("es")),
                // And a video's dubbed tracks are dropped as its manifest is read (#148).
                () -> !OriginalAudio.dubbing(true),
                () -> OriginalAudio.filtering(0) != 0,
                // The search pill is answered as empty only while the patch runs.
                ReelDeclutter::hideSearchPill,
                // So is the prompt over a reel's comments.
                () -> ReelDeclutter.commentSearchPrompt(new Object()) == null,
                // And the search bar over a reel opened from a profile.
                () -> ReelDeclutter.searchBarPart(new Object()) == null,
                // A sidebar button's count loses its number only while the patch runs.
                () -> !"12".equals(ReelDeclutter.countText("12")),
                // With the numbers kept, a whole one reads short (#721).
                () -> {
                    Settings.HIDE_REEL_COUNTS.save(false);
                    try {
                        return !"43,878".equals(ReelDeclutter.countText("43,878"));
                    } finally {
                        Settings.HIDE_REEL_COUNTS.save(true);
                    }
                },
                // The sidebar's Save button is skipped only while the patch runs.
                () -> ReelDeclutter.hideSidebarButton(SidebarIcon.BOOKMARK),
                // The direct WhatsApp button has its own switch in the same type walk.
                () -> ReelDeclutter.hideSidebarButton(SidebarIcon.APP_WHATSAPP),
                // A reel with comments off gets its Comment button only while the patch runs.
                () -> ReelDeclutter.showsCommentButton(false),
                // A video author's Subscribe pill stays out of the viewer's row and a shared row's slot (#291).
                () -> !ReelDeclutter.showAuthorPill(true, true),
                () -> {
                    ReelDeclutter.noteAuthorPill(true);
                    return ReelDeclutter.authorPillSlot(new Object()) == null;
                },
                // And the fan-subscription pill some Pages get in that row's slots.
                () -> ReelDeclutter.fanPillSlot(new Object()) == null,
                // So is the speaker button under it.
                () -> !ReelDeclutter.showsSoundButton(true),
                // And the footer's speaker, when the footer builds it.
                () -> ReelDeclutter.soundButton(new Object()) == null,
                // The rewind and forward buttons beside a paused reel's play button stay out (#665).
                () -> !app.morphe.extension.facebook.reels.PausedReelButtons.showsSkipButtons(1),
                // Move the speaker above the three dots hands it from the corner to the side column.
                () -> {
                    Object reel = new Object();
                    Object corner = new Object();
                    ReelDeclutter.sideColumnComing(reel);
                    ReelDeclutter.rememberCorner(reel, corner);
                    return ReelDeclutter.speakerStays(new Object(), reel) == null && corner != null;
                },
                () -> ReelDeclutter.speakerLayout(false),
                // A tile of the feed's Reels row skips its clip and plays to the end.
                () -> !ReelDeclutter.allowsPreviewClip(true),
                () -> ReelDeclutter.previewClipEnd(1000) != 1000,
                // A feed video's player asking for more right after the tap gets none.
                () -> {
                    FeedVideoAlone.feedVideoTapped();
                    return FeedVideoAlone.holdsBack(new Object());
                },
                // So does a reel's data source as the reels viewer opens from the feed. A feed reel's
                // origin: an ordinary video post's ("newsfeed::feed_story") keeps Facebook's answer (#237).
                () -> {
                    FeedVideoAlone.reelsViewerOpening("newsfeed::fb_shorts_native_in_feed_unit");
                    return FeedVideoAlone.seedOnly(new Object());
                },
                // And that viewer's list shows no loading page after the video.
                FeedVideoAloneForTests::dropsTheLoadingPage,
                // Watch again at the end of a feed video replays it in place instead of opening Reels (#403).
                () -> !WatchAgain.opensElsewhere(true),
                // A video tapped in Saved plays in the video player instead of the Reels viewer (#404).
                () -> SavedVideos.staysInPlayer("vod_watchfeed_saved"),
                // The next video isn't held back to ask "Are you still watching?" (#427).
                () -> !StillWatching.idle(1),
                // A reel Facebook would fit between black bars fills the screen (#453).
                ReelFillForTests::fillsAFullScreenReel,
                // A reel filled taller than its player sits in the middle instead of Facebook's place (#654).
                ReelFillForTests::centersATallFilledReel,
                // With Fill off, a fitted reel under the see-through tab bar goes on the bottom edge (#793).
                () -> {
                    Settings.FILL_REELS.save(false);
                    try {
                        return ReelFillForTests.setsAFittedReelOnTheBottomEdge();
                    } finally {
                        Settings.FILL_REELS.save(true);
                    }
                }));
        // A reel that would get the interest prompt is answered as one that doesn't.
        probes.put(PatchFamily.REEL_PROMPTS, Collections.singletonList(() -> !ReelPrompts.keep(true)));
        // The Reels batcher's send of the reels you watched never reaches its executor, and a live
        // video is left out of the message its viewers are counted with.
        probes.put(PatchFamily.REEL_WATCH_HISTORY, Arrays.asList(
                SeenStateSendForTests::heldBack,
                () -> LiveViewerCount.hold(true)));
        // A Reels rerank that put an older reel first hands the newer one the first slot.
        probes.put(PatchFamily.NEWEST_REELS_FIRST, Collections.singletonList(NewestReelsForTests::putsTheNewestFirst));
        // A double tap on a reel finds no handler and no heart, the reel like helper finds no key and
        // sends no like from a double tap, a feed attachment leaves its double tap unhandled, and a
        // photo on Home reports no double tap and sends no like.
        probes.put(PatchFamily.DOUBLE_TAP_LIKE, Arrays.asList(
                () -> DoubleTapLike.handler(new Object()) == null,
                () -> DoubleTapLike.heart(new Object()) == null,
                DoubleTapLike::holdBackReelLike,
                () -> DoubleTapLike.holdBackLike("DOUBLE_TAP"),
                DoubleTapLike::holdBackTap,
                () -> DoubleTapLike.holdBackFeedTap(null),
                DoubleTapLike::holdBackFeedLike));
        // A tap on Like under a post, beside a reel or under a comment, on Follow in a post or
        // beside a reel, or on a story's reaction, is held while a question goes up.
        probes.put(PatchFamily.ASK_BEFORE_LIKE, Arrays.asList(
                () -> asksBeforeALike(AskBeforeLike.POST_FOOTER),
                () -> asksBeforeALike(AskBeforeLike.REEL),
                () -> asksBeforeALike(AskBeforeLike.COMMENT),
                () -> asksBeforeALike(AskBeforeLike.POST_TOUCH),
                () -> asksBeforeALike(AskBeforeLike.POST_FOLLOW),
                () -> asksBeforeALike(AskBeforeLike.REEL_COLLAB_FOLLOW),
                () -> asksBeforeALike(AskBeforeLike.STORY_REACTION)));
        // Facebook's double-tap skip test, read as off, is answered on, and the seconds it shows stay hidden.
        probes.put(PatchFamily.DOUBLE_TAP_SKIP, Arrays.asList(
                () -> DoubleTapSkip.flag(false),
                () -> {
                    View label = new View(RuntimeEnvironment.getApplication());
                    DoubleTapSkip.label(label, View.VISIBLE);
                    return label.getVisibility() != View.VISIBLE;
                }));
        // A reel tap gets the controls in place of the pause, they stay up longer, and the unified player hides them.
        probes.put(PatchFamily.TAP_SHOWS_CONTROLS, Arrays.asList(
                () -> TapShowsControls.showControls(false),
                () -> TapShowsControls.hideDelay(1000L) != 1000L,
                () -> !TapShowsControls.skipHide(true)));
        // A double tap on a reel opens its comments in place of a like, a long press does too, and neither
        // a heart plays nor a like from a double tap is sent while the first switch is on.
        probes.put(PatchFamily.REEL_GESTURES, Arrays.asList(
                ReelGesturesForTests::doubleTapOpens,
                ReelGesturesForTests::longPressOpens,
                () -> DoubleTapLike.heart(new Object()) == null,
                () -> DoubleTapLike.holdBackLike("DOUBLE_TAP")));
        // A long press on a reel goes to Facebook's speed-up wherever it lands, the reel gets its
        // release listener, a hold speed of normal becomes 2x, the lift of a hold puts the speed back,
        // and that lift's speed is the one the reel had before the hold.
        // Each in a build with Hold a reel for 2x, as its patch's status says in one.
        probes.put(PatchFamily.REEL_HOLD, Arrays.asList(
                () -> ReelHoldForTests.withHold(() -> ReelHold.longPress(false)),
                () -> ReelHoldForTests.withHold(() -> ReelHold.anywhere(false)),
                // With Only on the right edge on, a press on a reel's right third.
                () -> ReelHoldForTests.withHold(() -> ReelHoldForTests.pressAt(290, false)),
                () -> ReelHoldForTests.withHold(() -> ReelHold.speedUp(false)),
                () -> ReelHoldForTests.withHold(() -> ReelHold.holdSpeed(1.0) != 1.0),
                () -> ReelHoldForTests.withHold(() -> {
                    ReelHold.held();
                    return ReelHold.release(false);
                }),
                ReelHoldForTests::putsBackTheSpeedBeforeAHold,
                // With Hold a feed video for 2x on, a finger down starts timing a hold.
                FeedVideoHoldForTests::startsTiming,
                // With Hide the pull down to lock hint on, the 2x pill's hint is drawn as the plain pill.
                ReelHoldForTests::hidesTheLockHint,
                // With Hide the 2x popups on, a 2x pill draws nothing.
                ReelHoldForTests::hidesThePill));
        // A speed picked on a reel is set on the next reel the viewer starts, and one picked on a
        // feed video on the next feed video. A full-screen video that isn't live, and isn't an ad,
        // gets Playback speed in its gear menu (#238).
        probes.put(PatchFamily.KEEP_REEL_SPEED, Arrays.asList(ReelSpeedForTests::keepsAPickedSpeed,
                ReelSpeedForTests::keepsAPickedVideoSpeed, ReelSpeedForTests::offersSlowerSpeeds,
                ReelSpeedForTests::gearOffersSlowerSpeeds, () -> ReplaySpeed.offerSpeed(0)));
        // A player's start with no tap before it is held, and Facebook's Autoplay setting reads Off.
        probes.put(PatchFamily.TAP_TO_PLAY, Arrays.asList(
                () -> {
                    TapToPlayForTests.forget();
                    return !TapToPlay.allowStart(new Object(), TapToPlayForTests.Trigger.BY_AUTOPLAY);
                },
                () -> {
                    TapToPlayForTests.forget();
                    return !TapToPlay.allowLegacyStart(new Object(), TapToPlayForTests.Trigger.BY_AUTOPLAY);
                },
                () -> {
                    // Inline feed video controls keeps the chosen setting, its button needs a player (#239).
                    Settings.INLINE_FEED_VIDEO_CONTROLS.save(false);
                    try {
                        return TapToPlay.autoplaySetting(TapToPlayForTests.Autoplay.ON) != TapToPlayForTests.Autoplay.ON;
                    } finally {
                        Settings.INLINE_FEED_VIDEO_CONTROLS.save(true);
                    }
                },
                () -> TapToPlay.showReelPlayButton(false),
                // A reel paused because its three-dot menu opened plays on (#475).
                TapToPlayForTests::keepsAReelPlayingUnderItsMenu,
                // A full screen video starts with its details and comments folded away (#242).
                CenteredFullscreenForTests::centersAVideo));
        // A long video left at 5:00 is saved, and its next start seeks back there.
        // A long video picks up where it was left, and a reel played on and a story viewed go on the
        // Recently watched list (#183).
        probes.put(PatchFamily.RESUME_LONG_VIDEOS, Arrays.asList(ResumePlaybackForTests::resumesALongVideo,
                RecentlyWatchedForTests::keepsAWatchedReel, StorySeenForTests::keepsAViewedStory,
                // Facebook's Menu gets a Recently watched row (#529).
                PausedHooksTest::addsTheRecentlyWatchedMenuRow));
        // A tap on the right third of a video you paused steps it a frame.
        probes.put(PatchFamily.FRAME_STEP, Collections.singletonList(FrameStepForTests::stepsAPausedVideo));
        // A new video's first choice plays the chosen quality rather than Facebook's.
        probes.put(PatchFamily.PLAYBACK_QUALITY, Collections.singletonList(QualityChoiceForTests::playsTheChosenQuality));
        // The repository's answer for one of Meta's families, a variable-font builder's, and React
        // Native's for a family Facebook registered there.
        probes.put(PatchFamily.SYSTEM_FONT, Arrays.asList(
                () -> OwnFont.replace(Typeface.SERIF, FontFamily.OPTIMISTIC_TEXT_APP_BOLD, -1) != Typeface.SERIF,
                () -> {
                    Object builder = new Object();
                    OwnFont.rememberVariation(builder, "'wght' 700");
                    return OwnFont.replaceBuilt(Typeface.SERIF, builder) != Typeface.SERIF;
                },
                () -> OwnFont.replaceReactNative(Typeface.SERIF, "Optimistic VF App Lite 500") != Typeface.SERIF));
        // The emoji typeface provider hears the phone's default typeface instead of running its own code,
        // and the maker of Meta's emoji picture addresses hears there's no picture for a chat's big emoji.
        probes.put(PatchFamily.SYSTEM_EMOJI, Arrays.asList(
                () -> SystemEmoji.typeface() != null,
                SystemEmoji::skipRemoteEmoji));
        probes.put(PatchFamily.EXTERNAL_BROWSER, Collections.singletonList(() -> {
            Activity browser = Robolectric.buildActivity(Activity.class,
                    new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/"))).create().get();
            boolean left = ExternalBrowser.redirect(browser, browser.getIntent());
            boolean started = shadowOf(browser).getNextStartedActivity() != null;
            assertEquals("the answer and what the browser did disagree", left, started);
            return left;
        }));
        probes.put(PatchFamily.STORY_DOWNLOAD, Arrays.asList(
                () -> {
                    StoryCard card = new StoryCard();
                    MediaDownload.saveStory(RuntimeEnvironment.getApplication(), card);
                    return card.asked;
                },
                // The menu offers Save on someone else's story.
                () -> MediaDownload.offersSave(false),
                // A photo Story with music gets Save photo beside Save.
                () -> StoryPhoto.menuTitle(new MusicPhotoStoryCard()) != null,
                // Save photo on more stories: so does one Facebook doesn't mark as made from a photo.
                () -> StoryPhoto.menuTitle(new UnmarkedPhotoStoryCard()) != null,
                // The recorder runs in every player Facebook builds, not only in stories.
                PlayerSourcesForTests::recordsAPlayer));
        // Every reel's sidebar gets the Download button, a reel on Facebook's older button layout gets
        // the newer one so it has the button too, and a reel whose caption was seen gets Copy caption.
        probes.put(PatchFamily.REEL_DOWNLOAD, Arrays.asList(ReelDownload::showsButton,
                () -> ReelDownload.verticalUfi(false), ReelCaptionForTests::addsTheRow));
        // A video post's menu and the viewer's menu get Download to phone, a video comment's sheet
        // gets Save video, and the video recorder keeps a player. Its copied-link option reads the
        // clipboard as a screen comes to the front.
        probes.put(PatchFamily.VIDEO_DOWNLOAD, Arrays.asList(
                VideoMenuItemForTests::addsAnItem,
                VideoMenuItemForTests::addsTheOpenItem,
                VideoMenuItemForTests::addsTheViewerRow,
                CommentVideoForTests::addsARow,
                PlayerSourcesForTests::recordsAVideoPlayer,
                ClipboardLinkForTests::readsTheClipboard));
        // Every photo the viewer opens offers Save photo, a photo post's menu gets Save photo, a GIF
        // comment's sheet gets Save GIF, a photo comment's sheet gets Save photo, and a Marketplace
        // listing's full-screen photo keeps its address for a long press to save. A photo you open
        // loads the CDN's own copy.
        probes.put(PatchFamily.PHOTO_DOWNLOAD, Arrays.asList(
                () -> PhotoSave.offersSaveFor(new com.facebook.graphservice.tree.TreeJNI("Photo")
                        .holding("should_show_profile_picture_guard", false), 0),
                PhotoMenuItemForTests::addsAnItem,
                CommentGifForTests::addsARow,
                CommentPhotoForTests::addsARow,
                ListingPhotoForTests::keepsTheAddress,
                FullSizePhotosForTests::opensAtFullSize));
        // A file downloaded from a post goes to the Downloads folder.
        probes.put(PatchFamily.FILE_DOWNLOADS, Collections.singletonList(FileDownloadsForTests::movesAFile));
        // A start from the launcher icon asks Facebook for the chosen tab.
        probes.put(PatchFamily.START_TAB, Collections.singletonList(StartTabRouteForTests::routes));
        // Home's request for its feed goes out for the most recent feed.
        probes.put(PatchFamily.FOLLOWING_HOME, Collections.singletonList(
                () -> FollowingHome.feedType(com.facebook.api.feedtype.FeedType.TOP_STORIES)
                        != com.facebook.api.feedtype.FeedType.TOP_STORIES));
        // The tab bar builder is told to leave Home out.
        probes.put(PatchFamily.MARKETPLACE_ONLY, Arrays.asList(
                MarketplaceOnlyForTests::hidesHome, MarketplaceOnlyForTests::quietsNotifications,
                MarketplaceOnlyForTests::skipsFeedPrefetch));
        // A seller's Marketplace page is told its View profile flag is on.
        probes.put(PatchFamily.SELLER_VIEW_PROFILE, Arrays.asList(
                MarketplaceSellerProfileForTests::givesSellersViewProfile,
                MarketplaceSellerProfileForTests::givesSellersViewProfileById));
        // A listing below the status bar is handed a safe area without the status bar in it.
        probes.put(PatchFamily.LISTING_GAP, Arrays.asList(ListingGapForTests::trimsAListing));
        // The tab bar builder is told to leave the Reels tab out.
        // Facebook's push of its Reels launcher shortcut is held back too.
        probes.put(PatchFamily.REELS_TAB, Arrays.asList(ReelsTabForTests::hidesTheTab,
                ReelsTabForTests::dropsTheShortcut));
        // The tab bar's count for the Reels tab reads none.
        probes.put(PatchFamily.REELS_TAB_DOT, Collections.singletonList(ReelsTabForTests::clearsTheDot));
        // The tab bar's count for the Friends tab reads none, and a launcher writer puts 0 on the icon.
        probes.put(PatchFamily.TAB_BADGES, Arrays.asList(TabBadgesForTests::clearsTheFriendsTab,
                TabBadgesForTests::clearsTheIcon));
        // The Friends tab comes off the bar, and a saved tab order puts Friends before Home.
        probes.put(PatchFamily.HIDDEN_TABS, Arrays.asList(HiddenTabsForTests::hidesTheTab,
                HiddenTabsForTests::reordersTheBar));
        // Facebook's own override of where the tab bar goes reads YES, for the bottom, where it read NO.
        // With the bar at the bottom, Facebook's check of whether it slides away answers yes. The top
        // bar's entry is told to move 0 and fade by 0. (A kept bottom bar has its own test: with every
        // switch on, the slide wins over it.) Facebook's big screen layout gate is answered no. A frame
        // of the main screen makes the top bar's background see-through. A long press on the profile
        // tab is taken, opening the Activity log.
        probes.put(PatchFamily.BOTTOM_TAB_BAR, Arrays.asList(
                () -> ProfileTabHold.held(new View(RuntimeEnvironment.getApplication()), new TimelineTab()),
                // Facebook's Search tab flag answers yes where the server said no (#706).
                () -> SearchTab.flag(0),
                // With Keyboard on a second tap, the tab's screen is made without its keyboard (#721).
                () -> {
                    Intent intent = new Intent();
                    SearchTab.tabIntent(intent);
                    return intent.hasExtra("hide_keyboard");
                },
                // Classic search icon gives the tab the top bar's magnifying glass (#721).
                () -> SearchTab.icon(TabIcon.GEN_AI_MAGNIFYING_GLASS) != TabIcon.GEN_AI_MAGNIFYING_GLASS,
                // The newer layout's tab bar goes back to Home first with Menu (#724).
                ClassicTabsForTests::restoresTheBar,
                // A Menu button Facebook left nothing to run opens the Menu tab (#724).
                ClassicTabsForTests::opensMenu,
                () -> BottomTabBar.override(TriState.NO.ordinal()) == TriState.YES.ordinal(),
                () -> BottomTabBar.bigScreenLayout() >= 0,
                TabBarScrollAway::slidesAway,
                () -> TabBarScrollAway.topBarOffset("app_header_container", -120) == 0,
                () -> TabBarScrollAway.topBarFade("app_header_container", 1f) == 0f,
                TranslucentBarsForTests::makesABarSeeThrough,
                // A Top bar color paints the top bar (#671).
                TranslucentBarsForTests::paintsTheTopBar,
                // A Home feed picture goes behind the feed's list (#672).
                TranslucentBarsForTests::showsAFeedPicture,
                RoundedTabBarForTests::roundsTheBar,
                () -> {
                    View button = new View(RuntimeEnvironment.getApplication());
                    TopBarButtons.messengerButton(button);
                    return button.getVisibility() == View.GONE;
                },
                () -> TopBarButtons.messengerCount(3) == 0,
                () -> {
                    Object key = new Object();
                    TopBarButtons.barSpecKey("messenger", key);
                    return TopBarButtons.barBadgeCount(key, 3) == 0;
                },
                () -> {
                    View logo = new View(RuntimeEnvironment.getApplication());
                    TopBarButtons.facebookLogo(logo);
                    return logo.getAlpha() == 0f;
                }));
        // Facebook's dark mode controller answers dark where it answered light, and a picker's dark row turns light.
        probes.put(PatchFamily.FORCE_DARK_MODE, Arrays.asList(ForceDarkModeForTests::forcesDark,
                PickerTextForTests::turnsLight));
        // Black cards: a card's dark grey takes the page's black, where the theme alone keeps it near black.
        // Lines between posts: a feed row paints the gap under its content.
        probes.put(PatchFamily.AMOLED_THEME, Arrays.asList(
                () -> {
                    DarkMode.answer(true);
                    return AmoledTheme.apply(0xFF333334, Surface.CARD_BACKGROUND) == 0xFF000000;
                },
                () -> {
                    DarkMode.answer(true);
                    return FeedGapsForTests.drawsTheGap();
                }));
        // With an accent picked, the verified mark beside a name takes it too (#721).
        Settings.ACCENT_COLOR.save(AccentColor.Preset.GREEN);
        probes.put(PatchFamily.ACCENT_COLOR, Collections.singletonList(
                () -> AccentColor.fds(0xFF0866FF, Surface.VERIFIED_BADGE) != 0xFF0866FF));
        // Material You: a server colour in dark mode takes the palette's (D#527).
        probes.put(PatchFamily.MATERIAL_YOU_THEME, Collections.singletonList(MaterialYouForTests::recolours));
        // A request for a post's comments that names no order asks for the chosen one, and with
        // All comments chosen, the menu its answer draws is picked in, and a post's three-dot menu
        // gets Comment order (#794).
        probes.put(PatchFamily.DEFAULT_COMMENT_ORDER, Arrays.asList(
                DefaultCommentOrderForTests::asksForTheChosenOrder,
                DefaultCommentOrderForTests::picksInTheMenu,
                DefaultCommentOrderForTests::addsAPostMenuRow));
        // A comment sheet's summary and the one under a post get a no from their sockets' checks.
        probes.put(PatchFamily.META_AI_SUMMARIES, Arrays.asList(
                () -> MetaAiSummaries.holds(MetaAiSummaries.SHEET_SUMMARY),
                () -> MetaAiSummaries.holds(MetaAiSummaries.POST_SUMMARY),
                // The comment shown in a summary's place comes without the reply Facebook picked for it (#460).
                () -> MetaAiSummaries.hidesPreviewReply(0)));
        // The comment box's check answers no for its GIF and sticker buttons, a long press on Like
        // returns before the reaction picker opens, a comment starts with its replies open, an open
        // thread's replies page on as they're scrolled, a View more replies row takes a tap anywhere
        // on it, and the
        // check under a post's comments answers no for Related groups. A comment linking to a shop,
        // and one holding a phrase from the hide list, are left out of the comment section.
        probes.put(PatchFamily.COMMENT_SHEET_OPTIONS, Arrays.asList(
                () -> CommentSheetOptions.holdsButton(CommentSheetOptions.GIF_BUTTON),
                () -> CommentSheetOptions.holdsButton(CommentSheetOptions.STICKER_BUTTON),
                CommentSheetOptions::skipReactionPicker,
                () -> CommentSheetOptions.openReplyThreads(false),
                () -> new FakeReplyPager(1).layOut() > 0,
                // View hidden comments under a post loads as it's laid out (#678).
                () -> new FakeReplyPager(new Object(), 0, true).layOut() > 0,
                () -> CommentSheetOptions.drawsHideRepliesRow(true, false, null, null),
                () -> !CommentSheetOptions.viewMoreRepliesTextOnly(true),
                () -> CommentSheetOptions.holdsBottomContent(CommentSheetOptions.RELATED_GROUPS),
                () -> CommentSheetOptions.holdsPostComments(CommentSheetOptions.INLINE_COMMENTS),
                () -> CommentSheetOptions.holdsCommentReply(CommentSheetOptions.REPLY_PLUGIN),
                CommentSheetOptions::hidesCommenterBadge,
                () -> {
                    // Block button on comments keeps the dislike it redraws (#271).
                    Settings.COMMENT_BLOCK_BUTTON.save(false);
                    try {
                        return CommentSheetOptions.holdsCommentDislike();
                    } finally {
                        Settings.COMMENT_BLOCK_BUTTON.save(true);
                    }
                },
                CommentBlock::blockIcon,
                // A reaction list row drops Facebook's shared friending button for its own (#271).
                () -> ReactorBlock.sharedButton(new Object()) == null,
                // A reaction list asks for its pictures at a bigger size (#796).
                () -> !Integer.valueOf(112).equals(ReactorPictures.imageSize(112)),
                // A post's 3-dot menu gets Block for the one person who posted it (#714).
                PostBlockForTests::addsARow,
                () -> CommentSheetOptions.hidesComment(new GraphQLComment("https://s.shopee.vn/9zKs")),
                () -> CommentSheetOptions.hidesComment(new GraphQLComment("Big SPOILER inside")),
                () -> CommentSheetOptions.incomingTypers(3) == 0,
                () -> CommentSheetOptions.newCommentsPill("3 new comments").isEmpty(),
                CommentSheetOptions::holdsEmojiRow,
                // A held comment loses its Reply and its reactions (#607).
                () -> HeldComment.dropsOption(HeldOption.REPLY),
                () -> HeldComment.reactions(new Object()) == null,
                // Comments open with the keyboard closed (#594).
                () -> !CommentSheetOptions.keyboardOnFirstLoad(true),
                // A tap on a post's text, flyout context 5, leaves its comments closed (#594).
                () -> CommentSheetOptions.keepsCommentsClosed(5),
                // The avatar button leaves the comment box, the stickers' page leaves its drawer with
                // Plain emoji off, and the plain emoji go over that page with it on (#624).
                () -> CommentSheetOptions.holdsButton(CommentSheetOptions.AVATAR_BUTTON),
                () -> {
                    Settings.PLAIN_COMMENT_EMOJI.save(false);
                    try {
                        return !CommentSheetOptions.keepsStickerPage(1);
                    } finally {
                        Settings.PLAIN_COMMENT_EMOJI.save(true);
                    }
                },
                () -> {
                    FrameLayout page = new FrameLayout(RuntimeEnvironment.getApplication());
                    CommentSheetOptions.plainEmojiPage(page);
                    return page.getChildCount() == 1;
                },
                () -> {
                    // The bar along the bottom of a live video is held gone (#537).
                    View bar = new View(RuntimeEnvironment.getApplication());
                    LiveCommentBar.barBuilt(bar);
                    return bar.getVisibility() == View.GONE;
                },
                () -> {
                    // The line along the top of the comment box is taken off its background (#344).
                    View box = new View(RuntimeEnvironment.getApplication());
                    LayerDrawable border = new LayerDrawable(new Drawable[] {
                            new ColorDrawable(0xFF3E4042), new ColorDrawable(0xFF242526)});
                    border.setLayerInsetTop(1, 3);
                    box.setBackground(border);
                    CommentSheetOptions.flattenCommentBox(box);
                    return border.getLayerInsetTop(1) == 0;
                },
                () -> {
                    // And off the socket over the box, holding the emoji row (#344).
                    LayerDrawable border = new LayerDrawable(new Drawable[] {
                            new ColorDrawable(0xFF3E4042), new ColorDrawable(0xFF242526)});
                    border.setLayerInsetTop(1, 3);
                    CommentSheetOptions.flattenSocketLine(border);
                    return border.getLayerInsetTop(1) == 0;
                }));
        // A reel's comment sheet asking for two thirds of the screen gets all of it, a split-screen
        // launcher answers that it didn't open, a full-height sheet fills the screen, the reel
        // drawn above the comments is hidden, and a part-height sheet over the Reels tab lets a tap
        // above it through to the reel. Full height is a list choice, so it's saved here, as the
        // word list is above.
        Settings.COMMENTS_HEIGHT.save(app.morphe.extension.facebook.comments.CommentsHeight.FULL);
        probes.put(PatchFamily.FULL_HEIGHT_COMMENTS, Arrays.asList(
                () -> FullHeightComments.sheetHeight(0.66f) == 1f,
                FullHeightComments::skipSplitScreen,
                () -> FullHeightComments.fillsScreen(1f),
                PausedHooksTest::hidesTheVideoAboveTheComments,
                PausedHooksTest::letsATapThroughToTheReel,
                PausedHooksTest::searchesTheComments));
        // A word without @ in a post or comment box looks nobody up, and a list of people left open
        // by an earlier @ is closed.
        probes.put(PatchFamily.TAG_SUGGESTIONS, Arrays.asList(
                TagSuggestionsForTests::skipsAPlainWord,
                TagSuggestionsForTests::closesAListLeftOpen));
        // With Messenger installed, the card's show question answers no in Chats.
        probes.put(PatchFamily.MESSENGER_CARD, Collections.singletonList(MessengerCardForTests::hidesWithMessenger));
        // The notes tray's tiles go in Chats, and a promotion banner's show question answers no.
        probes.put(PatchFamily.CHAT_LIST, Arrays.asList(
                ChatListForTests::dropsTheNotesTiles,
                ChatListForTests::hidesAPromotion,
                // The search row at the top of Chats loses its Meta AI button, and so does the search screen.
                () -> ChatList.metaAiButton(new Object()) == null,
                () -> !ChatList.showsSearchMetaAiButton(true),
                // So do Muse's floating button and its row among the chats.
                ChatList::hidesMuseButton,
                () -> ChatList.hidesMuseRow(new Object())));
        // With Messenger installed, a tap on the top bar's Messenger icon opens Messenger instead of
        // Chats, and an incoming call's push, its ring and a new message, handed to the notifiers or
        // posted as a push, are left to Messenger.
        probes.put(PatchFamily.MESSENGER_ICON, Arrays.asList(
                MessengerIconForTests::opensMessenger,
                MessengerHandoffForTests::dropsACallPush,
                MessengerHandoffForTests::dropsARing,
                MessengerHandoffForTests::dropsAMessage,
                MessengerHandoffForTests::dropsAChatPush));
        // The Menu's Upgrades, Also from Meta and Help and support groups build nothing, in the
        // section Facebook draws and in the one carrying what the server sends, Settings and privacy
        // builds open, and the side panel and the Menu page get Facebook's own Menu instead of the
        // Bloks one.
        probes.put(PatchFamily.MENU_PROMOTIONS, Arrays.asList(
                MenuSectionsForTests::hidesUpgrades,
                MenuSectionsForTests::hidesAlsoFromMeta,
                MenuSectionsForTests::hidesServerUpgrades,
                MenuSectionsForTests::hidesServerAlsoFromMeta,
                MenuSectionsForTests::hidesHelp,
                MenuSectionsForTests::keepsSettingsOpen,
                () -> !MenuPanel.bloksPanel(true),
                () -> !MenuPanel.bloksMenu(true),
                () -> MenuShortcuts.shown(5) != 5,
                () -> !MenuPanel.bloksShell(true)));
        // Edits' header flag and both shapes of its pill request, the Threads cross-posting
        // onboarding and the share sheet's Threads and Muse items, the Meta Verified sheet and label, an avatar
        // sticker upsell, Imagine's post button, composer capability and Create story tile, and the
        // other Meta AI post buttons, with the deep dive under a caption, Forum's offer screen and cards, and
        // Facebook Plus's offer as you hold a story.
        probes.put(PatchFamily.META_UPSELLS, Arrays.asList(
                () -> !MetaUpsells.editsHeader(true),
                () -> !MetaUpsells.fetchEditsPill(true),
                () -> Boolean.FALSE.equals(MetaUpsells.fetchEditsPill(Boolean.TRUE)),
                () -> !MetaUpsells.threadsOnboarding(1),
                () -> MetaUpsells.shareTargets(Arrays.asList(ShareItem.values())).size() == 1,
                () -> Boolean.FALSE.equals(MetaUpsells.metaVerifiedSheet(Boolean.TRUE)),
                () -> MetaUpsells.metaVerifiedLabel("Meta Verified") == null,
                MetaUpsells::hidesAvatarUpsell,
                () -> MetaUpsells.hidesImagineCta(MetaUpsells.IMAGINE_ME_PLUGIN),
                () -> !MetaUpsells.imagineCapability(true),
                () -> MetaUpsells.storyTools(Arrays.asList(StoryTool.values())).size() == 1,
                () -> MetaUpsells.hidesImagineCta(MetaUpsells.META_AI_POST_PLUGINS.get(0)),
                MetaUpsells::hidesDeepDiveBelowCaption,
                PausedHooksTest::forumOfferSkipped,
                () -> MetaUpsells.hidesForumCard(new ForumCard()),
                () -> MetaUpsells.hidesSubscriptionOffer(PlusEntry.FB_STORY_TRAY_LONG_PRESS_SHEET_UPSELL)));
        // The share sheet's footer is built without Send to group, and a new-group entry answers off.
        probes.put(PatchFamily.SHARE_SHEET_ITEMS, Arrays.asList(
                () -> ShareSheetGroups.sendToGroupButton(new Object()) == null,
                () -> !ShareSheetGroups.offerNewGroup(true),
                () -> !ShareSheetPeople.addRow(new java.util.ArrayList<>(), new Object()),
                () -> {
                    java.util.ArrayList<Object> children = new java.util.ArrayList<>();
                    ShareSheetPeople.addRowThen(new Object(), null, children);
                    return children.isEmpty();
                }));
        // A post menu sorted for two steps opens whole (#629).
        probes.put(PatchFamily.POST_MENU_ITEMS, Collections.singletonList(PausedHooksTest::opensTheFullPostMenu));
        // Search leaves out its Meta AI answer and its prompt modules, and a suggestion set to open
        // Meta AI opens the results.
        probes.put(PatchFamily.META_AI_SEARCH, Arrays.asList(
                MetaAiSearchForTests::hidesAnswer,
                MetaAiSearchForTests::dropsPrompts,
                MetaAiSearchForTests::stopsSuggestionRoute));
        // A search Facebook would add to your history is kept out, and off the Recent list, and a
        // profile visit isn't logged.
        probes.put(PatchFamily.SEARCH_HISTORY, Arrays.asList(() -> SearchHistory.skipSave(false), () -> {
            Map<Object, Object> recent = new LinkedHashMap<>();
            SearchHistory.keepRecent(recent, "filter", "list");
            return recent.isEmpty();
        }, () -> SearchHistory.keepVisitOut("profile_engagement")));
        // The Posted date filter keeps its list of years.
        probes.put(PatchFamily.SEARCH_DATE_RANGE, Arrays.asList(
                () -> SearchDateRange.kind(new SearchDateRangeTest.Filter("rp_creation_time"),
                        SearchDateRangeTest.Kind.MULTI_CHOICE) == SearchDateRangeTest.Kind.DATE_RANGE_PICKER,
                () -> {
                    SearchDateRange.kind(new SearchDateRangeTest.Filter("rp_creation_time"),
                            SearchDateRangeTest.Kind.MULTI_CHOICE);
                    return !SearchDateRange.bottomSheet(true);
                },
                () -> SearchDateRange.callback(new SearchDateRangeTest.Filter("rp_creation_time"),
                        SearchDateRangeTest.Kind.MULTI_CHOICE, "callback") == null,
                SearchDateRangeForTests::sendsDays,
                SearchDateRangeForTests::wrapsThePicker,
                SearchDateRangeForTests::keepsTheLabel,
                SearchDateRangeForTests::keepsTheRange));
        // Search results get a Posts chip after Reels.
        probes.put(PatchFamily.SEARCH_POSTS_TAB, Collections.singletonList(SearchPostsTabForTests::addsPosts));
        // The search bar ends in a Saved button.
        probes.put(PatchFamily.SEARCH_SAVED_BUTTON, Collections.singletonList(SearchSavedButtonTest::aBarGetsTheButton));
        // A profile's search button searches inside that profile.
        probes.put(PatchFamily.SEARCH_INSIDE_PROFILES,
                Collections.singletonList(ProfileSearchTest::aProfileSearchStaysInside));
        // A group with no order of its own remembered is given the chosen one.
        probes.put(PatchFamily.DEFAULT_GROUP_ORDER,
                Collections.singletonList(DefaultGroupOrderForTests::opensAGroupInTheChosenOrder));
        // A page of search results gets its groups in member order, and a later page's groups go in
        // among the rows not yet on screen.
        probes.put(PatchFamily.GROUP_SEARCH_ORDER, Arrays.asList(
                app.morphe.extension.facebook.search.GroupSearchOrderForTests::sortsAPage,
                app.morphe.extension.facebook.search.GroupSearchOrderForTests::sortsAcrossPages));
        // XAnalytics' upload and uploader resume are skipped, and the Papaya job finishes unrun.
        probes.put(PatchFamily.ANALYTICS_UPLOADS, Arrays.asList(
                AnalyticsUploads::holdXAnalyticsUpload,
                () -> !AnalyticsUploads.papayaOn(true),
                // A photo's details aren't read to go beside it.
                PhotoMetadata::leavesDetailsOut));
        // A haptic Facebook asks for doesn't play.
        // Facebook Flex's Data mode and Free mode banners are hidden.
        probes.put(PatchFamily.CARRIER_BANNERS, Arrays.asList(
                () -> CarrierBanners.hides("autoflex_paid_mode_banner"),
                () -> CarrierBanners.hides("autoflex_banner")));
        probes.put(PatchFamily.HAPTICS, Collections.singletonList(
                () -> !Haptics.performHapticFeedback(new android.view.View(RuntimeEnvironment.getApplication()) {
                    @Override
                    public boolean performHapticFeedback(int feedbackConstant) {
                        return true;
                    }
                }, android.view.HapticFeedbackConstants.LONG_PRESS)));
        // ReelsPipUtil's check and the Reels viewer's gate say yes on Android 12 with the phone's feature,
        // and so do the Watch viewer's flag and the Video tab's copy of the gate and its flag. A reel the
        // viewer has no data for is armed by its video id.
        probes.put(PatchFamily.PICTURE_IN_PICTURE, Arrays.asList(
                PictureInPictureForTests::allowsWithTheFeature, PictureInPictureForTests::surfaceAllows,
                PictureInPictureForTests::immersiveAllows, PictureInPictureForTests::homeGateAllows,
                PictureInPictureForTests::homeFlagAllows, PictureInPictureForTests::offersTheMenuRow,
                PictureInPictureForTests::offersTheButton, PictureInPictureForTests::armsAReelWithNoData));
        // A video you started keeps going when its manager asks about the pause as you leave.
        probes.put(PatchFamily.BACKGROUND_PLAY, Collections.singletonList(BackgroundPlayForTests::continuesAVideoYouStarted));
        // An HDR window comes out in the default colour mode, a headroom as none, the screen
        // answers as one that shows no HDR, a manifest loses the HDR twin of an SDR rendition, and
        // a player goes from its SurfaceView to its TextureView.
        probes.put(PatchFamily.HDR_BRIGHTNESS, Arrays.asList(
                HdrBrightnessForTests::keepsAnHdrWindowInTheUsualRange, HdrBrightnessForTests::holdsTheHeadroom,
                HdrBrightnessForTests::answersTheScreenAsShowingNoHdr, HdrBrightnessForTests::dropsTheHdrRendition,
                HdrBrightnessForTests::drawsVideosWithTheScreen));
        // A sink's sound starts with its silent parts skipped.
        probes.put(PatchFamily.SKIP_SILENCE, Collections.singletonList(() -> SkipSilence.skipSilence(false)));
        // An audio renderer's clock read comes back moved by the delay.
        probes.put(PatchFamily.AUDIO_DELAY, Collections.singletonList(() -> {
            Settings.AUDIO_DELAY_MS.save("100");
            try {
                return AudioDelay.shift(5_000_000L) != 5_000_000L;
            } finally {
                Settings.AUDIO_DELAY_MS.resetToDefault();
            }
        }));
        // A new session starts muted, a sound-on that isn't the user's keeps the feed muted, and an
        // opened video's long watch with sound puts the feed's own sound back.
        probes.put(PatchFamily.KEEP_FEED_VIDEOS_MUTED, Arrays.asList(() -> !FeedSound.sessionSound(true),
                () -> !FeedSound.soundChange(null, true, false), () -> FeedSound.viewerSoundTime(60_000L) != 60_000L));
        // A reel's bar is kept full size, a full-screen video sets no fade timer, a playing reel's
        // caption gets room above the bar with the time off, a press off the
        // bar's thumb is held as a tap to seek, the next reel's bar starts over, a bar still in
        // Facebook's thin look takes the kept look, and the bar's seek on a live video goes through.
        probes.put(PatchFamily.PROGRESS_BAR, Arrays.asList(ProgressBar::keepsReelBar, ProgressBar::keepsControls,
                PausedHooksTest::liftsACaptionOverTheTime, PausedHooksTest::givesAPlayingCaptionRoom, ProgressBar::noFadedBar,
                PausedHooksTest::holdsATapOnTheBar,
                PausedHooksTest::startsTheNextReelOver, PausedHooksTest::givesAThinBarTheKeptLook,
                PausedHooksTest::letsALiveSeekThrough, ProgressBarForTests::rewindsForTheBarsSeek,
                () -> !ProgressBar.deferFirstReelBar(true)));
        // A tab asked for shows without its slide.
        probes.put(PatchFamily.SCREEN_TRANSITIONS, Arrays.asList(
                () -> !ScreenTransitionsForTests.slides(), ScreenTransitionsForTests::blackPhotoBackground));
        // Facebook's task picture in recent apps becomes the home screen icon.
        probes.put(PatchFamily.APP_ICON, Collections.singletonList(
                app.morphe.extension.facebook.misc.AppIconRecentsTest::aTaskTakesTheHomeScreenIcon));
        // A window's secure flag comes out.
        probes.put(PatchFamily.SCREENSHOTS, Collections.singletonList(
                () -> Screenshots.layoutFlags(0x2000) == 0));
        // A new picture in the photo library isn't looked at.
        probes.put(PatchFamily.SCREENSHOT_DETECTION, Collections.singletonList(
                ScreenshotDetection::ignoresChange));
        // Facebook's location page fails its check and doesn't show.
        probes.put(PatchFamily.LOCATION_PROMPTS, Collections.singletonList(
                () -> LocationPrompts.skips(null)));
        // "Typing" goes out as "not typing", and the chat and comment runnables skip their send.
        probes.put(PatchFamily.TYPING_INDICATOR, Arrays.asList(
                () -> !TypingIndicator.chatTyping(true), TypingIndicator::holdsChatTyping,
                TypingIndicator::holdsCommentTyping));
        // Mailbox's mark-read hands back its future without sending the read.
        probes.put(PatchFamily.READ_RECEIPTS, Collections.singletonList(ReadReceipts::holdsChatRead));
        // Your active status goes out as away, through all three reports.
        probes.put(PatchFamily.APPEAR_OFFLINE, Arrays.asList(() -> !AppearOffline.selfReport(true),
                () -> !AppearOffline.clientSetting(true)));
        // A standard JPEG goes out as its own bytes from both photo hooks, and a small video's size
        // check says it can skip the re-encode.
        probes.put(PatchFamily.ORIGINAL_CHAT_MEDIA, Arrays.asList(OriginalChatMediaForTests::sendsAPhotoAsIs,
                OriginalChatMediaForTests::sendsAPhotoAsyncAsIs, OriginalChatMediaForTests::passesAVideo));
        // The share target is in the share menu only while its switch runs.
        probes.put(PatchFamily.SHARE_TO_CHATS, Collections.singletonList(ShareToChatsForTests::putsItInTheShareMenu));
        // A push of each kind a notification switch blocks isn't posted, asked at 11 PM, inside
        // the quiet hours every switch on turns on.
        probes.put(PatchFamily.PROMO_NOTIFICATIONS, Arrays.asList(
                NotificationKindsForTests::blocksTrendingVideo,
                NotificationKindsForTests::blocksMemory,
                NotificationKindsForTests::blocksBirthday,
                NotificationKindsForTests::blocksHighlights,
                NotificationKindsForTests::blocksPeopleYouMayKnow,
                NotificationKindsForTests::blocksNearby,
                NotificationKindsForTests::blocksGroupActivity,
                NotificationKindsForTests::blocksEventInvite,
                NotificationKindsForTests::blocksLiveVideo,
                NotificationKindsForTests::blocksReaction));
        // A shared link loses what the app added to it, and a post's /share/ link gives way to
        // its own address.
        probes.put(PatchFamily.SANITIZE_SHARING_LINKS, Arrays.asList(() -> {
            String shared = "https://www.facebook.com/share/p/1AbCdEf/?mibextid=WC7FNe";
            return !shared.equals(LinkCleaner.sanitizeShared(shared));
        }, () -> {
            String own = "https://www.facebook.com/story.php?story_fbid=1&id=2";
            return own.equals(OwnPostLink.shareLink("https://www.facebook.com/share/p/1AbCdEf/", own));
        }));
        // Both Meta App Manager promotion filters fail, the force-sync push is skipped, and the
        // chat filter that targets older versions fails.
        probes.put(PatchFamily.UPDATE_PROMPTS, Arrays.asList(
                UpdatePrompts::blockPromotion,
                UpdatePrompts::blockForceSync,
                () -> UpdatePrompts.blockVersionCeiling(UpdatePrompts.VERSION_CEILING_FILTER)));
        return probes;
    }

    /** Every switch the settings screen can show, read off the class so a new one can't hide. */
    static List<BooleanSetting> settingsSwitches() {
        List<BooleanSetting> switches = new ArrayList<>();
        for (Field field : Settings.class.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || field.getType() != BooleanSetting.class) continue;
            try {
                switches.add((BooleanSetting) field.get(null));
            } catch (IllegalAccessException unreadable) {
                throw new AssertionError(unreadable);
            }
        }
        return switches;
    }

    private static Set<PatchFamily> switched() {
        Set<PatchFamily> switched = EnumSet.noneOf(PatchFamily.class);
        for (PatchFamily family : PatchFamily.values()) {
            if (!family.switches.isEmpty()) switched.add(family);
        }
        return switched;
    }

    /** A post menu sorted for two steps is handed back in one, from a build with Post menu items in it. */
    private static boolean opensTheFullPostMenu() {
        Set<PatchFamily> before = PatchFamily.inBuildForTests;
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.POST_MENU_ITEMS);
        try {
            TwoStepPostMenu sheet = new TwoStepPostMenu();
            sheet.A07.add(new Object());
            PostMenuItems.arrange(sheet, PostMenuMeta.class.getName(), "A01", "A08", "A05");
            return !sheet.A05;
        } finally {
            PatchFamily.inBuildForTests = before;
        }
    }

    /** The Menu asks for the Recently watched row, from a build with Resume long videos in it. */
    private static boolean addsTheRecentlyWatchedMenuRow() {
        Set<PatchFamily> before = PatchFamily.inBuildForTests;
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.RESUME_LONG_VIDEOS);
        try {
            return RecentlyWatchedScreen.menuRowWanted();
        } finally {
            PatchFamily.inBuildForTests = before;
        }
    }

    /** Stands in for Facebook's footer status enum: the hook goes by the value's name. */
    private enum FooterStatus { HIDDEN }

    /** A post's reaction count probe with Keep the reaction count off, which leaves the count where it was (#721). */
    private static boolean countHidden(java.util.function.BooleanSupplier probe) {
        Settings.KEEP_REACTION_COUNT.save(false);
        try {
            return probe.getAsBoolean();
        } finally {
            Settings.KEEP_REACTION_COUNT.save(true);
        }
    }

    /** A playing reel's caption kept over the time above the bar: with the time beside the bar there's no row to keep (#729). */
    private static boolean liftsACaptionOverTheTime() {
        Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.save(false);
        try {
            return ProgressBar.liftsFooter();
        } finally {
            Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.save(true);
        }
    }

    /** A playing reel's footer column with Show a reel's time off, where Facebook adds no lift. */
    private static boolean givesAPlayingCaptionRoom() {
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        try {
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            return ProgressBar.playingRoom(45f) != 0f;
        } finally {
            Settings.KEEP_PROGRESS_BAR_TIME.save(true);
        }
    }

    /** The scrubber takes the next reel with its bar where the last reel stopped. */
    private static boolean startsTheNextReelOver() {
        android.widget.SeekBar bar = new android.widget.SeekBar(RuntimeEnvironment.getApplication());
        bar.setProgress(47);
        ProgressBar.nextReel(null, bar);
        return bar.getProgress() == 0;
    }

    /** A scrubber still in Facebook's thin look, which an update would give the kept look. */
    private static boolean givesAThinBarTheKeptLook() {
        return ProgressBar.looksAgain(new android.widget.LinearLayout(RuntimeEnvironment.getApplication()));
    }

    /** A live video's seek request from the reel bar's release, which Facebook skips. */
    private static boolean letsALiveSeekThrough() {
        Object request = new Object();
        ProgressBar.scrubberSeek(request, 100);
        return !ProgressBar.liveSeekRefused(1, request, new Object());
    }

    /** A comment sheet whose header holds a video, the reel above its comments, set up by Facebook. */
    private static boolean hidesTheVideoAboveTheComments() {
        android.content.Context app = RuntimeEnvironment.getApplication();
        FrameLayout header = new FrameLayout(app);
        header.setId(0x7f0a0612);
        header.addView(new android.view.TextureView(app));
        FrameLayout sheet = new FrameLayout(app);
        sheet.addView(header);
        FullHeightComments.watchHeader(sheet, 0x7f0a0612, true);
        return header.getVisibility() == View.GONE;
    }

    /** A tap on Like of [kind] from a view on its own screen, with the question it put up taken down again. */
    private static boolean asksBeforeALike(int kind) {
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        boolean held = AskBeforeLike.hold(kind, "Lnone;->like(Landroid/view/View;)V", new Object[] {null, new View(screen)});
        android.app.Dialog question = org.robolectric.shadows.ShadowDialog.getLatestDialog();
        if (held && question != null) question.dismiss();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        return held;
    }

    /** A part-height comment sheet opened from the Reels tab, surface 20, handed over by Facebook. */
    private static boolean letsATapThroughToTheReel() {
        return FullHeightComments.tapThrough(
                new android.app.Dialog(Robolectric.buildActivity(Activity.class).setup().get()), 20);
    }

    /** A comment sheet's views, set up by Facebook, which Search comments gives a magnifier. */
    private static boolean searchesTheComments() {
        FrameLayout sheet = new FrameLayout(RuntimeEnvironment.getApplication());
        app.morphe.extension.facebook.comments.CommentSearchForTests.open(sheet);
        return app.morphe.extension.facebook.comments.CommentSearchForTests.watching(sheet);
    }

    /** A press at the far end of a bar whose thumb sits at its start, then a cancel to end it. */
    private static boolean holdsATapOnTheBar() {
        android.widget.SeekBar bar = new android.widget.SeekBar(RuntimeEnvironment.getApplication());
        android.graphics.drawable.ShapeDrawable thumb = new android.graphics.drawable.ShapeDrawable();
        thumb.setIntrinsicWidth(40);
        thumb.setIntrinsicHeight(40);
        bar.setThumb(thumb);
        bar.setMax(1000);
        bar.measure(android.view.View.MeasureSpec.makeMeasureSpec(1000, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(60, android.view.View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, 1000, 60);
        android.view.MotionEvent down = android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_DOWN, 900, 30, 0);
        android.view.MotionEvent cancel = android.view.MotionEvent.obtain(0, 10, android.view.MotionEvent.ACTION_CANCEL, 900, 30, 0);
        try {
            boolean held = TapToSeek.takesTouch(bar, down);
            TapToSeek.takesTouch(bar, cancel);
            return held;
        } finally {
            down.recycle();
            cancel.recycle();
        }
    }

    /** Adds a line to [wrong] for every probe that didn't answer [changes]. */
    private static void everyProbe(Map<PatchFamily, List<Probe>> probes, boolean changes, String when,
                                   List<String> wrong) {
        for (Map.Entry<PatchFamily, List<Probe>> entry : probes.entrySet()) {
            for (int i = 0; i < entry.getValue().size(); i++) {
                if (entry.getValue().get(i).changedFacebook() != changes) {
                    wrong.add(entry.getKey().patchName + ", probe " + i + ", " + when
                            + (changes ? ": left Facebook alone" : ": still changed Facebook"));
                }
            }
        }
    }

    @Test
    public void everyHookASwitchRunsTakesFacebooksOwnPathWhilePaused() {
        for (BooleanSetting setting : settingsSwitches()) setting.save(true);
        Map<PatchFamily, List<Probe>> probes = probes();
        assertEquals("every family with a switch needs a probe here", switched(), probes.keySet());
        Map<BooleanSetting, Probe> entry = entryProbes();
        assertEquals("every switch of the settings entry needs a probe here",
                new HashSet<>(PatchFamily.ENTRY_SWITCHES), entry.keySet());
        Map<BooleanSetting, Probe> downloads = downloadProbes();
        assertEquals("every switch the downloads share needs a probe here",
                new HashSet<>(PatchFamily.DOWNLOAD_SWITCHES), downloads.keySet());

        // Every hook is asked every time, so one run names every hook that broke the promise.
        List<String> wrong = new ArrayList<>();
        everyProbe(probes, true, "running", wrong);
        everyEntryProbe(entry, true, "running", wrong);
        everyEntryProbe(downloads, true, "running", wrong);

        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(why);
            everyProbe(probes, false, "paused by " + why, wrong);
            everyEntryProbe(keptOrNot(entry, false), false, "paused by " + why, wrong);
            // The lock still covers Facebook and asks, whatever paused it.
            everyEntryProbe(keptOrNot(entry, true), true, "paused by " + why, wrong);
            everyEntryProbe(downloads, false, "paused by " + why, wrong);
        }

        PauseForTests.resume();
        everyProbe(probes, true, "running again", wrong);
        everyEntryProbe(entry, true, "running again", wrong);
        everyEntryProbe(downloads, true, "running again", wrong);
        assertEquals(Collections.emptyList(), wrong);
    }

    /**
     * Facebook can call a hook before its application's onCreate hands Hushfacebook the context,
     * from a thread it starts early, and again while setContext is still deciding whether this
     * start runs paused. Until both are done, every hook takes Facebook's own path whatever is
     * saved (see Utils.settingsReady). This JVM's Setting class loaded with a context, so a hook
     * that reads its switch anyway answers on here and is named. Whether a hook reads a switch
     * before its guard, which is what crashes a start, is ColdStartHooksTest's to see.
     */
    @Test
    public void untilTheSettingsAreReadyEveryHookTakesFacebooksOwnPath() {
        for (BooleanSetting setting : settingsSwitches()) setting.save(true);
        Map<PatchFamily, List<Probe>> probes = probes();
        assertEquals("every family with a switch needs a probe here", switched(), probes.keySet());
        Map<BooleanSetting, Probe> entry = entryProbes();
        Map<BooleanSetting, Probe> downloads = downloadProbes();

        List<String> wrong = new ArrayList<>();
        SettingsContextRule.withoutContext(() -> {
            everyProbe(probes, false, "before the context is set", wrong);
            everyEntryProbe(entry, false, "before the context is set", wrong);
            everyEntryProbe(downloads, false, "before the context is set", wrong);
        });
        // Safe mode on, as after three crashed starts: the context is set and the pause undecided.
        BaseSettings.SAFE_MODE.save(true);
        try {
            SettingsContextRule.beforeThePauseIsDecided(() -> {
                everyProbe(probes, false, "before the pause is decided", wrong);
                everyEntryProbe(entry, false, "before the pause is decided", wrong);
                everyEntryProbe(downloads, false, "before the pause is decided", wrong);
            });
        } finally {
            BaseSettings.SAFE_MODE.resetToDefault();
        }
        everyProbe(probes, true, "once they're ready", wrong);
        everyEntryProbe(entry, true, "once they're ready", wrong);
        everyEntryProbe(downloads, true, "once they're ready", wrong);
        assertEquals(Collections.emptyList(), wrong);
    }

    @Test
    public void pausedEverySwitchAnswersOffAndKeepsWhatWasSaved() {
        List<BooleanSetting> switches = settingsSwitches();
        assertFalse("found no switches to check", switches.isEmpty());
        for (BooleanSetting setting : switches) {
            // A switch that keeps working through a pause is one kept() names, with its reason.
            assertEquals(setting.key + " keeps its value while paused", kept().contains(setting), setting.isKeptWhenPaused());
            setting.save(true);
        }

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        for (BooleanSetting setting : switches) {
            if (kept().contains(setting)) {
                assertTrue(setting.key + " answered off while paused", setting.get());
            } else {
                assertFalse(setting.key + " answered on while paused", setting.get());
            }
            assertTrue(setting.key + " lost what was saved", setting.savedValue());
        }

        PauseForTests.resume();
        for (BooleanSetting setting : switches) {
            assertTrue(setting.key + " stayed off after the pause ended", setting.get());
        }
    }

    /**
     * The Pause row and the paused card say Debug logging keeps working, which is how a paused
     * start gets logged for a report.
     */
    @Test
    public void debugLoggingKeepsWorkingWhilePaused() {
        BaseSettings.DEBUG.save(true);
        try {
            for (HushfacebookPause.Reason why : HushfacebookPause.Reason.values()) {
                if (why == HushfacebookPause.Reason.NONE) continue;
                PauseForTests.pause(why);
                assertTrue("Debug logging answered off while paused by " + why, BaseSettings.DEBUG.get());
            }
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
    }
}
