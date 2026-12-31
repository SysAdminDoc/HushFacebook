/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/hushfeed (GPL-3.0).
 */
package app.morphe.extension.facebook.settings;

import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;

import app.morphe.extension.facebook.comments.CommentOrder;
import app.morphe.extension.facebook.comments.CommentsHeight;
import app.morphe.extension.facebook.download.DownloadQuality;
import app.morphe.extension.facebook.download.FileNameTemplate;
import app.morphe.extension.facebook.download.SaveFolder;
import app.morphe.extension.facebook.download.SaveTo;
import app.morphe.extension.facebook.download.SendLink;
import app.morphe.extension.facebook.feed.FoldLines;
import app.morphe.extension.facebook.feed.GroupOrder;
import app.morphe.extension.facebook.feed.SeenPosts;
import app.morphe.extension.facebook.media.BufferSize;
import app.morphe.extension.facebook.menu.MenuBloks;
import app.morphe.extension.facebook.media.PlaybackQuality;
import app.morphe.extension.facebook.media.RecentlyWatched;
import app.morphe.extension.facebook.media.SurfaceQuality;
import app.morphe.extension.facebook.reels.BurnInMode;
import app.morphe.extension.facebook.reels.BurnInWait;
import app.morphe.extension.facebook.reels.CleanReturn;
import app.morphe.extension.facebook.reels.FeedVideoControls;
import app.morphe.extension.facebook.reels.GrayOver;
import app.morphe.extension.facebook.reels.HoldReaction;
import app.morphe.extension.facebook.reels.ReelDateStyle;
import app.morphe.extension.facebook.reels.ReelsOrder;
import app.morphe.extension.facebook.misc.AppLock;
import app.morphe.extension.facebook.misc.BreakTimer;
import app.morphe.extension.facebook.misc.OpeningPause;
import app.morphe.extension.facebook.misc.RefreshRate;
import app.morphe.extension.facebook.misc.ReelsTextSize;
import app.morphe.extension.facebook.misc.TextSize;
import app.morphe.extension.facebook.navigation.FeedsSubtab;
import app.morphe.extension.facebook.feed.PostAge;
import app.morphe.extension.facebook.feed.ReactionCeiling;
import app.morphe.extension.facebook.theme.AccentColor;
import app.morphe.extension.facebook.navigation.StartTab;
import app.morphe.extension.facebook.navigation.TabSlide;
import app.morphe.extension.facebook.notifications.QuietHour;
import app.morphe.extension.facebook.profile.ProfileNotes;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.CrashFile;

/**
 * The switches behind the hooks that ask before they act.
 *
 * <p>A switch's default is the second argument of its {@link BooleanSetting}. Every patch that can
 * leave Facebook as it ships is in Morphe Manager's default selection, so a patch that joined it
 * from the opt-in list starts with its switches off, and the switch is how you turn it on without
 * patching a second time. While Hushfacebook is paused, safe mode included
 * ({@link app.morphe.extension.shared.settings.HushfacebookPause}), a switch answers off unless
 * {@link app.morphe.extension.shared.settings.Setting#keepWhenPaused} marks it, and the hook behind
 * it takes Facebook's own path.
 */
@SuppressWarnings("unused")
public class Settings extends BaseSettings {
    static {
        StoriesSetting.migrate();
        CommentsHeightSetting.migrate();
        HoldReactSetting.migrate();
        RecentlyWatched.keepOlderListAsItWas();
    }

    /** Feed edges Facebook files under the SPONSORED story category. */
    public static final BooleanSetting HIDE_SPONSORED_POSTS =
            new BooleanSetting("hushfacebook_hide_sponsored_posts", TRUE);

    /** Feed edges filed under PROMOTION, which FroggoMorphePatches also drops. */
    public static final BooleanSetting HIDE_PROMOTED_POSTS =
            new BooleanSetting("hushfacebook_hide_promoted_posts", TRUE);

    /** "Pages you may like", Facebook's own upsell units and the in-feed surveys. */
    public static final BooleanSetting HIDE_SUGGESTED_POSTS =
            new BooleanSetting("hushfacebook_hide_suggested_posts", TRUE);

    /**
     * Posts Facebook recommends from people, pages and groups you don't follow, which its own
     * recommendation flag marks: the one Facebook's "hide suggested posts" filter reads.
     */
    public static final BooleanSetting HIDE_SUGGESTED_FOR_YOU =
            new BooleanSetting("hushfacebook_hide_suggested_for_you", TRUE);

    /**
     * The "People you may know" row in the feed, found by its GraphQL type name, the carousel on
     * your own profile, found by the name its section gives itself, and, when Hide suggested
     * stories is in too, the People you may know cards in the Stories tray, found by their bucket
     * type (PYMK_STORY or PYMK_PROFILE_FORWARD_STORY).
     */
    public static final BooleanSetting HIDE_PEOPLE_YOU_MAY_KNOW =
            new BooleanSetting("hushfacebook_hide_people_you_may_know", TRUE);

    /**
     * The row of groups to join that Facebook puts between posts, found by its GraphQL type name,
     * and, when Clean up Reels or Hide reel interest prompts is in too, the "Suggested for you"
     * groups card between reels, found by its mid-card type (GYSJ_MIDCARD, #441). Posts from groups
     * you're in are stories of their own and stay.
     */
    public static final BooleanSetting HIDE_SUGGESTED_GROUPS =
            new BooleanSetting("hushfacebook_hide_suggested_groups", TRUE);

    /**
     * The Groups tab's Discover page, which is groups to join and nothing else, laid out empty
     * ({@link app.morphe.extension.facebook.feed.SuggestedGroupsCard#discoverPage}, #625). Starts off,
     * since that page is one people open to look for groups. Read each time the page lays out.
     */
    public static final BooleanSetting HIDE_GROUPS_DISCOVER =
            new BooleanSetting("hushfacebook_hide_groups_discover", FALSE);

    /**
     * The Discover button in the row at the top of the Groups tab, left out of the sub-tabs the tab
     * is built with ({@link app.morphe.extension.facebook.feed.SuggestedGroupsCard#groupsSubtabs},
     * #701). A tab that opened on Discover opens on the first button left. Starts off. Read each
     * time the Groups tab loads its sub-tabs.
     */
    public static final BooleanSetting HIDE_GROUPS_DISCOVER_BUTTON =
            new BooleanSetting("hushfacebook_hide_groups_discover_button", FALSE);

    /**
     * Posts from groups you aren't in, such as a friend's post in a public group, found by the join
     * state Facebook's own Join button reads off the group the story was posted to (#195), or off
     * the group of the post it wraps when a friend commented on or shared a group post. Posts from
     * groups you're in stay. Off until picked.
     */
    public static final BooleanSetting HIDE_GROUP_POSTS_NOT_JOINED =
            new BooleanSetting("hushfacebook_hide_group_posts_not_joined", FALSE);

    /**
     * Every post from a group, your own groups' too (#409), found the way
     * {@link #HIDE_GROUP_POSTS_NOT_JOINED} finds a group, whatever its join state. A group post a
     * friend commented on or shared goes too. The Groups tab keeps its own feed. Off until picked.
     */
    public static final BooleanSetting HIDE_GROUP_POSTS =
            new BooleanSetting("hushfacebook_hide_group_posts", FALSE);

    /**
     * The row of Stories from people you aren't connected to that Facebook puts between posts,
     * "Stories you might like", found by the flag Facebook's own Discover unit reads for it. A row
     * of your friends' Stories and the Stories tray stay.
     */
    public static final BooleanSetting HIDE_STORIES_YOU_MIGHT_LIKE =
            new BooleanSetting("hushfacebook_hide_stories_you_might_like", TRUE);

    /**
     * Memories Facebook puts between posts, "On this day" and friendship anniversaries, found by
     * their GraphQL type names. Off until picked, like the other kinds below.
     */
    public static final BooleanSetting HIDE_FEED_MEMORIES =
            new BooleanSetting("hushfacebook_hide_feed_memories", FALSE);

    /** The row of friend requests between posts, found by its GraphQL type name. */
    public static final BooleanSetting HIDE_FEED_FRIEND_REQUESTS =
            new BooleanSetting("hushfacebook_hide_feed_friend_requests", FALSE);

    /** The card of where your friends are, between posts, found by its GraphQL type name. */
    public static final BooleanSetting HIDE_FRIENDS_LOCATIONS =
            new BooleanSetting("hushfacebook_hide_friends_locations", FALSE);

    /**
     * The "More from your friends" list under a post opened from a notification, ads among it (#163).
     * It's a server-built footer asked for with the post, never a feed unit, so the query is told not
     * to ask for it ({@link app.morphe.extension.facebook.feed.NotificationFooter}).
     */
    public static final BooleanSetting HIDE_NOTIFICATION_POST_FOOTER =
            new BooleanSetting("hushfacebook_hide_notification_post_footer", FALSE);

    /**
     * The Related posts list under a post's buttons, with Meta AI's titles (#231). It's a plugin of the
     * socket under the buttons, never a feed unit, so that socket's check gets a no for it
     * ({@link app.morphe.extension.facebook.feed.RelatedPosts}). Asked as each post is drawn.
     */
    public static final BooleanSetting HIDE_RELATED_POSTS =
            new BooleanSetting("hushfacebook_hide_related_posts", FALSE);

    /**
     * The "Want to see more posts from friends? Find friends" card where the feed runs out of friends'
     * posts (#187). It's a part of the end of feed section, never a feed unit, so the section is told
     * it has no card ({@link app.morphe.extension.facebook.feed.FindFriendsCard}).
     */
    public static final BooleanSetting HIDE_FIND_FRIENDS_CARD =
            new BooleanSetting("hushfacebook_hide_find_friends_card", FALSE);

    /**
     * The row of stories at the top of the feed. The feed's adapter list builds it as an adapter of
     * its own, and the patch has both tray adapters count no rows while this is on.
     */
    public static final BooleanSetting HIDE_TOP_STORIES_TRAY =
            new StoriesSetting(StoriesSetting.TOP_KEY);

    /** Rows, large tiles and inline viewers of Stories between feed posts. */
    public static final BooleanSetting HIDE_STORIES_BETWEEN_POSTS =
            new StoriesSetting(StoriesSetting.BETWEEN_KEY);

    /**
     * The "What's on your mind?" composer row at the top of Home. Like the tray, it's an adapter of
     * the feed's own, and the patch has it count no rows while this is on. Off until picked: the
     * row is how most people start a post.
     */
    public static final BooleanSetting HIDE_HOME_COMPOSER =
            new BooleanSetting("hushfacebook_hide_home_composer", FALSE);

    /**
     * The feed's rows of reels: the "Reels" carousels between posts and the reels Facebook adds where
     * the feed you follow ends. Each is an edge of its own, filed under a reels story category.
     */
    public static final BooleanSetting HIDE_FEED_REELS =
            new BooleanSetting("hushfacebook_hide_feed_reels", FALSE);

    /**
     * The "Reels" title over a row of reels in the feed, its icon with it, goes, and the row's
     * three-dot menu stays ({@link app.morphe.extension.facebook.feed.FeedFilter#reelsRowTitle},
     * #706). Hide the Reels title only takes it off the Reels tab. Off by default. A change shows on
     * the rows drawn after it.
     */
    public static final BooleanSetting HIDE_REELS_ROW_TITLE =
            new BooleanSetting("hushfacebook_hide_reels_row_title", FALSE);

    /** Keep the current feed when returning to Facebook within ten minutes. */
    public static final BooleanSetting BLOCK_RETURN_REFRESH =
            new BooleanSetting("hushfacebook_block_return_refresh", FALSE);

    /**
     * With the switch above, keep the feed however long Facebook stayed in the background (#23). It's
     * greyed out while that switch is off, and keeps its saved value (#130).
     */
    public static final BooleanSetting RETURN_REFRESH_NO_LIMIT =
            new BooleanSetting("hushfacebook_return_refresh_no_limit", FALSE, Setting.parent(BLOCK_RETURN_REFRESH));

    /**
     * Back on a scrolled-down Home leaves the feed where it is instead of scrolling to the top and
     * refreshing, and a second Back within two seconds does that (#247). Independent of the switches above.
     */
    public static final BooleanSetting BACK_KEEPS_HOME =
            new BooleanSetting("hushfacebook_back_keeps_home", FALSE);

    /** Back keeps Home without the toast saying a second Back goes to the top (#334). */
    public static final BooleanSetting HIDE_BACK_REMINDER =
            new BooleanSetting("hushfacebook_hide_back_reminder", FALSE, Setting.parent(BACK_KEEPS_HOME));

    /**
     * Back on Home sends Facebook to the background, at the top of the feed or not, so the feed
     * neither scrolls up nor reloads (#675). Ahead of Back leaves Home where it is when both are on.
     */
    public static final BooleanSetting BACK_LEAVES_FACEBOOK =
            new BooleanSetting("hushfacebook_back_leaves_facebook", FALSE);

    /**
     * Feed posts Facebook's own detection marked as made with AI. Off until one AI-labeled and one
     * ordinary post have been recorded on a signed-in feed and the rule told them apart.
     */
    public static final BooleanSetting HIDE_AI_DETECTED_POSTS =
            new BooleanSetting("hushfacebook_hide_ai_detected_posts", FALSE);

    /**
     * Also covers a creator's disclosure and a Page Facebook labels as AI-generated.
     * The detected-only switch leaves those posts alone. Both start off.
     */
    public static final BooleanSetting HIDE_AI_LABELLED_POSTS =
            new BooleanSetting("hushfacebook_hide_ai_labelled_posts", FALSE);

    /**
     * Where the two switches above hide posts (#769): the News feed, which they did before, and
     * groups, profiles and Pages, and search results, which start off. Reels and Watch have
     * {@link #HIDE_AI_DETECTED_REELS}, which works without either.
     */
    public static final BooleanSetting AI_POSTS_ON_FEED = new BooleanSetting("hushfacebook_ai_posts_on_feed", TRUE,
            Setting.parentsAny(HIDE_AI_DETECTED_POSTS, HIDE_AI_LABELLED_POSTS));
    public static final BooleanSetting AI_POSTS_IN_GROUPS = new BooleanSetting("hushfacebook_ai_posts_in_groups", FALSE,
            Setting.parentsAny(HIDE_AI_DETECTED_POSTS, HIDE_AI_LABELLED_POSTS));
    public static final BooleanSetting AI_POSTS_ON_TIMELINES = new BooleanSetting("hushfacebook_ai_posts_on_timelines", FALSE,
            Setting.parentsAny(HIDE_AI_DETECTED_POSTS, HIDE_AI_LABELLED_POSTS));
    public static final BooleanSetting AI_POSTS_IN_SEARCH = new BooleanSetting("hushfacebook_ai_posts_in_search", FALSE,
            Setting.parentsAny(HIDE_AI_DETECTED_POSTS, HIDE_AI_LABELLED_POSTS));

    /**
     * The Meta AI cards Facebook adds to the feed between posts, known by their GraphQL type name
     * alone. On: the cards are Facebook's own promotion, not anyone's post, and the type can't match
     * a post.
     */
    public static final BooleanSetting HIDE_META_AI_FEED_UNITS =
            new BooleanSetting("hushfacebook_hide_meta_ai_feed_units", TRUE);

    /**
     * Feed posts whose attachment carries one of Meta's AI characters, known by the attachment
     * style Facebook draws it with. Off: these are someone's posts, a creator's or a character's
     * account's, and no feed here has been served one to show the rule tells them apart.
     */
    public static final BooleanSetting HIDE_AI_CHARACTER_POSTS =
            new BooleanSetting("hushfacebook_hide_ai_character_posts", FALSE);

    /**
     * Reels and Watch videos Facebook's own detection marked as made with AI, read off the
     * attribution the Reels viewer draws its AI label from. Ones only their creator labelled go too
     * while {@link #HIDE_AI_LABELLED_POSTS} is on. Off until it has been checked on a signed-in
     * Reels feed, like the feed switch above.
     */
    public static final BooleanSetting HIDE_AI_DETECTED_REELS =
            new BooleanSetting("hushfacebook_hide_ai_detected_reels", FALSE);

    /**
     * Feed posts whose own words hold a phrase from {@link #HIDDEN_WORDS} and none from
     * {@link #KEPT_WORDS} ({@link app.morphe.extension.facebook.feed.PostWords}). Off by default,
     * and with the hide list empty it reads nothing of any post.
     */
    public static final BooleanSetting HIDE_POSTS_WITH_WORDS =
            new BooleanSetting("hushfacebook_hide_posts_with_words", FALSE);

    /** Applies word-run boundaries to both lists. Existing installs keep substring matching. */
    public static final BooleanSetting POST_WORDS_WHOLE_WORDS =
            new BooleanSetting("hushfacebook_post_words_whole_words", FALSE);

    /**
     * Also matches {@link #HIDDEN_WORDS} and {@link #KEPT_WORDS} against the words Facebook's own
     * description of a post's photo quotes from the picture ({@link app.morphe.extension.facebook.feed.PostText},
     * #715). Starts off.
     */
    public static final BooleanSetting POST_WORDS_IN_PICTURES =
            new BooleanSetting("hushfacebook_post_words_in_pictures", FALSE, Setting.parent(HIDE_POSTS_WITH_WORDS));

    /**
     * Where {@link #HIDE_POSTS_WITH_WORDS} hides posts: Home, the Reels tab, groups, and profiles
     * and Pages. Each starts on, so turning the switch on hides everywhere it did before.
     */
    public static final BooleanSetting POST_WORDS_ON_FEED =
            new BooleanSetting("hushfacebook_post_words_on_feed", TRUE, Setting.parent(HIDE_POSTS_WITH_WORDS));
    public static final BooleanSetting POST_WORDS_ON_REELS =
            new BooleanSetting("hushfacebook_post_words_on_reels", TRUE, Setting.parent(HIDE_POSTS_WITH_WORDS));
    public static final BooleanSetting POST_WORDS_IN_GROUPS =
            new BooleanSetting("hushfacebook_post_words_in_groups", TRUE, Setting.parent(HIDE_POSTS_WITH_WORDS));
    public static final BooleanSetting POST_WORDS_ON_TIMELINES =
            new BooleanSetting("hushfacebook_post_words_on_timelines", TRUE, Setting.parent(HIDE_POSTS_WITH_WORDS));
    /** Search results, the one place that starts off, so what you search for still shows. */
    public static final BooleanSetting POST_WORDS_IN_SEARCH =
            new BooleanSetting("hushfacebook_post_words_in_search", FALSE, Setting.parent(HIDE_POSTS_WITH_WORDS));

    /**
     * The words and phrases that hide a post while {@link #HIDE_POSTS_WITH_WORDS} is on, one per
     * line, bounded wherever it's read. It isn't a switch, and a paused Facebook reads it as empty.
     */
    public static final StringSetting HIDDEN_WORDS =
            new StringSetting("hushfacebook_hidden_words", "");

    /**
     * The words and phrases that keep a post whatever else it says, one per line, bounded the same
     * way. It isn't a switch either.
     */
    public static final StringSetting KEPT_WORDS =
            new StringSetting("hushfacebook_kept_words", "");

    /**
     * Feed posts written by a person or Page in {@link #HIDDEN_SOURCES}, or linking to a site in it,
     * and shares of them ({@link app.morphe.extension.facebook.feed.PostSources}). Off by default,
     * and with the list empty it reads nothing of any post.
     */
    public static final BooleanSetting HIDE_POSTS_FROM_SOURCES =
            new BooleanSetting("hushfacebook_hide_posts_from_sources", FALSE);

    /**
     * The people, Pages and sites whose posts {@link #HIDE_POSTS_FROM_SOURCES} hides, one per line:
     * a name, a profile or Page id, or a site's domain, bounded wherever it's read. It isn't a
     * switch, and a paused Facebook reads it as empty.
     */
    public static final StringSetting HIDDEN_SOURCES =
            new StringSetting("hushfacebook_hidden_sources", "");

    /**
     * {@link #HIDE_POSTS_FROM_SOURCES} in a group's feed, on the Groups tab and in a member's posts
     * in a group as well (#715): a post by someone on the list or linking to a site on it, or a share
     * of one. The group a post is in counts only on the Groups tab, so a listed group still shows its
     * own feed. Starts off.
     */
    public static final BooleanSetting SOURCES_IN_GROUPS =
            new BooleanSetting("hushfacebook_sources_in_groups", FALSE, Setting.parent(HIDE_POSTS_FROM_SOURCES));

    /**
     * The feed unit type names picked in Feed types to hide, as GraphQL names them
     * ({@code FriendsLocationsFeedUnit}), separated by commas. Empty, no unit is hidden by name.
     * A paused Facebook reads it as empty.
     */
    public static final StringSetting HIDDEN_FEED_TYPES =
            new StringSetting("hushfacebook_hidden_feed_types", "");

    /**
     * Feed posts whose attachment Facebook draws as a photo or an album, and shares of them
     * ({@link app.morphe.extension.facebook.feed.PostTypes}). Off by default, like the three below:
     * none has been checked on a signed-in feed yet.
     */
    public static final BooleanSetting HIDE_PHOTO_POSTS =
            new BooleanSetting("hushfacebook_hide_photo_posts", FALSE);

    /** Feed posts whose attachment Facebook draws as a video, and shares of them. */
    public static final BooleanSetting HIDE_VIDEO_POSTS =
            new BooleanSetting("hushfacebook_hide_video_posts", FALSE);

    /** Feed posts whose attachment Facebook draws as a shared link, and shares of them. */
    public static final BooleanSetting HIDE_LINK_POSTS =
            new BooleanSetting("hushfacebook_hide_link_posts", FALSE);

    /**
     * Where {@link #HIDE_LINK_POSTS} hides posts, the same places, each on to begin with but search
     * results.
     */
    public static final BooleanSetting LINK_POSTS_ON_FEED =
            new BooleanSetting("hushfacebook_link_posts_on_feed", TRUE, Setting.parent(HIDE_LINK_POSTS));
    public static final BooleanSetting LINK_POSTS_ON_REELS =
            new BooleanSetting("hushfacebook_link_posts_on_reels", TRUE, Setting.parent(HIDE_LINK_POSTS));
    public static final BooleanSetting LINK_POSTS_IN_GROUPS =
            new BooleanSetting("hushfacebook_link_posts_in_groups", TRUE, Setting.parent(HIDE_LINK_POSTS));
    public static final BooleanSetting LINK_POSTS_ON_TIMELINES =
            new BooleanSetting("hushfacebook_link_posts_on_timelines", TRUE, Setting.parent(HIDE_LINK_POSTS));
    public static final BooleanSetting LINK_POSTS_IN_SEARCH =
            new BooleanSetting("hushfacebook_link_posts_in_search", FALSE, Setting.parent(HIDE_LINK_POSTS));

    /** Feed posts written on a colored background, which Facebook draws as large formatted text. */
    public static final BooleanSetting HIDE_BACKGROUND_POSTS =
            new BooleanSetting("hushfacebook_hide_background_posts", FALSE);

    /**
     * Feed posts that share another post, with a caption or without: a story whose attached story
     * is a story ({@link app.morphe.extension.facebook.feed.PostText#shareKind}). Off by default:
     * no served repost has been checked on a signed-in feed yet.
     */
    public static final BooleanSetting HIDE_REPOSTS =
            new BooleanSetting("hushfacebook_hide_reposts", FALSE);

    /**
     * Feed posts every author of which is a Page (#262), read from the story's own authors
     * ({@link app.morphe.extension.facebook.feed.PostSources#authorKind}). Friends' posts, group
     * posts and a friend's share of a Page's post stay. Off by default.
     */
    public static final BooleanSetting HIDE_PAGE_POSTS =
            new BooleanSetting("hushfacebook_hide_page_posts", FALSE);

    /**
     * In a group's feed, on the Groups tab and in a member's posts in a group, a post that shares a
     * Page's post you don't follow (#715), read from the shared post's authors and their follow
     * status ({@link app.morphe.extension.facebook.feed.PostSources#pageShareKind}). Shares of Pages
     * you follow, and ones whose follow status can't be read, stay. Off by default.
     */
    public static final BooleanSetting HIDE_UNFOLLOWED_PAGE_SHARES_IN_GROUPS =
            new BooleanSetting("hushfacebook_hide_unfollowed_page_shares_in_groups", FALSE);

    /**
     * Only friends' posts (#406): the feed keeps a post when one of its own authors is a friend
     * ({@link app.morphe.extension.facebook.feed.PostSources#friendKind}). It also turns on the ads,
     * suggested posts, People you may know, suggested groups, group posts, Pages and feed reels
     * switches while it's on, without saving them. A post whose authors can't be read stays. Off
     * until picked.
     */
    public static final BooleanSetting ONLY_FRIENDS_POSTS =
            new BooleanSetting("hushfacebook_only_friends_posts", FALSE);

    /**
     * Feed posts whose words the phone is sure are in a language not on {@link #KEPT_LANGUAGES}
     * (#382, {@link app.morphe.extension.facebook.feed.PostLanguages}). A post with no words, or
     * none the phone is sure of, stays. Off by default.
     */
    public static final BooleanSetting HIDE_OTHER_LANGUAGES =
            new BooleanSetting("hushfacebook_hide_other_languages", FALSE);

    /**
     * The languages {@link #HIDE_OTHER_LANGUAGES} keeps, as Google Translate codes separated by
     * commas, like {@link #TRANSLATE_LEAVE_ALONE}. Empty keeps the phone's language. Not a switch.
     */
    public static final StringSetting KEPT_LANGUAGES =
            new StringSetting("hushfacebook_kept_languages", "");

    /**
     * The reaction count above which feed posts are hidden, read from the feed unit's own feedback
     * ({@link app.morphe.extension.facebook.feed.PostReactions}). Off hides nothing. Not a switch:
     * a list picks the count, and a paused Facebook reads Off.
     */
    public static final EnumSetting<ReactionCeiling> HIDE_POSTS_OVER_REACTIONS =
            new EnumSetting<>("hushfacebook_hide_posts_over_reactions", ReactionCeiling.OFF);

    /**
     * How old a feed post can be and stay on Home (#627), read from the post's own creation time
     * against the phone's clock ({@link app.morphe.extension.facebook.feed.FeedFilter}). Off hides
     * nothing, and ads and a post with no time always stay. Not a switch: a list picks the age, and
     * a paused Facebook reads Off.
     */
    public static final EnumSetting<PostAge> HIDE_POSTS_OLDER_THAN =
            new EnumSetting<>("hushfacebook_hide_posts_older_than", PostAge.OFF);

    /** The four story bucket sources that splice ad cards into the story viewer. */
    public static final BooleanSetting HIDE_SPONSORED_STORIES =
            new BooleanSetting("hushfacebook_hide_sponsored_stories", TRUE);

    /**
     * The buckets of the Stories tray that Facebook suggests from people and Pages you don't
     * follow: a bucket whose is_story_bucket_suggested flag is true or whose first label is
     * SUGGESTED, the two things the tray's card reads before it says "Suggested". Friends' stories,
     * Pages you follow and your own story stay.
     */
    public static final BooleanSetting HIDE_SUGGESTED_STORIES =
            new BooleanSetting("hushfacebook_hide_suggested_stories", TRUE);

    /**
     * The "Find friends from contacts" card in the Stories tray, which asks to upload the phone's
     * contacts: a bucket whose type is CONTACT_IMPORTER_STORY, the type the tray's card dispatcher
     * draws that card for. Stories and the other cards stay.
     */
    public static final BooleanSetting HIDE_CONTACT_IMPORT_CARD =
            new BooleanSetting("hushfacebook_hide_contact_import_card", TRUE);

    /**
     * The buckets of the Stories tray that hold a Page's stories: their story_bucket_owner is a
     * Page, or their type is PAGE_STORY or SHARED_PAGE_STORY (#313). Friends' stories stay. Off until
     * you turn it on.
     */
    public static final BooleanSetting HIDE_PAGE_STORIES =
            new BooleanSetting("hushfacebook_hide_page_stories", FALSE);

    /**
     * The other way round from {@link #HIDE_PAGE_STORIES}: the buckets of the Stories tray that hold
     * a person's stories, a friend's or someone's you follow, so the Pages you follow are what's left
     * (#616). A person's bucket is one whose story_bucket_owner is a User and whose type isn't a
     * Page's. Your own story, the Add to story tiles, friend requests and the cards stay, and a
     * suggested story goes by Hide suggested stories. Off until you turn it on.
     */
    public static final BooleanSetting HIDE_PEOPLE_STORIES =
            new BooleanSetting("hushfacebook_hide_people_stories", FALSE);

    /**
     * The buckets of the Stories tray you've watched: their is_bucket_seen_by_viewer flag is true,
     * the one that greys the ring (#317). A new story turns it back, so the bucket comes back with
     * it. Off until you turn it on.
     */
    public static final BooleanSetting HIDE_SEEN_STORIES =
            new BooleanSetting("hushfacebook_hide_seen_stories", FALSE);

    /**
     * The buckets of the Stories tray you've watched move to its end, after the ones you haven't, each
     * group in Facebook's order (#489). Hide seen stories goes first, so with it on they leave instead.
     * Off until you turn it on.
     */
    public static final BooleanSetting SEEN_STORIES_LAST =
            new BooleanSetting("hushfacebook_seen_stories_last", FALSE);

    /**
     * Keep visible stories in order as background pages arrive (#715), and Home's stories row where
     * it is as they do, as {@link #KEEP_STORIES_PLACE} keeps it.
     */
    public static final BooleanSetting KEEP_STORY_ORDER =
            new BooleanSetting("hushfacebook_keep_story_order", FALSE);

    /**
     * Home's stories row stays where you left it when a story closes, where Facebook goes back to
     * the row's start on its own (#764). A tap on Home and a pull to refresh still go there.
     */
    public static final BooleanSetting KEEP_STORIES_PLACE =
            new BooleanSetting("hushfacebook_keep_stories_place", FALSE);

    /**
     * The other way round from {@link #HIDE_SEEN_STORIES} (#340): the Stories tray keeps only the
     * buckets you've watched, and Hide seen stories waits while this is on. Off until you turn it on.
     */
    public static final BooleanSetting SHOW_ONLY_WATCHED_STORIES =
            new BooleanSetting("hushfacebook_show_only_watched_stories", FALSE);

    /**
     * The Stories tray's buckets whose tile came into view on an earlier visit to Facebook, watched or
     * not (#463). A new story brings the person back. Off until you turn it on.
     */
    public static final BooleanSetting HIDE_PASSED_STORIES =
            new BooleanSetting("hushfacebook_hide_passed_stories", FALSE);

    /**
     * The tiles of stories you've watched show faded and gray in Home's stories row (#666), watched on
     * this phone with View stories anonymously on too, which Facebook's own gray ring never hears of.
     * The tray filter tells which ones, and Round stories tray's tile hook draws them. Off until you
     * turn it on.
     */
    public static final BooleanSetting GRAY_WATCHED_STORIES =
            new BooleanSetting("hushfacebook_gray_watched_stories", FALSE);

    /**
     * The cards beside Create story in the Stories tray that suggest a story to make, such as
     * "Share music you love": the tray's fetch asks the server to leave out their list,
     * skip_srtt_item_list, as Facebook does for the Video tab's tray. Off until you turn it on.
     */
    public static final BooleanSetting HIDE_STORY_PROMPTS =
            new BooleanSetting("hushfacebook_hide_story_prompts", FALSE);

    /**
     * The Create story tile at the start of Home's Stories tray
     * ({@link app.morphe.extension.facebook.stories.CreateStoryTile}, #445). The stories in the tray
     * stay. Off until you turn it on. A change shows when Facebook next builds the tray.
     */
    public static final BooleanSetting HIDE_CREATE_STORY =
            new BooleanSetting("hushfacebook_hide_create_story", FALSE);

    /** Keep a finished Story visible until the user navigates. */
    public static final BooleanSetting BLOCK_STORY_AUTO_ADVANCE =
            new BooleanSetting("hushfacebook_block_story_auto_advance", FALSE);

    /**
     * Stop Story auto-advance's second switch: a finished story starts again from the beginning
     * through Facebook's own restart, instead of holding its last frame. Off until you turn it on.
     */
    public static final BooleanSetting LOOP_STORIES =
            new BooleanSetting("hushfacebook_loop_stories", FALSE, Setting.parent(BLOCK_STORY_AUTO_ADVANCE));

    /**
     * The batches of viewed story cards the story viewer sends as DirectSeenMutation, which put you
     * on each story's viewer list. Held back, replies and reactions still show you, and a bucket
     * watched to its newest story is marked watched on the phone only (StorySeen, #61). Saved off,
     * the buckets kept for that are forgotten.
     */
    public static final BooleanSetting VIEW_STORIES_ANONYMOUSLY =
            new BooleanSetting("hushfacebook_view_stories_anonymously", FALSE);

    /**
     * View stories anonymously's second switch: an eye button over each story that marks it, so the
     * next report of viewed stories carries the marked ones and nothing else. Off until it's turned on.
     */
    public static final BooleanSetting MARK_STORIES_SEEN =
            new BooleanSetting("hushfacebook_mark_stories_seen", FALSE);

    /**
     * A video posted only to your Story asks the upload server for high quality instead of the
     * standard quality it gets otherwise ({@link
     * app.morphe.extension.facebook.stories.StoryUpload}, #123). Starts off.
     */
    public static final BooleanSetting UPLOAD_STORIES_IN_HD =
            new BooleanSetting("hushfacebook_upload_stories_in_hd", FALSE);

    /**
     * A photo posted to your Story is saved at JPEG quality 100 at its own size before it goes up,
     * instead of the 90 the Story editor holds it to ({@link
     * app.morphe.extension.facebook.stories.StoryUpload#photoQuality}, #659). Starts off. Asked as
     * each photo is saved, so it needs no restart.
     */
    public static final BooleanSetting UPLOAD_STORY_PHOTOS_IN_HD =
            new BooleanSetting("hushfacebook_upload_story_photos_in_hd", FALSE);

    /**
     * A photo posted to your feed goes up through Facebook's own HD upload, up to 6144 pixels on the
     * long side instead of 2048 ({@link app.morphe.extension.facebook.feed.PhotoUpload}, #725).
     * Starts off.
     */
    public static final BooleanSetting UPLOAD_PHOTOS_IN_HD =
            new BooleanSetting("hushfacebook_upload_photos_in_hd", FALSE);

    /**
     * A song added to a photo for your Story gets a clip of at least 30 seconds instead of
     * Facebook's 15 ({@link app.morphe.extension.facebook.stories.StoryMusic}, #156). Starts off.
     * Read each time a song is picked.
     */
    public static final BooleanSetting LONGER_STORY_MUSIC =
            new BooleanSetting("hushfacebook_longer_story_music", FALSE);

    /**
     * Home's stories row drawn as round pictures ({@link app.morphe.extension.facebook.stories.StoriesTrayCircles},
     * #260). Starts off. Read as each tile appears.
     */
    public static final BooleanSetting STORIES_TRAY_CIRCLES =
            new BooleanSetting("hushfacebook_stories_tray_circles", FALSE);

    /** The diameter of those pictures in dp, digits only, blank for the default. Not a switch. */
    public static final StringSetting STORIES_TRAY_SIZE =
            new StringSetting("hushfacebook_stories_tray_size", "");

    /**
     * A tap in the middle of a story shows a play and pause button, like Reels ({@link
     * app.morphe.extension.facebook.stories.StoryTaps}, #380). Starts off. Read on each tap.
     */
    public static final BooleanSetting STORY_PLAY_BUTTON =
            new BooleanSetting("hushfacebook_story_play_button", FALSE);

    /**
     * Stories change only on a double tap, and a single tap pauses ({@link
     * app.morphe.extension.facebook.stories.StoryTaps}, #380). Starts off. Read on each tap.
     */
    public static final BooleanSetting STORY_DOUBLE_TAP =
            new BooleanSetting("hushfacebook_story_double_tap", FALSE);

    /**
     * The song and effect credits leave the line under the poster's name on a story ({@link
     * app.morphe.extension.facebook.stories.StoryViewerCleanup}, #380). Starts off. Read as the line draws.
     */
    public static final BooleanSetting HIDE_STORY_CREDITS =
            new BooleanSetting("hushfacebook_hide_story_credits", FALSE);

    /**
     * The row of suggested replies leaves the bottom of a story ({@link
     * app.morphe.extension.facebook.stories.StoryViewerCleanup}, #380). Starts off. Read as the row draws.
     */
    public static final BooleanSetting HIDE_STORY_REPLY_SUGGESTIONS =
            new BooleanSetting("hushfacebook_hide_story_reply_suggestions", FALSE);

    /**
     * The Subscribe pill leaves the top of a story ({@link
     * app.morphe.extension.facebook.stories.StoryViewerCleanup}, #380). Starts off. Read as the pill draws.
     */
    public static final BooleanSetting HIDE_STORY_SUBSCRIBE =
            new BooleanSetting("hushfacebook_hide_story_subscribe", FALSE);

    /**
     * The Follow button leaves the top of a story from someone you don't follow ({@link
     * app.morphe.extension.facebook.stories.StoryViewerCleanup}, #543). Starts off. Read as the button draws.
     */
    public static final BooleanSetting HIDE_STORY_FOLLOW =
            new BooleanSetting("hushfacebook_hide_story_follow", FALSE);

    /**
     * The next people's stories open without the "Up next" card that holds the first one still while
     * it counts down, and someone's last story moves on without the "Up next" chooser asking whose
     * stories to watch next ({@link app.morphe.extension.facebook.stories.StoryViewerCleanup}, #544).
     * Starts off. Read as each person's stories open and as their last story ends.
     */
    public static final BooleanSetting HIDE_STORY_UP_NEXT =
            new BooleanSetting("hushfacebook_hide_story_up_next", FALSE);

    /**
     * The "Are you interested in stories from ...?" question that Facebook pops up over a Page's
     * story, with Interested and Not interested buttons, never shows, and the story keeps playing
     * ({@link app.morphe.extension.facebook.stories.StoryViewerCleanup}, #490). Starts off. Read
     * each time Facebook goes to show the question.
     */
    public static final BooleanSetting HIDE_STORY_INTEREST_PROMPT =
            new BooleanSetting("hushfacebook_hide_story_interest_prompt", FALSE);

    /**
     * A story that leaves out how long ago it was posted, like a Page's, shows it next to the name
     * the way a friend's story does ({@link app.morphe.extension.facebook.stories.StoryViewerCleanup},
     * #563). Starts off. Read as each story's header is built.
     */
    public static final BooleanSetting SHOW_STORY_TIME =
            new BooleanSetting("hushfacebook_show_story_time", FALSE);

    /**
     * The bar under someone else's story leaves: the repost button, the Send message box and the quick
     * reactions ({@link app.morphe.extension.facebook.stories.StoryViewerCleanup}, #542), and a swipe
     * up on the story no longer slides up the reply sheet. Starts off. Read as the bar draws and on
     * each swipe up.
     */
    public static final BooleanSetting HIDE_STORY_REPLY_BAR =
            new BooleanSetting("hushfacebook_hide_story_reply_bar", FALSE);

    /**
     * The "Add to story" card Facebook puts between other people's stories, the plain one and the
     * ones built from photos in the phone's gallery, stays out of the viewer ({@link
     * app.morphe.extension.facebook.stories.StoryViewerCleanup}, #439). Starts off. Read as the
     * viewer lays out its stories.
     */
    public static final BooleanSetting HIDE_STORY_CREATE_CARDS =
            new BooleanSetting("hushfacebook_hide_story_create_cards", FALSE);

    /**
     * A thin bar along the bottom of a story fills as it plays ({@link
     * app.morphe.extension.facebook.stories.StoryProgressBar}, #380). Starts off. Read as the story plays.
     */
    public static final BooleanSetting STORY_PROGRESS_BAR =
            new BooleanSetting("hushfacebook_story_progress_bar", FALSE);

    /**
     * The cube Facebook turns between people's stories stays flat, so their pages slide across ({@link
     * app.morphe.extension.facebook.stories.StoryViewerCleanup}, #521). Starts off. Read on each frame of a swipe.
     */
    public static final BooleanSetting STORY_FLAT_SLIDE =
            new BooleanSetting("hushfacebook_story_flat_slide", FALSE);

    /**
     * The story and LIVE rings leave the profile pictures at the top of posts, and a tap on the picture
     * opens the profile ({@link app.morphe.extension.facebook.stories.StoryRings}, #397). Starts off.
     * Read as each post's header draws.
     */
    public static final BooleanSetting HIDE_FEED_STORY_RINGS =
            new BooleanSetting("hushfacebook_hide_feed_story_rings", FALSE);

    /** The story ring leaves the profile pictures beside comments (#397). Starts off. Read as each comment draws. */
    public static final BooleanSetting HIDE_COMMENT_STORY_RINGS =
            new BooleanSetting("hushfacebook_hide_comment_story_rings", FALSE);

    /**
     * The story and LIVE rings leave the profile picture on a profile, and the lists and search
     * results that draw it the same way (#397). Starts off. Read as the picture draws.
     */
    public static final BooleanSetting HIDE_PROFILE_STORY_RINGS =
            new BooleanSetting("hushfacebook_hide_profile_story_rings", FALSE);

    /** The two page filters that take server-inlined ads out of Reels and Watch. */
    public static final BooleanSetting HIDE_SPONSORED_REELS =
            new BooleanSetting("hushfacebook_hide_sponsored_reels", TRUE);

    /** The modules of a page of search results that Facebook's search result role marks as ads. */
    public static final BooleanSetting HIDE_SPONSORED_SEARCH_RESULTS =
            new BooleanSetting("hushfacebook_hide_sponsored_search_results", TRUE);

    /** The posts on a profile or Page timeline that carry Facebook's sponsored data. */
    public static final BooleanSetting HIDE_SPONSORED_PROFILE_POSTS =
            new BooleanSetting("hushfacebook_hide_sponsored_profile_posts", TRUE);

    /**
     * The note bubble on a profile picture, left out of the profile's Bloks layout ({@link
     * app.morphe.extension.facebook.profile.ProfileNotes}). Starts off. Read each time Facebook
     * lays the profile out, so a change shows the next time a profile opens.
     */
    public static final BooleanSetting HIDE_PROFILE_NOTES =
            new BooleanSetting("hushfacebook_hide_profile_notes", FALSE) {
                @Override
                protected void onValueChanged() {
                    ProfileNotes.SWITCHES.changed();
                }
            };

    /**
     * The Send a gift button on other people's profiles, left out of the profile's Bloks layout the
     * same way ({@link app.morphe.extension.facebook.profile.ProfileNotes}, #576). Starts off. Read
     * each time Facebook lays the profile out, so a change shows the next time a profile opens.
     */
    public static final BooleanSetting HIDE_PROFILE_GIFTS =
            new BooleanSetting("hushfacebook_hide_profile_gifts", FALSE) {
                @Override
                protected void onValueChanged() {
                    ProfileNotes.SWITCHES.changed();
                }
            };

    /**
     * The Message button at the top of profiles and Pages, Send a message included, left out of the
     * profile's Bloks layout by the type of the action it runs
     * ({@link app.morphe.extension.facebook.profile.ProfileButtons}, #564). Starts off. Read each time
     * Facebook lays the profile out, so a change shows the next time a profile opens.
     */
    public static final BooleanSetting HIDE_PROFILE_MESSAGE =
            new BooleanSetting("hushfacebook_hide_profile_message", FALSE) {
                @Override
                protected void onValueChanged() {
                    ProfileNotes.SWITCHES.changed();
                }
            };

    /**
     * Add friend at the top of profiles, left out the same way, only while a friend request can go out:
     * Friends, Requested and Respond stay ({@link app.morphe.extension.facebook.profile.ProfileButtons},
     * #564). Starts off.
     */
    public static final BooleanSetting HIDE_PROFILE_ADD_FRIEND =
            new BooleanSetting("hushfacebook_hide_profile_add_friend", FALSE) {
                @Override
                protected void onValueChanged() {
                    ProfileNotes.SWITCHES.changed();
                }
            };

    /**
     * Follow at the top of profiles and Pages, Following included, left out the same way. A Page's
     * Like stays ({@link app.morphe.extension.facebook.profile.ProfileButtons}, #564). Starts off.
     */
    public static final BooleanSetting HIDE_PROFILE_FOLLOW =
            new BooleanSetting("hushfacebook_hide_profile_follow", FALSE) {
                @Override
                protected void onValueChanged() {
                    ProfileNotes.SWITCHES.changed();
                }
            };

    /**
     * Show your profile is verified, the Meta Verified offer in the menu behind the three dots on your
     * own profile, left out of the menu's rows ({@link app.morphe.extension.facebook.profile.ProfileMenu},
     * #564). Only the row goes; nothing tells Facebook the account is verified. Starts off. Read each
     * time Facebook builds the menu.
     */
    public static final BooleanSetting HIDE_PROFILE_MENU_VERIFIED =
            new BooleanSetting("hushfacebook_hide_profile_menu_verified", FALSE);

    /**
     * Turn on professional mode, left out of the same menu
     * ({@link app.morphe.extension.facebook.profile.ProfileMenu}, #564). Turn off professional mode
     * stays. Starts off. Read each time Facebook builds the menu.
     */
    public static final BooleanSetting HIDE_PROFILE_MENU_PROFESSIONAL =
            new BooleanSetting("hushfacebook_hide_profile_menu_professional", FALSE);

    /**
     * Keep track of your friends list ({@link app.morphe.extension.facebook.profile.FriendList}, #597):
     * each time your own All friends list is scrolled to its end, it's kept on this phone, and anyone
     * on the copy before who isn't on the new one goes on Friends no longer on your list. Starts off.
     */
    public static final BooleanSetting FRIEND_LIST_WATCH =
            new BooleanSetting("hushfacebook_friend_list_watch", FALSE);

    /**
     * Delete your posts in bulk ({@link app.morphe.extension.facebook.profile.OwnPosts}, #635): while
     * on, the posts of yours your own profile shows are kept in memory for Your posts to delete, which
     * deletes the ones you pick through Facebook's own delete, 3 to 6 seconds apart, up to
     * {@link #DELETE_POSTS_A_DAY} a day. Nothing is deleted unless you tap Delete there. Starts off.
     */
    public static final BooleanSetting DELETE_OWN_POSTS =
            new BooleanSetting("hushfacebook_delete_own_posts", FALSE);

    /**
     * The most deletes a day under Delete your posts in bulk (#635), digits only, blank for
     * {@link app.morphe.extension.facebook.profile.BulkDelete#DEFAULT_CAP}. Not a switch.
     */
    public static final StringSetting DELETE_POSTS_A_DAY =
            new StringSetting("hushfacebook_delete_posts_a_day", "");

    /**
     * Delete old posts on a schedule ({@link app.morphe.extension.facebook.profile.OldPostsCleanup},
     * #635): with Delete your posts in bulk on too, the posts and shares of yours your own profile
     * shows are remembered on this phone, ids and dates only, and once a day when Facebook comes to
     * the front the ones older than {@link #DELETE_OLDER_THAN_DAYS} go, paced like the list and
     * within its daily limit. Starts off, and stays out of a settings file.
     */
    public static final BooleanSetting DELETE_OLD_POSTS =
            new BooleanSetting("hushfacebook_delete_old_posts", FALSE, Setting.parent(DELETE_OWN_POSTS));

    /**
     * How old a post must be, in days, before Delete old posts on a schedule deletes it (#635),
     * digits only, blank for {@link app.morphe.extension.facebook.profile.OldPostsCleanup#DEFAULT_DAYS}.
     * Not a switch. Its row is greyed out until both switches are on.
     */
    public static final StringSetting DELETE_OLDER_THAN_DAYS = new StringSetting(
            "hushfacebook_delete_older_than_days", "", Setting.parentsAll(DELETE_OWN_POSTS, DELETE_OLD_POSTS));

    /**
     * Friends, followers and following counts of your own profile that you type yourself, shown on this
     * phone only ({@link app.morphe.extension.facebook.profile.LocalProfileCounts}, #280). Starts off.
     * Read each time Facebook lays the profile out, so a change shows the next time a profile opens.
     */
    public static final BooleanSetting LOCAL_PROFILE_COUNTS =
            new BooleanSetting("hushfacebook_local_profile_counts", FALSE);

    /** A drawn check beside the name on your own profile, independent of the counts (#280). */
    public static final BooleanSetting LOCAL_PROFILE_BADGE =
            new BooleanSetting("hushfacebook_local_profile_badge", FALSE);

    /** The count shown for Friends on your own profile: digits only, blank keeps Facebook's own. Not a switch. */
    public static final StringSetting LOCAL_FRIENDS =
            new StringSetting("hushfacebook_local_friends", "");

    /** The count shown for Followers on your own profile: digits only, blank keeps Facebook's own. Not a switch. */
    public static final StringSetting LOCAL_FOLLOWERS =
            new StringSetting("hushfacebook_local_followers", "");

    /** The count shown for Following on your own profile: digits only, blank keeps Facebook's own. Not a switch. */
    public static final StringSetting LOCAL_FOLLOWING =
            new StringSetting("hushfacebook_local_following", "");

    /**
     * Facebook's own Save button in the row under a post, beside Like, Comment and Share (issue
     * #265, {@link app.morphe.extension.facebook.feed.PostSaveButton}). Starts off. Read each time
     * a post's row is built, so a change shows on posts drawn after it.
     */
    public static final BooleanSetting POST_SAVE_BUTTON =
            new BooleanSetting("hushfacebook_post_save_button", FALSE);

    /**
     * "12 saves" on a post's Save button in the row that puts the counts inside the buttons, from the
     * count Facebook keeps on the post's feedback and never draws there (#721,
     * {@link app.morphe.extension.facebook.feed.PostSaveButton#countsSaves}). Starts off. Works on a
     * Save button Facebook draws itself too, so it doesn't hang off {@link #POST_SAVE_BUTTON}. Read
     * each time a button's count is written, so a change shows on posts drawn after it.
     */
    public static final BooleanSetting POST_SAVE_COUNT =
            new BooleanSetting("hushfacebook_post_save_count", FALSE);

    /**
     * A Download button in the row under a post holding a video or photos (issue #151, {@link
     * app.morphe.extension.facebook.download.PostDownloadButton}). It saves through Download feed
     * and Watch videos and Save any photo, so it needs those on. Starts off.
     */
    public static final BooleanSetting POST_DOWNLOAD_BUTTON =
            new BooleanSetting("hushfacebook_post_download_button", FALSE);

    /**
     * Each takes one button out of the row under a post (issue #265, {@link
     * app.morphe.extension.facebook.feed.PostSaveButton}): Like, Comment, Repost (#450), Share,
     * Send, Stars (the button some creators' posts get for sending them Stars or gifts, #483), or
     * Save, which Facebook now shows some accounts on its own (#541) and which this wins over
     * POST_SAVE_BUTTON. Start off.
     */
    public static final BooleanSetting HIDE_POST_LIKE_BUTTON =
            new BooleanSetting("hushfacebook_hide_post_like_button", FALSE);
    public static final BooleanSetting HIDE_POST_COMMENT_BUTTON =
            new BooleanSetting("hushfacebook_hide_post_comment_button", FALSE);
    public static final BooleanSetting HIDE_POST_REPOST_BUTTON =
            new BooleanSetting("hushfacebook_hide_post_repost_button", FALSE);
    public static final BooleanSetting HIDE_POST_SHARE_BUTTON =
            new BooleanSetting("hushfacebook_hide_post_share_button", FALSE);
    public static final BooleanSetting HIDE_POST_SEND_BUTTON =
            new BooleanSetting("hushfacebook_hide_post_send_button", FALSE);
    public static final BooleanSetting HIDE_POST_STARS_BUTTON =
            new BooleanSetting("hushfacebook_hide_post_stars_button", FALSE);
    public static final BooleanSetting HIDE_POST_SAVE_BUTTON =
            new BooleanSetting("hushfacebook_hide_post_save_button", FALSE);

    /**
     * The Messenger "Send message" bar some posts get once you've stayed on them a moment, under the
     * post and over its reaction counts, is left out ({@link app.morphe.extension.facebook.feed.SendMessageCta},
     * issue #609). Read as each post's buttons are picked, so a change shows on the posts drawn after it.
     */
    public static final BooleanSetting HIDE_POST_SEND_MESSAGE =
            new BooleanSetting("hushfacebook_hide_post_send_message", FALSE);

    /**
     * A tap on the empty part of the row under a post, between its buttons and the reaction faces,
     * does nothing instead of opening the comments or who reacted (#540, {@link
     * app.morphe.extension.facebook.feed.PostRowTaps}). The buttons keep their own taps. Starts off.
     */
    public static final BooleanSetting IGNORE_POST_ROW_TAPS =
            new BooleanSetting("hushfacebook_ignore_post_row_taps", FALSE);

    /**
     * When the buttons under a post have no room for their icons and words together, Facebook's
     * classic row shows the words alone; with this on it shows the icons alone (#778, {@link
     * app.morphe.extension.facebook.feed.PostButtonIcons}). Read as each row picks its layout, so a
     * change shows on the posts drawn after it. Starts off.
     */
    public static final BooleanSetting POST_BUTTON_ICONS =
            new BooleanSetting("hushfacebook_post_button_icons", FALSE);

    /**
     * The buttons under a post show their icons alone, also where Facebook has room for their words
     * (#778, {@link app.morphe.extension.facebook.feed.PostButtonIcons}). Counts stay. Read as each
     * row picks its layout, so a change shows on the posts drawn after it. Starts off.
     */
    public static final BooleanSetting POST_BUTTON_ICONS_ONLY =
            new BooleanSetting("hushfacebook_post_button_icons_only", FALSE);

    /**
     * The ads and boosted listings of Marketplace's feed: its query asks the server to skip them,
     * and its ads-only queries aren't sent.
     */
    public static final BooleanSetting HIDE_SPONSORED_MARKETPLACE_LISTINGS =
            new BooleanSetting("hushfacebook_hide_sponsored_marketplace_listings", TRUE);

    /**
     * Marketplace search reads rules in what's typed: a quoted term a title must hold, a minus term
     * it mustn't, and a place after in: the listing must be in
     * ({@link app.morphe.extension.facebook.ads.MarketplaceSearchSyntax}). Off, a search goes out as
     * typed and no Adv. Filters button shows. Facebook keeps the results of a search it has seen, so a
     * change asks for a restart.
     */
    public static final BooleanSetting MARKETPLACE_ADVANCED_SEARCH =
            new BooleanSetting("hushfacebook_marketplace_advanced_search", FALSE, true);

    /**
     * The Adv. Filters button on Marketplace's search results, which writes the rules
     * ({@link app.morphe.extension.facebook.navigation.MarketplaceFilterButton}). Starts off. Off, typed
     * rules still work. A change asks for a restart.
     */
    public static final BooleanSetting MARKETPLACE_FILTERS_BUTTON =
            new BooleanSetting("hushfacebook_marketplace_filters_button", FALSE, true,
                    Setting.parent(MARKETPLACE_ADVANCED_SEARCH));

    /**
     * The price, sort order, condition, date listed and availability picked on one Marketplace search
     * are on in the next one from the search box ({@link
     * app.morphe.extension.facebook.ads.MarketplaceFilterMemory}, #805). Read as each search goes out,
     * so it needs no restart. Off by default.
     */
    public static final BooleanSetting REMEMBER_MARKETPLACE_FILTERS =
            new BooleanSetting("hushfacebook_remember_marketplace_filters", FALSE);

    /**
     * The filters {@link #REMEMBER_MARKETPLACE_FILTERS} puts back, in the words of a search page's
     * address. Hushfacebook writes it, never a person, and a settings file leaves it out.
     */
    public static final StringSetting MARKETPLACE_FILTERS_KEPT =
            new StringSetting("hushfacebook_marketplace_filters_kept", "");

    /**
     * A listing's own page says when it was listed, after its place
     * ({@link app.morphe.extension.facebook.ads.MarketplaceListingAge}). Read as each listing page
     * loads, so a change shows on the next one.
     */
    public static final BooleanSetting MARKETPLACE_LISTING_DATE =
            new BooleanSetting("hushfacebook_marketplace_listing_date", TRUE);

    /**
     * Marketplace's home comes without its feed of listings (#643): the home feed's answers reach
     * the screen with their listings taken out and no next page
     * ({@link app.morphe.extension.facebook.ads.MarketplaceSearchAds}). Search and its results stay.
     * Read as each answer starts, so a change shows the next time the feed loads. Off by default.
     */
    public static final BooleanSetting HIDE_MARKETPLACE_FEED =
            new BooleanSetting("hushfacebook_hide_marketplace_feed", FALSE);

    /**
     * Listings that can only be shipped, the ones with "Ships for" under the price, leave
     * Marketplace's home feed and search results (D#31): a listing whose delivery types are all
     * shipping ({@link app.morphe.extension.facebook.ads.MarketplaceSearchAds#shipsOnly}). One that
     * also offers pickup or a meetup stays. Read as each answer starts, so a change shows the next
     * time the feed or a search loads. Off by default.
     */
    public static final BooleanSetting HIDE_SHIPPED_MARKETPLACE_LISTINGS =
            new BooleanSetting("hushfacebook_hide_shipped_marketplace_listings", FALSE);

    /**
     * eBay's listings, the ones Facebook shows in Marketplace as partner listings, leave its home
     * feed and search results (#699), known by
     * {@link app.morphe.extension.facebook.ads.MarketplaceSearchAds#fromEbay}. Read as each answer
     * starts, so a change shows the next time the feed or a search loads. Off by default.
     */
    public static final BooleanSetting HIDE_EBAY_MARKETPLACE_LISTINGS =
            new BooleanSetting("hushfacebook_hide_ebay_marketplace_listings", FALSE);

    /**
     * Listings whose price only stands in for one, $1, $123, $1,234, $1,111 and the like, leave
     * Marketplace's home feed and search results, known by {@link
     * app.morphe.extension.facebook.ads.MarketplacePrices}. Free ones stay. Read as each answer
     * starts, so a change shows the next time the feed or a search loads. Off by default.
     */
    public static final BooleanSetting HIDE_MADE_UP_MARKETPLACE_PRICES =
            new BooleanSetting("hushfacebook_hide_made_up_marketplace_prices", FALSE);

    /**
     * Free listings leave Marketplace's home feed and search results. A search that asks for them,
     * by a top price of zero, by Facebook's free category or by the word free, keeps them ({@link
     * app.morphe.extension.facebook.ads.MarketplacePrices#searched}). Read as each answer starts, so
     * a change shows the next time the feed or a search loads. Off by default.
     */
    public static final BooleanSetting HIDE_FREE_MARKETPLACE_LISTINGS =
            new BooleanSetting("hushfacebook_hide_free_marketplace_listings", FALSE);

    /**
     * Listings with a phrase from {@link #HIDDEN_WORDS} and none from {@link #KEPT_WORDS} in their
     * title leave Marketplace's home feed and search results, matched as posts are. It doesn't wait
     * for {@link #HIDE_POSTS_WITH_WORDS}. Off by default.
     */
    public static final BooleanSetting MARKETPLACE_WORDS =
            new BooleanSetting("hushfacebook_marketplace_words", FALSE);

    /**
     * The sellers whose listings leave Marketplace's home feed and search results, a line each: the
     * number Facebook gives them, a space and the name they had when picked. Empty, everyone's show.
     */
    public static final StringSetting HIDDEN_MARKETPLACE_SELLERS =
            new StringSetting("hushfacebook_hidden_marketplace_sellers", "");

    /**
     * A seller's Marketplace page always offers View profile, which opens the seller's regular
     * Facebook profile ({@link app.morphe.extension.facebook.navigation.MarketplaceSellerProfile}).
     * Off or paused, the page asks Facebook's experiment flag again, which shows it to some accounts.
     */
    public static final BooleanSetting SHOW_SELLER_VIEW_PROFILE =
            new BooleanSetting("hushfacebook_show_seller_view_profile", TRUE);

    /**
     * Facebook's safe area for React Native pages counts only what overlaps the page itself, so a
     * Marketplace listing that already sits below the status bar doesn't pad its top by the bar's
     * height again ({@link app.morphe.extension.facebook.navigation.ListingGap}). Off or paused, the
     * pages get the whole window's insets as Facebook hands them out.
     */
    public static final BooleanSetting REMOVE_LISTING_GAP =
            new BooleanSetting("hushfacebook_remove_listing_gap", TRUE);

    /**
     * The ads Instant Games ask Facebook for ({@link app.morphe.extension.facebook.ads.GameAds}): each
     * request is answered with no ad.
     */
    public static final BooleanSetting BLOCK_GAME_ADS =
            new BooleanSetting("hushfacebook_block_game_ads", TRUE);

    /**
     * With {@link #BLOCK_GAME_ADS} on, a rewarded video a game asks for is answered as watched
     * ({@link app.morphe.extension.facebook.ads.GameAds#answer}): no ad loads and the game grants
     * its reward. Other game ads still get none.
     */
    public static final BooleanSetting ANSWER_REWARDED_GAME_ADS =
            new BooleanSetting("hushfacebook_answer_rewarded_game_ads", FALSE);

    /**
     * The product cards of the shop links a creator attaches to a post go: on a reel, under a feed
     * post and floating over the comment box ({@link app.morphe.extension.facebook.ads.AffiliateLinks}).
     * The "Commission eligible" label has its own switch, {@link #HIDE_COMMISSION_LABEL}. A change
     * shows on the reels, posts and comment sheets built after it.
     */
    public static final BooleanSetting HIDE_AFFILIATE_LINKS =
            new BooleanSetting("hushfacebook_hide_affiliate_links", TRUE);

    /** The "Commission eligible" label under a reel's creator goes (#329). Shows on the reels built after a change. */
    public static final BooleanSetting HIDE_COMMISSION_LABEL =
            new BooleanSetting("hushfacebook_hide_commission_label", FALSE);

    /**
     * The chips under a reel that prompt you to make something (Remix, Use template, Add yours,
     * Edits) or promote something (Stars, games, a partner app, a link out of Facebook). A chip of
     * any other type stays.
     */
    public static final BooleanSetting HIDE_REEL_CHIPS =
            new BooleanSetting("hushfacebook_hide_reel_chips", FALSE);

    /**
     * The Follow button in a reel's author row, through Facebook's own check for offering it, and
     * the Following button an author you already follow gets there, through its config for
     * removing that one.
     */
    public static final BooleanSetting HIDE_REEL_FOLLOW_BUTTON =
            new BooleanSetting("hushfacebook_hide_reel_follow_button", FALSE);

    /**
     * The Subscribe pill beside a full-screen video's author, where Facebook offers Subscribe
     * instead of Follow. A Follow pill stays (#291). Subscribe takes effect with one tap and no
     * prompt.
     */
    public static final BooleanSetting HIDE_VIDEO_SUBSCRIBE_BUTTON =
            new BooleanSetting("hushfacebook_hide_video_subscribe_button", FALSE);

    /**
     * The comment Facebook previews under a reel and the bubbles of friends who reacted. Both
     * queries are skipped, so neither is drawn.
     */
    public static final BooleanSetting HIDE_REEL_SOCIAL_FOOTER =
            new BooleanSetting("hushfacebook_hide_reel_social_footer", FALSE);

    /**
     * The "Threads you might like" card between reels, a mid-card Facebook types THREADS_MIDCARD.
     * It comes off each batch of reels as it arrives. Off until it's turned on, since nobody has
     * seen the card go on a signed-in Reels feed yet.
     */
    public static final BooleanSetting HIDE_REEL_THREADS_CARDS =
            new BooleanSetting("hushfacebook_hide_reel_threads_cards", FALSE);

    /**
     * The carousels of posts between reels: Groups, "Catch up on conversations" (#441), a mid-card
     * Facebook types NEWS_FEED_MIDCARD, and group posts on one topic, typed
     * GROUPS_SINGLE_TOPIC_CONVERSATIONS. They come off each batch of reels as it arrives.
     * Off until it's turned on, like the Threads card.
     */
    public static final BooleanSetting HIDE_REEL_POST_CARDS =
            new BooleanSetting("hushfacebook_hide_reel_post_cards", FALSE);

    /**
     * Only reels from accounts you follow on the Reels tab ({@link
     * app.morphe.extension.facebook.reels.FollowedReels}, #349): a reel whose author Facebook's own
     * Follow button would offer to follow comes off each batch as it arrives. Off by default, since
     * the tab then fills slower.
     */
    public static final BooleanSetting FOLLOWED_REELS_ONLY =
            new BooleanSetting("hushfacebook_followed_reels_only", FALSE);

    /**
     * Hide reels with few likes on the Reels tab ({@link app.morphe.extension.facebook.reels.ReelLikes},
     * #693): a reel whose story says it has fewer likes than {@link #REEL_LIKE_FLOOR} comes off each
     * batch as it arrives. A reel whose story carries no like count stays. Off by default.
     */
    public static final BooleanSetting HIDE_FEW_LIKE_REELS =
            new BooleanSetting("hushfacebook_hide_few_like_reels", FALSE);

    /**
     * Hide photo posts in Reels ({@link app.morphe.extension.facebook.reels.ReelPhotos}, #267): an item
     * whose story shows a photo and no video, or has nothing attached (a text post, D#763), comes off
     * each batch of the Reels tab as it arrives. Off by default.
     */
    public static final BooleanSetting HIDE_REEL_PHOTO_POSTS =
            new BooleanSetting("hushfacebook_hide_reel_photo_posts", FALSE);

    /**
     * The fewest likes a reel keeps under Hide reels with few likes (#693), digits only, blank for
     * {@link app.morphe.extension.facebook.reels.ReelLikes#DEFAULT_FLOOR}. Not a switch. Read as each
     * batch of reels arrives.
     */
    public static final StringSetting REEL_LIKE_FLOOR =
            new StringSetting("hushfacebook_reel_like_floor", "");

    /** Independent minimums on the Reels tab (#693). A blank row leaves that count alone. */
    public static final StringSetting REEL_VIEW_FLOOR =
            new StringSetting("hushfacebook_reel_view_floor", "");
    public static final StringSetting REEL_COMMENT_FLOOR =
            new StringSetting("hushfacebook_reel_comment_floor", "");

    /**
     * Reels and the videos that open in the same viewer start in Facebook's own Clean mode, the
     * state its three-dot menu's Clean mode item puts one reel in, with the buttons down the side
     * hidden. Facebook's own pinch and menu still bring them back for that reel, and an ad reel's
     * overlay keeps its controls. Off until it's turned on, since nobody has seen it on a phone yet.
     */
    public static final BooleanSetting REEL_CLEAN_MODE =
            new BooleanSetting("hushfacebook_reel_clean_mode", FALSE);

    /**
     * A Clean mode button on a reel's sidebar, under the other buttons (#391). Its tap puts the
     * viewer in Facebook's own Clean mode, which then stays on from reel to reel until Facebook's
     * Clean mode button over a clean reel turns it off. It goes through Clean up Reels' store hooks
     * and Download any reel's sidebar, so a build without either shows no button. Starts off.
     */
    public static final BooleanSetting REEL_CLEAN_BUTTON =
            new BooleanSetting("hushfacebook_reel_clean_button", FALSE);

    /**
     * Faint Clean mode button (#519): Facebook's button out of Clean mode, over a clean reel's lower
     * right, draws at {@link app.morphe.extension.facebook.reels.CleanExitSpot#FAINT} of its opacity,
     * so the video's own text under it shows through. It still takes taps. Off by default, read each frame.
     */
    public static final BooleanSetting REEL_CLEAN_EXIT_FAINT =
            new BooleanSetting("hushfacebook_reel_clean_exit_faint", FALSE);

    /**
     * Back to Clean mode (#519): once the buttons are brought back over a reel with Always use
     * Clean mode or the Clean mode button on, the reel goes back into Clean mode on its own, when a
     * sheet opened over it closes or after a few seconds with no touch ({@link
     * app.morphe.extension.facebook.reels.ReelCleanReturn}). Starts off.
     */
    public static final EnumSetting<CleanReturn> REEL_CLEAN_RETURN =
            new EnumSetting<>("hushfacebook_reel_clean_return", CleanReturn.OFF);

    /**
     * A reel stops on its last frame instead of starting over, so a tap plays it again and a swipe
     * moves on. Any video in Facebook's Reels viewer counts as a reel, as a Page's reels opened from
     * its All tab do (#136). Feed videos in a feed, stories and every other video play as Facebook
     * has them. Off until it's turned on, since nobody has seen it on a phone yet.
     */
    public static final BooleanSetting PLAY_REELS_ONCE =
            new BooleanSetting("hushfacebook_play_reels_once", FALSE);

    /**
     * Reels and videos keep the sound they were made with instead of a version Facebook dubbed into
     * your language with Meta AI ({@link app.morphe.extension.facebook.reels.OriginalAudio}). The
     * player is told no language was asked for, so it keeps the video's main audio track. Off until
     * it's turned on, since nobody has seen it on a phone yet.
     */
    public static final BooleanSetting ORIGINAL_AUDIO =
            new BooleanSetting("hushfacebook_original_audio", FALSE);

    /**
     * The search pill under a reel's caption, Facebook's "search this" prompt with a suggested
     * query ({@link app.morphe.extension.facebook.reels.ReelDeclutter#hideSearchPill}, #173). The
     * component that draws it isn't built, and the comment sheet gets no prompt for the one over a
     * reel's comments ({@link app.morphe.extension.facebook.reels.ReelDeclutter#commentSearchPrompt},
     * #197). The search bar and send button over a reel opened from a profile stay out of its header
     * too ({@link app.morphe.extension.facebook.reels.ReelDeclutter#searchBarPart}, #201). Off until
     * it's turned on, since the pill depends on a
     * server setting and nobody has seen it go on a signed-in Reels feed yet.
     */
    public static final BooleanSetting HIDE_REEL_SEARCH_PILL =
            new BooleanSetting("hushfacebook_hide_reel_search_pill", FALSE);

    /**
     * Search and the button beside it at the top of a video or reel opened full screen, the Reels
     * profile button over a reel and More over a feed video ({@link
     * app.morphe.extension.facebook.reels.ViewerTopBar}, #311). Back stays, and so does More at the
     * foot of the side buttons, which holds Download. Asked after each layout of the screen.
     */
    public static final BooleanSetting HIDE_VIEWER_TOP_BUTTONS =
            new BooleanSetting("hushfacebook_hide_viewer_top_buttons", FALSE);

    /**
     * The "Reels" title in the header at the top of the Reels tab goes ({@link
     * app.morphe.extension.facebook.reels.ViewerTopBar}, #362). Menu and the other buttons stay.
     * Asked after each layout of the screen.
     */
    public static final BooleanSetting HIDE_REELS_TAB_TITLE =
            new BooleanSetting("hushfacebook_hide_reels_tab_title", FALSE);

    /**
     * Back at the start of the top bar of a video or reel opened full screen goes, and Menu in the
     * same spot on the Reels tab's header ({@link app.morphe.extension.facebook.reels.ViewerTopBar},
     * #388, #390). The phone's own back still goes back. Asked after each layout of the screen.
     */
    public static final BooleanSetting HIDE_VIEWER_BACK_BUTTON =
            new BooleanSetting("hushfacebook_hide_viewer_back_button", FALSE);

    /**
     * Burn-in guard on the Reels screen ({@link app.morphe.extension.facebook.reels.BurnInGuard},
     * #288): once the screen has gone {@link #BURN_IN_WAIT} without a touch, what shows beside the
     * video fades, and with {@link BurnInMode#DIM_AND_SHIFT} the screen also moves a step every two
     * minutes. Off by default. Read on each pass, so a change shows without a restart.
     */
    public static final EnumSetting<BurnInMode> BURN_IN_GUARD =
            new EnumSetting<>("hushfacebook_burn_in_guard", BurnInMode.OFF);

    /**
     * Dim after: how long the Reels screen goes untouched before Burn-in guard dims it (#288). A tap
     * on the video, or a double tap to like it, doesn't start it over. Five seconds by default.
     */
    public static final EnumSetting<BurnInWait> BURN_IN_WAIT =
            new EnumSetting<>("hushfacebook_burn_in_wait", BurnInWait.FIVE_SECONDS);

    /**
     * Stay dim when I tap (#288): once Burn-in guard has dimmed the Reels screen, no tap or swipe on
     * it brings the controls back, the next reel included, and they still work. Leaving Reels does.
     * Off by default.
     */
    public static final BooleanSetting BURN_IN_STAY_DIM =
            new BooleanSetting("hushfacebook_burn_in_stay_dim", FALSE);

    /**
     * Tap the video to bring them back (#523): once Burn-in guard has dimmed the controls, a tap on the
     * video brings them back and isn't handed to Facebook, so the video doesn't pause or play. A hold
     * and a swipe stay Facebook's. {@link #BURN_IN_STAY_DIM} wins over it. Off by default, read on each tap.
     */
    public static final BooleanSetting BURN_IN_TAP_BACK =
            new BooleanSetting("hushfacebook_burn_in_tap_back", FALSE, Setting.parentNot(BURN_IN_STAY_DIM));

    /**
     * Dim to (#523): how much of the buttons, caption and bars still shows once Burn-in guard dims
     * them, a percent from 0 to 100, digits only, blank for 25, the level from before it could be
     * picked ({@link app.morphe.extension.facebook.reels.BurnInGuard#levelPercent}). Not a switch.
     * Read on each pass.
     */
    public static final StringSetting BURN_IN_LEVEL =
            new StringSetting("hushfacebook_burn_in_level", "");

    /**
     * Smooth fade (#523): Burn-in guard eases the controls down as it dims them and back up as they
     * come back, rather than in one frame. Leaving the Reels screen still brings them back at once.
     * Off by default.
     */
    public static final BooleanSetting BURN_IN_FADE =
            new BooleanSetting("hushfacebook_burn_in_fade", FALSE);

    /**
     * Show Reels in gray: the Reels screen shows in black and white, video and buttons alike, and
     * every other screen keeps its colors ({@link app.morphe.extension.facebook.reels.GrayReels}).
     * The reels viewer's players draw into a TextureView while it's on, so the gray reaches the
     * video ({@link app.morphe.extension.facebook.media.TextureVideo}). Off by default. The screen
     * is read on each look; the video from the next player Facebook sets up.
     */
    public static final BooleanSetting GRAY_REELS =
            new BooleanSetting("hushfacebook_gray_reels", FALSE);

    /**
     * Turn gray over: how many minutes on the Reels screen {@link #GRAY_REELS} takes to go from full
     * color to gray ({@link app.morphe.extension.facebook.reels.GrayReels}). Fifteen minutes away
     * from Reels starts the colors over. At once by default, the gray as it always was. Read on each
     * look, so a change shows right away. It isn't a switch.
     */
    public static final EnumSetting<GrayOver> GRAY_REELS_OVER =
            new EnumSetting<>("hushfacebook_gray_reels_over", GrayOver.AT_ONCE, Setting.parent(GRAY_REELS));

    /**
     * Show time in Reels: a small label at the top of the Reels screen with the minutes watched
     * there, counted the way {@link #GRAY_REELS_OVER} counts them, with or without the gray
     * ({@link app.morphe.extension.facebook.reels.GrayReels}). Off by default. Read on each look.
     */
    public static final BooleanSetting REELS_MINUTES =
            new BooleanSetting("hushfacebook_reels_minutes", FALSE);

    /**
     * The numbers under a reel's Like, Comment and Share icons go, and the icons stay where they are
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#countText}, #180). Off by default.
     * A change shows on the buttons drawn after it.
     */
    public static final BooleanSetting HIDE_REEL_COUNTS =
            new BooleanSetting("hushfacebook_hide_reel_counts", FALSE);

    /**
     * The numbers under a reel's Like, Comment and Share icons read short, 43.8K for 43,878 and 1.2M
     * for 1,234,567, where Facebook writes the whole number ({@link
     * app.morphe.extension.facebook.reels.ReelDeclutter#countText}, #721). Off by default. {@link
     * #HIDE_REEL_COUNTS} wins.
     */
    public static final BooleanSetting SHORT_REEL_COUNTS =
            new BooleanSetting("hushfacebook_short_reel_counts", FALSE);

    /** With {@link #SHORT_REEL_COUNTS} on, a reel's short numbers drop their decimal: 43K for 43,878 (#721). Off by default. */
    public static final BooleanSetting SHORT_REEL_COUNTS_WHOLE =
            new BooleanSetting("hushfacebook_short_reel_counts_whole", FALSE);

    /** Rearrange or tint Facebook's own reel actions and their counts (#735). */
    public static final BooleanSetting REEL_BUTTON_ROW =
            new BooleanSetting("hushfacebook_reel_button_row", FALSE);
    public static final BooleanSetting REEL_BUTTON_ACCENT =
            new BooleanSetting("hushfacebook_reel_button_accent", FALSE);

    /**
     * The Save button down a reel's right side isn't built, and the buttons above it move down
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#hideSidebarButton}, #190). Off by
     * default. A change shows from the next reel.
     */
    public static final BooleanSetting HIDE_REEL_SAVE_BUTTON =
            new BooleanSetting("hushfacebook_hide_reel_save_button", FALSE);

    /** The direct WhatsApp sidebar button, independent of the share-sheet item. Off by default. */
    public static final BooleanSetting HIDE_REEL_WHATSAPP_BUTTON =
            new BooleanSetting("hushfacebook_hide_reel_whatsapp_button", FALSE);

    /**
     * Like, Comment, Repost (#450) or Share down a reel's right side isn't built, and the buttons
     * above it move down ({@link app.morphe.extension.facebook.reels.ReelDeclutter#hideSidebarButton},
     * #265). Each off by default. A change shows from the next reel.
     */
    public static final BooleanSetting HIDE_REEL_LIKE_BUTTON =
            new BooleanSetting("hushfacebook_hide_reel_like_button", FALSE);
    public static final BooleanSetting HIDE_REEL_COMMENT_BUTTON =
            new BooleanSetting("hushfacebook_hide_reel_comment_button", FALSE);
    public static final BooleanSetting HIDE_REEL_REPOST_BUTTON =
            new BooleanSetting("hushfacebook_hide_reel_repost_button", FALSE);
    public static final BooleanSetting HIDE_REEL_SHARE_BUTTON =
            new BooleanSetting("hushfacebook_hide_reel_share_button", FALSE);

    /**
     * A reel whose comments are turned off still gets the Comment button down its right side, so
     * the comments already there can be read, as its feed post allows
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#showsCommentButton}, #299). Off by
     * default. A change shows from the next reel.
     */
    public static final BooleanSetting SHOW_REEL_COMMENT_BUTTON =
            new BooleanSetting("hushfacebook_show_reel_comment_button", FALSE);

    /**
     * A long video in the Reels viewer gets Like, Comment, Share and Save down its right side, which
     * Facebook leaves off it by presetting its side column to the three dots alone
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#presetButtons}, #525). The first reel
     * opened from Saved also gets its name, caption and buttons from the start, which Facebook holds
     * back until the reel ends on some accounts
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#firstReelOverlay}). Off by default. A
     * change shows from the next video.
     */
    public static final BooleanSetting LONG_VIDEO_BUTTONS =
            new BooleanSetting("hushfacebook_long_video_buttons", FALSE);

    /**
     * The date a reel or full-screen video was posted shows under its author, a line Facebook
     * builds behind a server switch that's off for most accounts
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#showsPostDate}, #296). Off by
     * default. A change shows from the next reel.
     */
    public static final BooleanSetting SHOW_REEL_POST_DATE =
            new BooleanSetting("hushfacebook_show_reel_post_date", FALSE);

    /**
     * Show the post date as: how a reel's post date reads, wherever it shows
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#postDateText}, #357). How long ago by
     * default, which also fills in the older reels Facebook leaves blank while
     * {@link #SHOW_REEL_POST_DATE} is on. A change shows from the next reel.
     */
    public static final EnumSetting<ReelDateStyle> REEL_POST_DATE_STYLE =
            new EnumSetting<>("hushfacebook_reel_post_date_style", ReelDateStyle.AGO);

    /**
     * Post date after the caption: while {@link #SHOW_REEL_POST_DATE} is on, the date shows in the row
     * Facebook draws after a reel's caption instead of on the line under its author, where the song
     * and other labels crowd it ({@link app.morphe.extension.facebook.reels.ReelDeclutter#captionDateShows},
     * #490). Off by default. A change shows from the next reel.
     */
    public static final BooleanSetting REEL_POST_DATE_AFTER_CAPTION =
            new BooleanSetting("hushfacebook_reel_post_date_after_caption", FALSE);

    /**
     * "New for you", the reason Facebook picked a reel, is left off the line under its author
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#slotNewForYou}, #520). Off by
     * default. A change shows from the next reel.
     */
    public static final BooleanSetting HIDE_REEL_NEW_FOR_YOU =
            new BooleanSetting("hushfacebook_hide_reel_new_for_you", FALSE);

    /**
     * The speaker button at the bottom of a reel's right side isn't built
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#showsSoundButton}, #190). Off by
     * default. A change shows from the next reel.
     */
    public static final BooleanSetting HIDE_REEL_SOUND_BUTTON =
            new BooleanSetting("hushfacebook_hide_reel_sound_button", FALSE);

    /**
     * A reel's speaker button sits in the side column right above the three dots, not in the corner
     * under them ({@link app.morphe.extension.facebook.reels.ReelDeclutter#cornerForSide}, #331). Off
     * by default. A change shows from the next reel.
     */
    public static final BooleanSetting REEL_SPEAKER_ABOVE_MENU =
            new BooleanSetting("hushfacebook_reel_speaker_above_menu", FALSE);

    /**
     * The play, skip and speaker buttons over a paused reel or Watch video show without the gray circle
     * behind them ({@link app.morphe.extension.facebook.reels.PausedReelButtons#circleColor}, #665).
     * Off by default. A change shows from the next video.
     */
    public static final BooleanSetting HIDE_VIDEO_BUTTON_CIRCLES =
            new BooleanSetting("hushfacebook_hide_video_button_circles", FALSE);

    /**
     * The rewind and forward buttons beside a paused reel's play button (5 or 10 seconds, as Facebook
     * picks for the video) aren't built, since a double tap on either side skips too
     * ({@link app.morphe.extension.facebook.reels.PausedReelButtons#showsSkipButtons},
     * #665). Off by default. A change shows from the next video.
     */
    public static final BooleanSetting HIDE_VIDEO_SKIP_BUTTONS =
            new BooleanSetting("hushfacebook_hide_video_skip_buttons", FALSE);

    /**
     * A reel's speaker button is built by the video controls, right above the play button, instead of
     * in the corner under the side column ({@link app.morphe.extension.facebook.reels.PausedReelButtons#controlsSpeaker},
     * #665). Hide the speaker button wins over it, and it wins over Move the speaker above the three
     * dots. Off by default. A change shows from the next reel.
     */
    public static final BooleanSetting VIDEO_SPEAKER_ABOVE_PLAY =
            new BooleanSetting("hushfacebook_video_speaker_above_play", FALSE);

    /**
     * The line under a reel naming its sound, "Original audio" or a song, isn't drawn, and the other
     * chips stay ({@link app.morphe.extension.facebook.reels.ReelDeclutter#filterChips}, #200). Off
     * by default. A change shows from the next reel.
     */
    public static final BooleanSetting HIDE_REEL_AUDIO_LINE =
            new BooleanSetting("hushfacebook_hide_reel_audio_line", FALSE);

    /**
     * The "AI content" or "AI info" label Facebook puts on a reel made with AI isn't drawn, beside the
     * sound line, under the caption or in the reel's info rows
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#filterAiLabel}, #574).
     * Off by default. A change shows from the next reel.
     */
    public static final BooleanSetting HIDE_REEL_AI_LABEL =
            new BooleanSetting("hushfacebook_hide_reel_ai_label", FALSE);

    /**
     * The "Show your support" label, Facebook's Stars chip, isn't drawn under the caption of reels and
     * Watch videos ({@link app.morphe.extension.facebook.reels.ReelDeclutter#filterChips} and
     * {@link app.morphe.extension.facebook.reels.ReelDeclutter#filterAiLabel}, #689). Other chips stay.
     * Off by default. A change shows from the next reel.
     */
    public static final BooleanSetting HIDE_REEL_SUPPORT_LABEL =
            new BooleanSetting("hushfacebook_hide_reel_support_label", FALSE);

    /**
     * A reel caption's runs of hashtags aren't drawn: the ones ending it, on lines of their own or two
     * or more in a row. A hashtag that is a word of a sentence stays
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#captionText}, #594). Off by default.
     * A change shows from the next reel.
     */
    public static final BooleanSetting HIDE_REEL_HASHTAGS =
            new BooleanSetting("hushfacebook_hide_reel_hashtags", FALSE);

    /**
     * The "This is taking a while. Try checking your network connection." message a video shows
     * when it's slow to load isn't shown
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#hideSlowConnectionMessage}, #222).
     * The video keeps loading as before. Off by default. A change shows the next time a video stalls.
     */
    public static final BooleanSetting HIDE_SLOW_CONNECTION_MESSAGE =
            new BooleanSetting("hushfacebook_hide_slow_connection_message", FALSE);

    /**
     * The UP NEXT bar under a video opened from the feed, naming the video Facebook lines up after
     * it, gets no video to show: the lookup returns before it queries and what was found is handed
     * out empty ({@link app.morphe.extension.facebook.reels.ReelDeclutter#skipUpNextFetch} and
     * {@link app.morphe.extension.facebook.reels.ReelDeclutter#hideUpNextVideos}, #367), and the
     * player keeps no empty room for it under the seek bar ({@link
     * app.morphe.extension.facebook.reels.ReelDeclutter#skipUpNextRoom}, #375). In the Shorts
     * viewer most feed videos open in, the UP NEXT pill isn't shown ({@link
     * app.morphe.extension.facebook.reels.ReelDeclutter#hideUpNextPill}, #375). Off by default.
     */
    public static final BooleanSetting HIDE_UP_NEXT =
            new BooleanSetting("hushfacebook_hide_up_next", FALSE);

    /**
     * The Fullscreen pill under a wide video in the Reels viewer isn't drawn ({@link
     * app.morphe.extension.facebook.reels.ReelDeclutter#hideFullscreenPill}, #394). Off by default.
     * A change shows as the next video draws.
     */
    public static final BooleanSetting HIDE_REEL_FULLSCREEN_PILL =
            new BooleanSetting("hushfacebook_hide_reel_fullscreen_pill", FALSE);
    /**
     * Leaves the full-screen and picture-in-picture buttons off videos that play in the feed and in
     * search results, a Live that has ended among them (#478). Off by default. A change shows as the
     * next video draws.
     */
    public static final BooleanSetting HIDE_FEED_VIDEO_BUTTONS =
            new BooleanSetting("hushfacebook_hide_feed_video_buttons", FALSE);

    /**
     * The tiles in the feed's Reels row play their reel from the start to its end instead of the
     * short clip Facebook picks, which is often one second played over and over
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#allowsPreviewClip} and
     * {@link app.morphe.extension.facebook.reels.ReelDeclutter#previewClipEnd}, #228). Off by
     * default. A change shows on tiles the row draws after it.
     */
    public static final BooleanSetting PLAY_FEED_REELS_WHOLE =
            new BooleanSetting("hushfacebook_play_feed_reels_whole", FALSE);

    /**
     * A reel posted in the feed plays in a frame of its own shape instead of the wider one Facebook
     * cuts it to ({@link app.morphe.extension.facebook.reels.FeedReelShape}, #581), no taller than
     * the screen has room for. A reel opened from the feed sits evenly between the status bar and
     * the comment box (#688). Off by default. A change shows on reels the feed draws after it.
     */
    public static final BooleanSetting UNCROPPED_FEED_REELS =
            new BooleanSetting("hushfacebook_uncropped_feed_reels", FALSE);

    /**
     * A video tapped in the feed opens in the full-screen player on its own, with no reels to swipe
     * to after it ({@link app.morphe.extension.facebook.reels.FeedVideoAlone}, #161). The player's
     * reels feed is told nothing more came, and the UP NEXT bar gets no video, no room under the seek
     * bar and nothing for its end screen to play next, as with {@link #HIDE_UP_NEXT} (#681). The
     * Reels tab keeps scrolling. Off until it's turned on,
     * since nobody has seen it on a phone yet.
     */
    public static final BooleanSetting FEED_VIDEOS_ALONE =
            new BooleanSetting("hushfacebook_feed_videos_alone", FALSE);

    /**
     * A reel opened from a link in another app or from a chat plays on its own, with no reels to
     * swipe to after it, the way {@link #FEED_VIDEOS_ALONE} keeps a feed video
     * ({@link app.morphe.extension.facebook.reels.FeedVideoAlone}, #421). Off by default. A change
     * shows from the next reel opened.
     */
    public static final BooleanSetting SHARED_REELS_ALONE =
            new BooleanSetting("hushfacebook_shared_reels_alone", FALSE);

    /**
     * Opening a reel someone who isn't your friend shared no longer brings up the "[Name] shared this
     * reel. Add him as a friend" sheet over it
     * ({@link app.morphe.extension.facebook.reels.ReelDeclutter#hideSharedReelFriendSheet}, #486).
     * Off by default. A change shows from the next shared reel.
     */
    public static final BooleanSetting HIDE_SHARED_REEL_FRIEND_SHEET =
            new BooleanSetting("hushfacebook_hide_shared_reel_friend_sheet", FALSE);

    /**
     * Watch again at the end of a feed video plays it again where it is instead of opening it in
     * the Reels viewer ({@link app.morphe.extension.facebook.reels.WatchAgain}, #403). Off by
     * default. A change shows on the next tap.
     */
    public static final BooleanSetting WATCH_AGAIN_IN_PLACE =
            new BooleanSetting("hushfacebook_watch_again_in_place", FALSE);

    /**
     * A video tapped in Saved plays in the video player instead of the Reels viewer, whose next
     * swipe is a suggested reel ({@link app.morphe.extension.facebook.reels.SavedVideos}, #404).
     * Off by default. A change shows on the next tap.
     */
    public static final BooleanSetting SAVED_VIDEOS_IN_PLAYER =
            new BooleanSetting("hushfacebook_saved_videos_in_player", FALSE);

    /** Show collections alphabetically in the sheet for saving a post or reel (#715). */
    public static final BooleanSetting SAVED_COLLECTIONS_AZ =
            new BooleanSetting("hushfacebook_saved_collections_az", FALSE);

    /**
     * A reel opened from Saved goes on to the next one in Saved when it ends or is swiped up, and back
     * to the one before when swiped down, instead of a suggested reel ({@link
     * app.morphe.extension.facebook.reels.SavedChain}, #404). Off by default. A change shows on the
     * next video opened from Saved.
     */
    public static final BooleanSetting SAVED_VIDEOS_IN_ORDER =
            new BooleanSetting("hushfacebook_saved_videos_in_order", FALSE);

    /**
     * With {@link #SAVED_VIDEOS_IN_ORDER} on, a saved video that ends stays where Facebook leaves it
     * and only a swipe moves on (#404). Off by default. Asked as each video ends.
     */
    public static final BooleanSetting SAVED_VIDEOS_STAY_ON_END =
            new BooleanSetting("hushfacebook_saved_videos_stay_on_end", FALSE, Setting.parent(SAVED_VIDEOS_IN_ORDER));

    /**
     * A saved post the row reaches stays open instead of being skipped, and a swipe up past its end
     * plays the next saved item, a swipe down past its top the one before
     * ({@link app.morphe.extension.facebook.reels.SavedChain}, #404). Off by default. A change shows
     * on the next post the row reaches.
     */
    public static final BooleanSetting SAVED_POSTS_IN_ROW =
            new BooleanSetting("hushfacebook_saved_posts_in_row", FALSE, Setting.parent(SAVED_VIDEOS_IN_ORDER));

    /**
     * With Show saved posts in the row on, an up or down swipe on a saved post slides it off to the
     * next saved item, or the one before, even while the post could still scroll that way (#721: the
     * reporter wanted to slide between saved posts rather than scroll through them). Off by default,
     * which leaves a long post's own scrolling first. Asked as each swipe starts.
     */
    public static final BooleanSetting SAVED_POSTS_SLIDE =
            new BooleanSetting("hushfacebook_saved_posts_slide", FALSE, Setting.parent(SAVED_POSTS_IN_ROW));

    /**
     * A reel opened from a Reels row in the feed goes on to the next tile in that row when it ends or
     * is swiped up, and back to the one before when swiped down, instead of a suggested reel ({@link
     * app.morphe.extension.facebook.reels.SavedChain}, #599). Off by default. A change shows on the
     * next reel opened from a row.
     */
    public static final BooleanSetting FEED_REELS_ROW_IN_ORDER =
            new BooleanSetting("hushfacebook_feed_reels_row_in_order", FALSE);

    /**
     * Reels and videos go on to the next one without Facebook holding it back to ask "Are you still
     * watching?" ({@link app.morphe.extension.facebook.reels.StillWatching}, #427). Off by default.
     * Asked before each next video, so a change shows from the next one.
     */
    public static final BooleanSetting SKIP_STILL_WATCHING =
            new BooleanSetting("hushfacebook_skip_still_watching", FALSE);

    /**
     * A reel or full-screen video that Facebook would fit between black bars fills the screen
     * instead, with a little cut off its edges ({@link app.morphe.extension.facebook.reels.ReelFill},
     * #453, #466), and a pinch on a reel shows it whole or fills it again
     * ({@link app.morphe.extension.facebook.reels.ReelFitPinch}). Off by default. Asked each time a
     * player view is sized, so a change shows on the next reel.
     */
    public static final BooleanSetting FILL_REELS =
            new BooleanSetting("hushfacebook_fill_reels", FALSE);

    /**
     * Fill every reel: while {@link #FILL_REELS} is on, a reel fills the screen however much of its
     * picture that cuts off, not only up to {@link app.morphe.extension.facebook.reels.ReelFill#MOST_CUT},
     * for foldables and tablets where most reels would keep their bars (#571). A reel that comes out
     * taller than the screen sits in the middle (#654). Off by default. Asked each time a player view
     * is sized, so a change shows on the next reel.
     */
    public static final BooleanSetting FILL_EVERY_REEL =
            new BooleanSetting("hushfacebook_fill_every_reel", FALSE);

    /**
     * Ambient mode (#799): the bars around a reel or full-screen video that doesn't fill the screen
     * show a soft, dimmed copy of its picture instead of black. Off by default. Read on each of
     * {@link app.morphe.extension.facebook.reels.ReelAmbient}'s looks, so a change shows within moments.
     */
    public static final BooleanSetting REEL_AMBIENT =
            new BooleanSetting("hushfacebook_reel_ambient", FALSE);

    /** Hide a reel's buttons and caption with a pinch, unless the pinch already zooms or fits it (#177). */
    public static final BooleanSetting PINCH_HIDE_REEL_DETAILS =
            new BooleanSetting("hushfacebook_pinch_hide_reel_details", FALSE);

    /**
     * The batches of watched reels the Reels viewer sends as FbShortsSeenStateMutation: only their
     * ids, the record Facebook ranks the Reels feed with, which nobody else sees. Held back, reels
     * already watched may come back in the feed.
     */
    public static final BooleanSetting DONT_SEND_REEL_WATCH_HISTORY =
            new BooleanSetting("hushfacebook_dont_send_reel_watch_history", FALSE);

    /**
     * Live videos left out of the message Facebook sends every 15 seconds to count who's watching
     * ({@link app.morphe.extension.facebook.media.LiveViewerCount}, #722). Starts off. Read each
     * time the message is put together, so a change counts from the next one. The answer carries
     * the viewer count, so a live watched with this on may show none.
     */
    public static final BooleanSetting WATCH_LIVES_UNCOUNTED =
            new BooleanSetting("hushfacebook_watch_lives_uncounted", FALSE);

    /**
     * The Reels tab's next reel, picked from what Facebook has loaded ({@link
     * app.morphe.extension.facebook.reels.NewestReels}): the newest posted first instead of
     * Facebook's ranking, or what {@link #REELS_ORDER} picks. Starts off. Reels already placed stay
     * where they are.
     */
    public static final BooleanSetting NEWEST_REELS_FIRST =
            new BooleanSetting("hushfacebook_newest_reels_first", FALSE);

    /**
     * What {@link #NEWEST_REELS_FIRST} sorts the loaded reels by: newest posted until someone picks
     * Most liked (#134), so the switch keeps doing what it did. It isn't a switch, and
     * a paused Facebook keeps its own ranking.
     */
    public static final EnumSetting<ReelsOrder> REELS_ORDER =
            new EnumSetting<>("hushfacebook_reels_order", ReelsOrder.NEWEST);

    /**
     * Groups open in the order {@link #GROUP_ORDER} picks, for a group where Facebook remembers no
     * order picked in its own sort menu ({@link app.morphe.extension.facebook.feed.DefaultGroupOrder},
     * D#763). Starts off.
     */
    public static final BooleanSetting DEFAULT_GROUP_ORDER =
            new BooleanSetting("hushfacebook_default_group_order", FALSE);

    /**
     * The order {@link #DEFAULT_GROUP_ORDER} opens groups in: Facebook's own until someone picks
     * one, so the switch alone changes nothing. It isn't a switch, and a paused Facebook keeps its
     * own order.
     */
    public static final EnumSetting<GroupOrder> GROUP_ORDER =
            new EnumSetting<>("hushfacebook_group_order", GroupOrder.FACEBOOK);

    /**
     * A profile's Reels tab lists its most viewed reels first
     * ({@link app.morphe.extension.facebook.reels.ProfileReelsSort}, #232), by the play count
     * Facebook reads for each tile. Off is Facebook's own order, newest first. Starts off. A
     * profile opened after the change picks it up.
     */
    public static final BooleanSetting PROFILE_REELS_MOST_VIEWED =
            new BooleanSetting("hushfacebook_profile_reels_most_viewed", FALSE);

    /**
     * A profile's Reels tab shows Facebook's own sort buttons, Latest, Most popular and Oldest
     * ({@link app.morphe.extension.facebook.reels.ProfileReelsButtons}, #232). The app has them but
     * shows them only where a server setting says so. A tap asks Facebook for all of the profile's
     * reels in that order. Starts off. A profile opened after the change picks it up.
     */
    public static final BooleanSetting PROFILE_REELS_SORT_BUTTONS =
            new BooleanSetting("hushfacebook_profile_reels_sort_buttons", FALSE);

    /**
     * Facebook's own analytics uploads ({@link app.morphe.extension.facebook.misc.AnalyticsUploads}):
     * the XAnalytics event uploader and the Papaya on-device learning jobs. Starts off.
     * The uploader is resumed as Facebook starts, so a change shows fully after a restart.
     */
    public static final BooleanSetting HOLD_ANALYTICS_UPLOADS =
            new BooleanSetting("hushfacebook_hold_analytics_uploads", FALSE, true);

    /**
     * Facebook's camera roll cloud processing and its media count reports
     * ({@link app.morphe.extension.facebook.misc.CameraRollProcessing}). Starts off. Facebook
     * cancels the work it scheduled the next time it checks, which a restart brings about.
     */
    public static final BooleanSetting HOLD_CAMERA_ROLL_PROCESSING =
            new BooleanSetting("hushfacebook_hold_camera_roll_processing", FALSE, true);

    /**
     * Facebook's always-on motion listeners, shake to report's and the device-signal collector's
     * ({@link app.morphe.extension.facebook.misc.MotionSensors}, #660). Starts off. Facebook
     * registers them as it starts, so a change shows after a restart.
     */
    public static final BooleanSetting HOLD_MOTION_SENSORS =
            new BooleanSetting("hushfacebook_hold_motion_sensors", FALSE, true);

    /**
     * Photos go up without their location, date, camera and other hidden details
     * ({@link app.morphe.extension.facebook.misc.PhotoMetadata}, #807). Starts off. Read as each
     * upload starts, so a change counts from the next photo.
     */
    public static final BooleanSetting REMOVE_PHOTO_METADATA =
            new BooleanSetting("hushfacebook_remove_photo_metadata", FALSE);

    /**
     * Screenshots of the screens Facebook marks secure ({@link app.morphe.extension.facebook.misc.Screenshots}).
     * Starts off. A screen takes it when it's next opened.
     */
    public static final BooleanSetting ALLOW_SCREENSHOTS =
            new BooleanSetting("hushfacebook_allow_screenshots", FALSE);

    /**
     * Facebook's haptics on its own taps and gestures ({@link app.morphe.extension.facebook.misc.Haptics}).
     * Starts off.
     */
    public static final BooleanSetting TURN_OFF_HAPTICS =
            new BooleanSetting("hushfacebook_turn_off_haptics", FALSE);

    /**
     * The Data mode banner Facebook Flex carriers show under the top bar, with its offer to buy
     * mobile data ({@link app.morphe.extension.facebook.misc.CarrierBanners}, #70). Starts off.
     */
    public static final BooleanSetting HIDE_DATA_MODE_BANNER =
            new BooleanSetting("hushfacebook_hide_data_mode_banner", FALSE);

    /**
     * The purple Free mode banner of Facebook Flex carriers, which is also the way back to Data
     * mode ({@link app.morphe.extension.facebook.misc.CarrierBanners}, #70). Starts off.
     */
    public static final BooleanSetting HIDE_FREE_MODE_BANNER =
            new BooleanSetting("hushfacebook_hide_free_mode_banner", FALSE);

    /**
     * Facebook's screens and tabs show without the slide or fade between them
     * ({@link app.morphe.extension.facebook.misc.ScreenTransitions}). Starts off.
     */
    public static final BooleanSetting TURN_OFF_SCREEN_TRANSITIONS =
            new BooleanSetting("hushfacebook_turn_off_screen_transitions", FALSE);

    /** Leave a plain black background around full-screen photos (#721). */
    public static final BooleanSetting BLACK_AROUND_PHOTOS =
            new BooleanSetting("hushfacebook_black_around_photos", FALSE);

    /**
     * Facebook's screenshot and screen recording detection
     * ({@link app.morphe.extension.facebook.misc.ScreenshotDetection}). Starts off.
     */
    public static final BooleanSetting BLOCK_SCREENSHOT_DETECTION =
            new BooleanSetting("hushfacebook_block_screenshot_detection", FALSE);

    /**
     * Facebook's location page, "To use Location Services, allow Facebook to access your location",
     * a promotion shown after sign-in, fails its check and doesn't show
     * ({@link app.morphe.extension.facebook.misc.LocationPrompts}, #498). Starts on, as the report asked.
     */
    public static final BooleanSetting SKIP_LOCATION_PROMPTS =
            new BooleanSetting("hushfacebook_skip_location_prompts", TRUE);

    /**
     * Others see that you're typing, in a chat that opens inside Facebook and in a comment box
     * ({@link app.morphe.extension.facebook.chats.TypingIndicator}). Both start off.
     */
    public static final BooleanSetting HIDE_CHAT_TYPING =
            new BooleanSetting("hushfacebook_hide_chat_typing", FALSE);

    public static final BooleanSetting HIDE_COMMENT_TYPING =
            new BooleanSetting("hushfacebook_hide_comment_typing", FALSE);

    /**
     * The sender sees that you've read a chat that opens inside Facebook
     * ({@link app.morphe.extension.facebook.chats.ReadReceipts}). Starts off.
     */
    public static final BooleanSetting HIDE_READ_RECEIPTS =
            new BooleanSetting("hushfacebook_hide_read_receipts", FALSE);

    /**
     * Your friends stop seeing you as active while you still see who's active
     * ({@link app.morphe.extension.facebook.chats.AppearOffline}, #452). Starts off.
     */
    public static final BooleanSetting APPEAR_OFFLINE =
            new BooleanSetting("hushfacebook_appear_offline", FALSE);

    /**
     * Photos and videos sent from a chat that opens inside Facebook go out as the originals
     * ({@link app.morphe.extension.facebook.chats.OriginalChatMedia}). Starts off.
     */
    public static final BooleanSetting ORIGINAL_CHAT_MEDIA =
            new BooleanSetting("hushfacebook_original_chat_media", FALSE);

    /**
     * A double tap on a reel, a video or a photo on Home left without Facebook's like: no heart, no
     * like sent. A single tap and the Like button do what they always did. Starts off.
     */
    public static final BooleanSetting TURN_OFF_DOUBLE_TAP_LIKE =
            new BooleanSetting("hushfacebook_turn_off_double_tap_like", FALSE);

    /**
     * A tap on Like under a post on Home asks "Like or unlike this post?" first, and only Continue
     * likes or unlikes it ({@link app.morphe.extension.facebook.feed.AskBeforeLike}, #437). Starts
     * off. Read on each tap.
     */
    public static final BooleanSetting ASK_BEFORE_LIKING_POSTS =
            new BooleanSetting("hushfacebook_ask_before_liking_posts", FALSE);

    /**
     * The same question before the Like beside a reel ({@link
     * app.morphe.extension.facebook.feed.AskBeforeLike}, #437). Starts off. Read on each tap.
     */
    public static final BooleanSetting ASK_BEFORE_LIKING_REELS =
            new BooleanSetting("hushfacebook_ask_before_liking_reels", FALSE);

    /**
     * The same question before the Like under a comment ({@link
     * app.morphe.extension.facebook.feed.AskBeforeLike}, #443). Starts off. Read on each tap.
     */
    public static final BooleanSetting ASK_BEFORE_LIKING_COMMENTS =
            new BooleanSetting("hushfacebook_ask_before_liking_comments", FALSE);

    /**
     * A tap on Follow in a post on Home, the link beside the poster's name or the attachment's
     * Follow button, asks "Follow or unfollow this account?" first, and only Continue goes ahead
     * ({@link app.morphe.extension.facebook.feed.AskBeforeLike}, #477). Starts off. Read on each tap.
     */
    public static final BooleanSetting ASK_BEFORE_FOLLOWING_POSTS =
            new BooleanSetting("hushfacebook_ask_before_following_posts", FALSE);

    /**
     * The same question before the Follow on a reel's author row, collaborator reels included
     * ({@link app.morphe.extension.facebook.feed.AskBeforeLike}, #477). Starts off. Read on each tap.
     */
    public static final BooleanSetting ASK_BEFORE_FOLLOWING_REELS =
            new BooleanSetting("hushfacebook_ask_before_following_reels", FALSE);

    /**
     * A tap on Add friend, Follow or a Page's Like at the top of a profile or Page asks first, and only
     * Continue goes ahead ({@link app.morphe.extension.facebook.feed.AskBeforeLike}, #564). Friends,
     * Requested, Respond and every other button there go through untouched. Starts off. Read on each tap.
     */
    public static final BooleanSetting ASK_BEFORE_FOLLOWING_PROFILES =
            new BooleanSetting("hushfacebook_ask_before_following_profiles", FALSE);

    /**
     * A tap on a reaction at the bottom of a story asks "React to this story?" first, with the story
     * paused while it's up, and only Continue sends the reaction
     * ({@link app.morphe.extension.facebook.feed.AskBeforeLike}, #502). Starts off. Read on each tap.
     */
    public static final BooleanSetting ASK_BEFORE_REACTING_TO_STORIES =
            new BooleanSetting("hushfacebook_ask_before_reacting_to_stories", FALSE);

    /**
     * Facebook's own double-tap skip on reels and videos, which a server test keeps off for most
     * accounts: a double tap on the left or right edge skips back or forward 10 seconds, or 5 on a
     * video under 30 seconds ({@link app.morphe.extension.facebook.reels.DoubleTapSkip}, #225).
     * Starts off. Read as each player is set up and on each double tap.
     */
    public static final BooleanSetting DOUBLE_TAP_SKIP =
            new BooleanSetting("hushfacebook_double_tap_skip", FALSE);

    /**
     * Keeps the "+5s" or "-10s" Facebook shows over a reel or video on a double-tap skip hidden,
     * while the skip itself still happens (#476). Works whether {@link #DOUBLE_TAP_SKIP} or
     * Facebook turned the skip on. Starts off. Read on each skip.
     */
    public static final BooleanSetting HIDE_SKIP_SECONDS =
            new BooleanSetting("hushfacebook_hide_skip_seconds", FALSE);

    /**
     * A tap on a playing reel shows its controls and lets it play on, Facebook's own answer to a
     * tap that it ships off, with the controls kept up three seconds in place of one
     * ({@link app.morphe.extension.facebook.reels.TapShowsControls}, #225). The button in the middle
     * still pauses. Starts off. Read on each tap.
     */
    public static final BooleanSetting TAP_SHOWS_CONTROLS =
            new BooleanSetting("hushfacebook_tap_shows_controls", FALSE);

    /**
     * A double tap on a reel opens its comments, on the sheet the Comment button opens, in place of
     * liking it ({@link app.morphe.extension.facebook.reels.ReelGestures}, #179). Turn off double
     * tap to like stays the stronger switch: with it on, the double tap does nothing, as before.
     * Starts off.
     */
    public static final BooleanSetting DOUBLE_TAP_OPENS_COMMENTS =
            new BooleanSetting("hushfacebook_double_tap_opens_comments", FALSE);

    /**
     * A long press on a reel opens its comments in place of Facebook's hold behavior, the long-press
     * menu or Hold a reel for 2x ({@link app.morphe.extension.facebook.reels.ReelGestures}, #179).
     * Starts off.
     */
    public static final BooleanSetting LONG_PRESS_OPENS_COMMENTS =
            new BooleanSetting("hushfacebook_long_press_opens_comments", FALSE);

    /**
     * A double tap on a feed post's photo or video opens its comments, as a tap on Comment does
     * ({@link app.morphe.extension.facebook.reels.PostDoubleTap}, #721). A single tap still does what
     * it did, a moment later. Off by default.
     */
    public static final BooleanSetting DOUBLE_TAP_FEED_COMMENTS =
            new BooleanSetting("hushfacebook_double_tap_feed_comments", FALSE);

    /**
     * A long press on a feed post's text, which Facebook answers by copying all of it, also opens
     * that text in a box where a part can be selected and copied
     * ({@link app.morphe.extension.facebook.reels.PostTextSelect}, #294). Starts off.
     */
    public static final BooleanSetting SELECT_POST_TEXT =
            new BooleanSetting("hushfacebook_select_post_text", FALSE);

    /**
     * A hold on text that takes no tap and no hold, such as a profile's intro, opens that text in the
     * select box ({@link app.morphe.extension.facebook.reels.HeldText}, #715). Starts off.
     */
    public static final BooleanSetting SELECT_HELD_TEXT =
            new BooleanSetting("hushfacebook_select_held_text", FALSE);

    /**
     * A hold on a feed post's photo, or anywhere above its buttons that isn't a video, does what a
     * hold on its Like button does: opens the reaction tray, or gives {@link #HOLD_REACTION} straight
     * away ({@link app.morphe.extension.facebook.reels.ReactionHold}, #454). Wins over
     * {@link #LONG_PRESS_OPENS_COMMENTS} on a feed post. Starts off. Split with
     * {@link #HOLD_VIDEO_TO_REACT} from the old Hold a post to react, whose stored value both take
     * over once ({@link HoldReactSetting}).
     */
    public static final BooleanSetting HOLD_PHOTO_TO_REACT =
            new HoldReactSetting(HoldReactSetting.PHOTO_KEY);

    /**
     * The same for a hold on a feed post's video. Hold a feed video for 2x asks first, so with that on
     * too a hold on a video plays it fast instead. Starts off.
     */
    public static final BooleanSetting HOLD_VIDEO_TO_REACT =
            new HoldReactSetting(HoldReactSetting.VIDEO_KEY);

    /**
     * What {@link #HOLD_PHOTO_TO_REACT} and {@link #HOLD_VIDEO_TO_REACT} give: the reaction tray to
     * pick from, by default, or one reaction (#454).
     */
    public static final EnumSetting<HoldReaction> HOLD_REACTION =
            new EnumSetting<>("hushfacebook_hold_reaction", HoldReaction.PICK);

    /**
     * A speed picked in a reel's menu stays for the next reels where it was picked, ads and live
     * videos aside, until another is picked, and is saved so a restart keeps it
     * ({@link app.morphe.extension.facebook.media.ReelSpeed}). Normal speed forgets it.
     * Off or paused, each reel starts at the speed Facebook starts it at.
     */
    public static final BooleanSetting KEEP_REEL_SPEED =
            new BooleanSetting("hushfacebook_keep_reel_speed", TRUE);

    /**
     * A speed picked in a feed or Watch video's gear menu stays for the next videos that aren't
     * reels, ads or live, until another is picked, and is saved so a restart keeps it. Reels keep
     * their own speed by {@link #KEEP_REEL_SPEED}. It rides on Keep the reel speed's hooks
     * ({@link app.morphe.extension.facebook.media.ReelSpeed}). Normal speed forgets it. Off or
     * paused, each video starts at the speed Facebook starts it at.
     */
    public static final BooleanSetting KEEP_VIDEO_SPEED =
            new BooleanSetting("hushfacebook_keep_video_speed", FALSE);

    /**
     * The Reels menu's two speed pickers also offer 0.1x and 0.25x, slower than Facebook's 0.5x
     * (#95). It rides on Keep the reel speed's patch
     * ({@link app.morphe.extension.facebook.media.ReelSpeed#speedChoices}). Off by default until
     * it's seen on a phone. Off or paused, the pickers offer Facebook's speeds.
     */
    public static final BooleanSetting SLOWER_REEL_SPEEDS =
            new BooleanSetting("hushfacebook_slower_reel_speeds", FALSE);

    /**
     * The Reels menu's two speed pickers and the gear menu's speed sheet also offer 2.5x and 3x,
     * faster than the 2x Facebook stops at (#430). It rides on Keep the reel speed's patch like
     * {@link #SLOWER_REEL_SPEEDS}. Starts off. Off or paused, the pickers offer Facebook's speeds.
     */
    public static final BooleanSetting FASTER_REEL_SPEEDS =
            new BooleanSetting("hushfacebook_faster_reel_speeds", FALSE);

    /**
     * A feed or Watch video's 3-dot menu gets Playback speed, which offers 0.5x to 3x for that
     * video, a live one too (#429). It rides on Keep the reel speed's patch for the player and on
     * Download any video's for the menu ({@link app.morphe.extension.facebook.media.ReelSpeed}).
     * Starts off. Off or paused, the menu is Facebook's.
     */
    public static final BooleanSetting POST_MENU_SPEED =
            new BooleanSetting("hushfacebook_post_menu_speed", FALSE);

    /**
     * The post menu's Playback speed row sits on the menu's first page, with Save and Report, in
     * place of under More options (#473). It rides on the post menu sheet's hook, which Keep the reel
     * speed brings. Off, paused, or a build where the sheet moved, and the row stays under More
     * options.
     */
    public static final BooleanSetting POST_MENU_SPEED_ON_TOP =
            new BooleanSetting("hushfacebook_post_menu_speed_on_top", TRUE, Setting.parent(POST_MENU_SPEED));

    /**
     * The gear menu offers Playback speed on a full-screen video that isn't live, a finished live
     * video among them, where Facebook's full-screen player leaves it out behind a server flag
     * (#238). It rides on Keep the reel speed's patch
     * ({@link app.morphe.extension.facebook.media.ReplaySpeed}). Ads and videos that are still
     * live keep Facebook's menu, and so does everything while it's off or paused.
     */
    public static final BooleanSetting SPEED_ON_REPLAYS =
            new BooleanSetting("hushfacebook_speed_on_replays", TRUE);

    /**
     * A reel you hold plays at double speed until you let go, through the speed-up Facebook's Reels
     * controls already have, in place of Facebook's long-press menu
     * ({@link app.morphe.extension.facebook.reels.ReelHold}). Starts off. Off or paused, a long press
     * opens Facebook's menu.
     */
    public static final BooleanSetting HOLD_REEL_FOR_2X =
            new BooleanSetting("hushfacebook_hold_reel_for_2x", FALSE);

    /**
     * With {@link #HOLD_REEL_FOR_2X} on, only a hold on a reel's right third speeds it up, measured
     * against the reel's width where the finger landed. A hold anywhere else gets Facebook's own
     * answer, its long-press menu on most accounts. Off by default.
     */
    public static final BooleanSetting HOLD_REEL_RIGHT_EDGE =
            new BooleanSetting("hushfacebook_hold_reel_right_edge", FALSE);

    /**
     * With {@link #HOLD_REEL_FOR_2X} on, a pull down while a reel is held and the lift after it keep
     * the reel at 2x until the next touch, which puts its speed back (D#712). A reel change, the reel
     * leaving the screen or the window losing its focus end the lock too
     * ({@link app.morphe.extension.facebook.reels.ReelHold}). Facebook's own pull down lock is a
     * server test most accounts aren't in. Starts off.
     */
    public static final BooleanSetting HOLD_REEL_LOCK =
            new BooleanSetting("hushfacebook_hold_reel_lock", FALSE);

    /**
     * A video playing in a feed, Home's or Watch's, plays at double speed while you hold it and goes
     * back to its speed when you let go ({@link app.morphe.extension.facebook.reels.FeedVideoHold}).
     * Works without {@link #HOLD_REEL_FOR_2X}. Starts off. Off or paused, a hold on a feed video is
     * Facebook's.
     */
    public static final BooleanSetting HOLD_FEED_VIDEO_FOR_2X =
            new BooleanSetting("hushfacebook_hold_feed_video_for_2x", FALSE);

    /**
     * A video story plays at double speed while you hold the right third of the story viewer, and
     * goes back to its speed when you let go; a pull down before the lift keeps it at 2x until a tap
     * on the story (#700). A tap still changes stories and a hold anywhere else still pauses, as
     * Facebook does. Same hold as {@link #HOLD_FEED_VIDEO_FOR_2X}
     * ({@link app.morphe.extension.facebook.reels.FeedVideoHold}), and works without it. Starts off.
     * Off or paused, a hold on a story is Facebook's.
     */
    public static final BooleanSetting HOLD_STORY_FOR_2X =
            new BooleanSetting("hushfacebook_hold_story_for_2x", FALSE);

    /**
     * The 2x pill a held video shows stays the plain 2x pill, without Facebook's "Pull down to lock
     * 2x speed" hint and its unlock and first-time versions
     * ({@link app.morphe.extension.facebook.reels.LockHint}). Pulling down still locks 2x. Works
     * without {@link #HOLD_REEL_FOR_2X}. Starts off.
     */
    public static final BooleanSetting HIDE_2X_LOCK_HINT =
            new BooleanSetting("hushfacebook_hide_2x_lock_hint", FALSE);

    /**
     * Holding a video for 2x draws no pill at all: no speed, no "Release to lock" and no "Locked at 2x
     * speed" (#289). Feed videos skip Facebook's "2x speed" tip, and on accounts with Facebook's own
     * feed video hold, the "2x speed" chip that hold draws (#343). The hold and its lock work as
     * before. Works without {@link #HOLD_REEL_FOR_2X}. Starts off.
     */
    public static final BooleanSetting HIDE_2X_POPUPS =
            new BooleanSetting("hushfacebook_hide_2x_popups", FALSE);

    /**
     * Comment sheets ask for the order in {@link #COMMENT_ORDER} where Facebook's servers would
     * choose one, and an order picked in a post's comments stays for that post until Facebook
     * restarts ({@link app.morphe.extension.facebook.comments.DefaultCommentOrder}). A request that
     * names its own order, and a link to one comment, keep Facebook's. With the order left as
     * Facebook's, the switch changes nothing.
     */
    public static final BooleanSetting DEFAULT_COMMENT_ORDER =
            new BooleanSetting("hushfacebook_default_comment_order", FALSE);

    /**
     * A post's three-dot menu gets Comment order, a list of Most relevant, Newest and Oldest, and
     * the one picked there is what that post's comments ask for until Facebook restarts (#794),
     * whether {@link #DEFAULT_COMMENT_ORDER} is on or not. It's for accounts whose comments come
     * with no order label at the top: Facebook draws one only when its answer offers more than one
     * order. Off by default.
     */
    public static final BooleanSetting COMMENT_ORDER_IN_POST_MENU =
            new BooleanSetting("hushfacebook_comment_order_in_post_menu", FALSE);

    /**
     * Comment sheets open without Meta AI's summary of the comments at the top, and posts come
     * without the summary Facebook adds under their buttons
     * ({@link app.morphe.extension.facebook.comments.MetaAiSummaries}). Off by default. A change
     * shows on the next comment sheet or post drawn.
     */
    public static final BooleanSetting HIDE_META_AI_SUMMARIES =
            new BooleanSetting("hushfacebook_hide_meta_ai_summaries", FALSE);

    /**
     * A long press on Like doesn't open the reaction picker, so a tap that likes is all Like does
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}). Off by default. A change
     * shows on the next long press.
     */
    public static final BooleanSetting LIKE_ONLY =
            new BooleanSetting("hushfacebook_like_only", FALSE);

    /**
     * Comments are for reading (#694): one switch that does what Hide Like, Hide Reply and Hide
     * dislike on comments, Hide the comment box and Hide reactions and Hide Reply on a held comment
     * do, whichever of those is off ({@link app.morphe.extension.facebook.comments.CommentSheetOptions#hides}).
     * Copy on a held comment stays. Off by default. A change shows on the next comments drawn.
     */
    public static final BooleanSetting VIEW_ONLY_COMMENTS =
            new BooleanSetting("hushfacebook_view_only_comments", FALSE);

    /**
     * A hold whose finger stopped the feed mid-scroll, or dragged it, opens no reactions: neither
     * Facebook's long press on Like nor Hold a feed photo or video to react
     * ({@link app.morphe.extension.facebook.reels.StoppedListHold}, #657). Off by default. A change
     * shows on the next hold.
     */
    public static final BooleanSetting SKIP_HOLD_THAT_STOPS_SCROLL =
            new BooleanSetting("hushfacebook_skip_hold_that_stops_scroll", FALSE);

    /**
     * The comment box comes without its GIF and sticker buttons
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}). Typing, photos and
     * posting stay. Off by default. A change shows on the next comment box drawn.
     */
    public static final BooleanSetting HIDE_COMMENT_GIF_STICKER_BUTTONS =
            new BooleanSetting("hushfacebook_hide_comment_gif_sticker_buttons", FALSE);

    /**
     * The comment box's sticker button opens a grid of plain emoji over the stickers, and a tap
     * types one into the comment without sending anything (#624,
     * {@link app.morphe.extension.facebook.comments.CommentSheetOptions}). Off by default. Read as
     * the drawer's stickers' page is made.
     */
    public static final BooleanSetting PLAIN_COMMENT_EMOJI =
            new BooleanSetting("hushfacebook_plain_comment_emoji", FALSE);

    /**
     * The comment box comes without its sticker and avatar buttons, and the drawer its GIF button
     * opens comes without the stickers' page, so no sticker posts on a stray tap (#624,
     * {@link app.morphe.extension.facebook.comments.CommentSheetOptions}). With
     * {@link #PLAIN_COMMENT_EMOJI} on, the sticker button and page stay for the emoji. Off by
     * default. Read as each comment box and drawer is drawn.
     */
    public static final BooleanSetting HIDE_COMMENT_STICKERS =
            new BooleanSetting("hushfacebook_hide_comment_stickers", FALSE);

    /**
     * The comment box comes without the row of emoji over it (#290,
     * {@link app.morphe.extension.facebook.comments.CommentSheetOptions}). Typing and the box's
     * buttons stay. Off by default. A change shows on the next comment box drawn.
     */
    public static final BooleanSetting HIDE_COMMENT_EMOJI_ROW =
            new BooleanSetting("hushfacebook_hide_comment_emoji_row", FALSE);

    /**
     * Holding a comment shows it without the row of reactions above it (#607,
     * {@link app.morphe.extension.facebook.comments.HeldComment}). Off by default. A change shows
     * on the next comment held, as do the six switches after it.
     */
    public static final BooleanSetting HIDE_HELD_COMMENT_REACTIONS =
            new BooleanSetting("hushfacebook_hide_held_comment_reactions", FALSE);

    /** Holding a comment no longer offers Reply (#607). Off by default. */
    public static final BooleanSetting HIDE_HELD_COMMENT_REPLY =
            new BooleanSetting("hushfacebook_hide_held_comment_reply", FALSE);

    /** Holding a comment no longer offers Copy (#607). Off by default. */
    public static final BooleanSetting HIDE_HELD_COMMENT_COPY =
            new BooleanSetting("hushfacebook_hide_held_comment_copy", FALSE);

    /** Holding a comment no longer offers Report comment or Report to group admins (#607). Off by default. */
    public static final BooleanSetting HIDE_HELD_COMMENT_REPORT =
            new BooleanSetting("hushfacebook_hide_held_comment_report", FALSE);

    /** Holding a comment no longer offers Hide comment (#607). Off by default. */
    public static final BooleanSetting HIDE_HELD_COMMENT_HIDE =
            new BooleanSetting("hushfacebook_hide_held_comment_hide", FALSE);

    /** Holding a comment no longer offers Share comment or sharing it to a group (#607). Off by default. */
    public static final BooleanSetting HIDE_HELD_COMMENT_SHARE =
            new BooleanSetting("hushfacebook_hide_held_comment_share", FALSE);

    /** Holding an edited comment no longer offers View edit history (#607). Off by default. */
    public static final BooleanSetting HIDE_HELD_COMMENT_EDIT_HISTORY =
            new BooleanSetting("hushfacebook_hide_held_comment_edit_history", FALSE);

    /**
     * Comments open with the keyboard closed, even where Facebook would open it for the first
     * comment (#594, {@link app.morphe.extension.facebook.comments.CommentSheetOptions#keyboardOnFirstLoad}).
     * A tap on the comment box still opens it. Off by default. A change shows the next time comments open.
     */
    public static final BooleanSetting KEEP_COMMENT_KEYBOARD_CLOSED =
            new BooleanSetting("hushfacebook_keep_comment_keyboard_closed", FALSE);

    /**
     * A tap on a feed post's text no longer opens its comments (#594,
     * {@link app.morphe.extension.facebook.comments.CommentSheetOptions#keepsCommentsClosed}). The
     * Comment button still does. Off by default. A change shows on the next tap.
     */
    public static final BooleanSetting KEEP_COMMENTS_CLOSED_ON_TEXT_TAP =
            new BooleanSetting("hushfacebook_keep_comments_closed_on_text_tap", FALSE);

    /**
     * The comment box comes without the thin line along its top (#344,
     * {@link app.morphe.extension.facebook.comments.CommentSheetOptions}). Off by default. A
     * change shows on the next comment box built.
     */
    public static final BooleanSetting HIDE_COMMENT_BOX_LINE =
            new BooleanSetting("hushfacebook_hide_comment_box_line", FALSE);

    /**
     * A post's comments open without the Write a comment box at the bottom (#479,
     * {@link app.morphe.extension.facebook.comments.CommentSheetOptions}), so they can be read
     * with nothing to type into. The box stays gone while those comments are open. Off by default.
     * A change shows on the next comments opened.
     */
    public static final BooleanSetting HIDE_COMMENT_BOX =
            new BooleanSetting("hushfacebook_hide_comment_box", FALSE);

    /**
     * The comment composer at the bottom of Facebook's full-screen video viewer is omitted from
     * the viewer's render method ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}).
     * In the Shorts viewer most feed videos open in, the band the bar sits in goes with it, the
     * video takes its full height and the seek bar goes down with it ({@link
     * app.morphe.extension.facebook.comments.CommentSheetOptions#dropsShortsCommentBar}, #375).
     * Comment boxes on ordinary posts are unchanged. Off by default.
     */
    public static final BooleanSetting HIDE_VIDEO_COMMENT_COMPOSER =
            new BooleanSetting("hushfacebook_hide_video_comment_composer", FALSE);

    /**
     * The bar along the bottom of a live video, with its comment box and the row of reactions you
     * tap to send, is held gone ({@link app.morphe.extension.facebook.comments.LiveCommentBar},
     * #537). The live comments themselves stay. Off by default.
     */
    public static final BooleanSetting HIDE_LIVE_COMMENT_BAR =
            new BooleanSetting("hushfacebook_hide_live_comment_bar", FALSE);

    /**
     * Every comment starts with its reply thread open, as if View replies had been tapped
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}). Off by default. A
     * change shows on the next comments drawn.
     */
    public static final BooleanSetting OPEN_REPLY_THREADS =
            new BooleanSetting("hushfacebook_open_reply_threads", FALSE);

    /**
     * An open reply thread loads the rest of its replies as it's scrolled, with no View more
     * replies to tap ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #140).
     * Works with or without {@link #OPEN_REPLY_THREADS}. Off by default. A change shows on the
     * next thread opened.
     */
    public static final BooleanSetting LOAD_WHOLE_REPLY_THREADS =
            new BooleanSetting("hushfacebook_load_whole_reply_threads", FALSE);

    /**
     * A tap on View replies that Facebook answers with no replies goes on to the comment on
     * Facebook's website, signed out, in the app ({@link app.morphe.extension.facebook.comments.MissingReplies},
     * D#336). Off by default. A change shows on the next tap.
     */
    public static final BooleanSetting MISSING_REPLIES_ON_WEB =
            new BooleanSetting("hushfacebook_missing_replies_on_web", FALSE);

    /**
     * The comments Facebook folds behind a View hidden comments row load as the row comes into
     * view, the way a tap on it loads them, and hidden replies too
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #678). Off by default. A
     * change shows on the next comments drawn.
     */
    public static final BooleanSetting SHOW_HIDDEN_COMMENTS =
            new BooleanSetting("hushfacebook_show_hidden_comments", FALSE);

    /**
     * A reply thread a tap opened gets a Hide replies row over it, with its arrow up, that closes it
     * again ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #325). Off by
     * default. A change shows on the next comments drawn.
     */
    public static final BooleanSetting HIDE_REPLIES_BUTTON =
            new BooleanSetting("hushfacebook_hide_replies_button", FALSE);

    /**
     * A tap anywhere on a View more replies row opens the replies, not only a tap on its words
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #219). Off by default.
     * A change shows on the next rows drawn.
     */
    public static final BooleanSetting TAP_ANYWHERE_ON_VIEW_MORE_REPLIES =
            new BooleanSetting("hushfacebook_tap_anywhere_on_view_more_replies", FALSE);

    /**
     * A group post's comments end without the Related groups list and its Join buttons
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #101). Off by default. A
     * change shows on the next comments opened.
     */
    public static final BooleanSetting HIDE_RELATED_GROUPS_UNDER_COMMENTS =
            new BooleanSetting("hushfacebook_hide_related_groups_under_comments", FALSE);

    /**
     * Feed posts show none of the few comments Facebook draws under their buttons
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #253). The Comment button
     * still opens them all. Off by default. A change shows on posts drawn after it.
     */
    public static final BooleanSetting HIDE_POST_COMMENT_PREVIEWS =
            new BooleanSetting("hushfacebook_hide_post_comment_previews", FALSE);

    /**
     * Comments lose the thumbs-down Facebook draws next to Like
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #241). Like, Reply and
     * the rest stay. Off by default. A change shows on comments drawn after it.
     */
    public static final BooleanSetting HIDE_COMMENT_DOWNVOTE_BUTTON =
            new BooleanSetting("hushfacebook_hide_comment_downvote_button", FALSE);

    /**
     * Comments lose Like from the row under them
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #241). Reply, the reaction
     * icons and their count stay. Off by default. A change shows on comments drawn after it.
     */
    public static final BooleanSetting HIDE_COMMENT_LIKE_BUTTON =
            new BooleanSetting("hushfacebook_hide_comment_like_button", FALSE);

    /**
     * Comments lose Reply from the row under them
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #447). View replies, Like,
     * the reaction icons and their count stay. Off by default. A change shows on comments drawn after it.
     */
    public static final BooleanSetting HIDE_COMMENT_REPLY_BUTTON =
            new BooleanSetting("hushfacebook_hide_comment_reply_button", FALSE);

    /**
     * Commenters' names lose their badges, Top fan, Subscriber and the rest
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #485). The name, the time
     * and the comment stay. Off by default. A change shows on comments drawn after it.
     */
    public static final BooleanSetting HIDE_COMMENTER_BADGES =
            new BooleanSetting("hushfacebook_hide_commenter_badges", FALSE);

    /**
     * The thumbs-down under a comment becomes a Block button that opens Facebook's own block
     * sheet for the commenter, confirmation included
     * ({@link app.morphe.extension.facebook.comments.CommentBlock}, #271). Off by default. A
     * change shows on comments drawn after it.
     */
    public static final BooleanSetting COMMENT_BLOCK_BUTTON =
            new BooleanSetting("hushfacebook_comment_block_button", FALSE);

    /**
     * The button at the end of each row of a post's reaction list (Add friend, Message and the
     * rest) becomes a Block button that opens Facebook's own block sheet for that person
     * ({@link app.morphe.extension.facebook.comments.ReactorBlock}, #271). Off by default. A
     * change shows on lists opened after it.
     */
    public static final BooleanSetting REACTOR_BLOCK_BUTTON =
            new BooleanSetting("hushfacebook_reactor_block_button", FALSE);

    /**
     * In the list of people who reacted to a post, holding a person's picture shows it big, and a
     * tap or Back closes it; the list asks for its pictures at a bigger size while it's on
     * ({@link app.morphe.extension.facebook.download.ReactorPictures}, #796). Off by default. A
     * change shows on lists opened after it.
     */
    public static final BooleanSetting HOLD_REACTOR_PICTURE =
            new BooleanSetting("hushfacebook_hold_reactor_picture", FALSE);

    /**
     * Hold a profile picture to see it bigger's second switch (#796): a plain tap on a person's
     * picture in a reaction list opens it big too, while a tap on the name or anywhere else on the
     * row still opens the profile. Off by default, so a tap keeps opening the profile. Asked as
     * each finger lifts.
     */
    public static final BooleanSetting TAP_REACTOR_PICTURE =
            new BooleanSetting("hushfacebook_tap_reactor_picture", FALSE, Setting.parent(HOLD_REACTOR_PICTURE));

    /**
     * A post's three-dot menu gets a Block row with the name of the one person who posted it,
     * which opens Facebook's own block sheet for that person, as the comment Block button does
     * ({@link app.morphe.extension.facebook.comments.PostBlock}, #714). Pages, posts by more than
     * one person and your own posts get no row. Off by default. A change shows on menus opened
     * after it.
     */
    public static final BooleanSetting POST_MENU_BLOCK =
            new BooleanSetting("hushfacebook_post_menu_block", FALSE);

    /**
     * Comments whose words link to an online shop, like the Shopee links pasted under reels, are
     * left out with their replies ({@link app.morphe.extension.facebook.comments.CommentSheetOptions},
     * #118). Off by default. A change shows on the next comments drawn.
     */
    public static final BooleanSetting HIDE_SHOP_LINK_COMMENTS =
            new BooleanSetting("hushfacebook_hide_shop_link_comments", FALSE);

    /**
     * Comments holding a phrase from {@link #HIDDEN_WORDS} and none from {@link #KEPT_WORDS} are
     * left out with their replies, matched as posts are
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #118). Off by default.
     */
    public static final BooleanSetting HIDE_COMMENTS_WITH_WORDS =
            new BooleanSetting("hushfacebook_hide_comments_with_words", FALSE);

    /**
     * The "someone is typing" line under a comment box is never shown: the typer count that arrives
     * for a post is answered as zero
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #170). Sending your own
     * typing is {@link #HIDE_COMMENT_TYPING}. Off by default.
     */
    public static final BooleanSetting HIDE_INCOMING_COMMENT_TYPING =
            new BooleanSetting("hushfacebook_hide_incoming_comment_typing", FALSE);

    /**
     * The row under a comment keeps Like, Reply and every reaction beside the count, where Facebook
     * would draw its newer row with only the top reaction: Facebook's picks of the newer row are
     * answered no, in the comment actions plugin
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions#topReactionOnly}), the check
     * the feed's inline comments and an open post's comment list share
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions#topReactionCheck}) and the
     * comment list's row layout
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions#topReactionLayout}), and
     * the older row's cap of one icon beside the count is answered no
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions#topReactionIcons}), #241.
     * Off by default.
     */
    public static final BooleanSetting SHOW_EVERY_COMMENT_REACTION =
            new BooleanSetting("hushfacebook_show_every_comment_reaction", FALSE);

    /**
     * The "3 new comments" pill that shows while a comment list is open never shows: its text is
     * answered empty, and Facebook skips a pill with no text
     * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions}, #185). New comments still
     * arrive in the list. Off by default.
     */
    public static final BooleanSetting HIDE_NEW_COMMENTS_PILL =
            new BooleanSetting("hushfacebook_hide_new_comments_pill", FALSE);

    /**
     * How high the comment sheet opens: where Facebook stops it, the full height of the screen, or
     * half of it with the reel or video playing above. Full or half, a reel's or a feed video's
     * Comment button opens that sheet instead of the split screen with the video above
     * ({@link app.morphe.extension.facebook.comments.FullHeightComments}, #179). Facebook's height
     * by default; a phone that had the old Open comments at full height switch on starts at full
     * height ({@link CommentsHeightSetting}).
     */
    public static final EnumSetting<CommentsHeight> COMMENTS_HEIGHT = new CommentsHeightSetting();

    /**
     * The reel playing on screen pauses when its comment sheet opens and plays on from there when
     * the sheet closes ({@link app.morphe.extension.facebook.media.PauseUnderComments}, #266). Needs
     * Open comments at full height's sheet hook and Tap to play's player bridge. Off by default.
     */
    public static final BooleanSetting PAUSE_REELS_UNDER_COMMENTS =
            new BooleanSetting("hushfacebook_pause_reels_under_comments", FALSE);

    /**
     * A tap on the reel above a comment sheet that stops part way up goes to the reel, which plays
     * or pauses, instead of closing the sheet
     * ({@link app.morphe.extension.facebook.comments.FullHeightComments#tapThrough}, #315). The
     * Reels tab's sheet, which fills the screen with the reel showing through its header, plays or
     * pauses the reel through Tap to play's player bridge instead
     * ({@link app.morphe.extension.facebook.comments.FullHeightComments#watchHeader}). Needs Open
     * comments at full height's hooks, and does nothing while that switch keeps sheets at full
     * height. Off by default.
     */
    public static final BooleanSetting TAP_REELS_ABOVE_COMMENTS =
            new BooleanSetting("hushfacebook_tap_reels_above_comments", FALSE);

    /**
     * A magnifier at the top of a comment sheet's list opens a search box that finds the comments
     * with your words and steps through them
     * ({@link app.morphe.extension.facebook.comments.CommentSearch}, #420). Needs Open comments at
     * full height's sheet hook, and works whatever that switch says. Off by default. A change shows
     * on the next sheet opened.
     */
    public static final BooleanSetting SEARCH_COMMENTS =
            new BooleanSetting("hushfacebook_search_comments", FALSE);

    /**
     * While the comment search box holds words, the comments without them leave the list, and
     * clearing the box brings them back
     * ({@link app.morphe.extension.facebook.comments.CommentSearch}). Needs Search comments and
     * Comment sheet options' comment and list hooks. Off by default.
     */
    public static final BooleanSetting FILTER_COMMENT_SEARCH =
            new BooleanSetting("hushfacebook_filter_comment_search", FALSE);

    /**
     * Facebook's text boxes (posts, comments, captions, a story's text) look people up to tag only
     * for a word that starts with @. Off, they also look them up for a plain word Facebook takes for
     * a name, what its code calls an implicit mention
     * ({@link app.morphe.extension.facebook.composer.TagSuggestions}). Words with @ or #, photo tags
     * and the text itself are never touched.
     */
    public static final BooleanSetting TAG_SUGGESTIONS_ONLY_AFTER_AT =
            new BooleanSetting("hushfacebook_tag_suggestions_only_after_at", FALSE);

    /**
     * Videos, reels, stories and songs start only after a tap: a player's start goes ahead when a
     * tap has just ended, and Facebook's own Autoplay setting reads Off unless
     * {@link #INLINE_FEED_VIDEO_CONTROLS} is on ({@link app.morphe.extension.facebook.media.TapToPlay}).
     * The stored Autoplay setting is never
     * written, so off or paused, Facebook plays as you set it.
     */
    public static final BooleanSetting TAP_TO_PLAY =
            new BooleanSetting("hushfacebook_tap_to_play", FALSE);

    /**
     * With {@link #TAP_TO_PLAY} on, once a tap plays a reel that was waiting, the reels swiped to
     * after it start on their own, until a start is held again (#91). Off by default, so every reel
     * waits. The feed and Watch wait either way.
     */
    public static final BooleanSetting TAP_TO_PLAY_REELS_AFTER_FIRST =
            new BooleanSetting("hushfacebook_tap_to_play_reels_after_first", FALSE);

    /**
     * A story's video waits for a touch on the story itself: one that ends after the story first
     * tried to start, so the tap that opened the story doesn't count (#261). Works with
     * {@link #TAP_TO_PLAY} on or off. Off, stories follow that switch as before.
     */
    public static final BooleanSetting TAP_TO_PLAY_STORIES =
            new BooleanSetting("hushfacebook_tap_to_play_stories", FALSE);

    /**
     * A video in search results waits for a tap, by the same rules as Tap to play, whether that
     * switch is on or off (#363). Off, search results follow Tap to play as before.
     */
    public static final BooleanSetting TAP_TO_PLAY_SEARCH =
            new BooleanSetting("hushfacebook_tap_to_play_search", FALSE);

    /**
     * A reel keeps playing while its three-dot menu is open: the pause Facebook sends a reel's player
     * when a menu or sheet opens over it is turned down (#475). Works with Tap to play on or off.
     */
    public static final BooleanSetting KEEP_REELS_PLAYING_UNDER_MENU =
            new BooleanSetting("hushfacebook_keep_reels_playing_under_menu", FALSE);

    /**
     * A separate feed play/pause button. Native video taps still open fullscreen. Starts off. With
     * {@link #TAP_TO_PLAY} on it keeps Facebook's Autoplay setting as chosen, since the feed binds a
     * player to a video only while autoplay is allowed (#239).
     */
    public static final BooleanSetting INLINE_FEED_VIDEO_CONTROLS =
            new BooleanSetting("hushfacebook_inline_feed_video_controls", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * A cast button on a feed video's own surface, beside the play/pause one (#182). Facebook's
     * build has no cast code left, so a tap hands that video's file to a casting app, the way
     * {@link #OPEN_IN_ANOTHER_APP} does from the menu. Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_CAST_BUTTON =
            new BooleanSetting("hushfacebook_feed_video_cast_button", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * A bar along the bottom of a feed video to drag to any point in it (#326). A drag shows the
     * time, and the video moves when it's let go. Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_SEEK_BAR =
            new BooleanSetting("hushfacebook_feed_video_seek_bar", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * With {@link #FEED_VIDEO_SEEK_BAR} on, a playing video's bar and Facebook's speaker fade a few
     * seconds after the video starts, a touch on the bar or speaker, or a pause (#386). Its own
     * switch, since not everyone wants it. Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_SEEK_BAR_FADE =
            new BooleanSetting("hushfacebook_feed_video_seek_bar_fade", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * With {@link #FEED_VIDEO_SEEK_BAR} on, the bar and Facebook's buttons in the video's bottom
     * corners, the speaker and the tagged people, sit closer to the video's bottom edge (#386).
     * Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_SEEK_BAR_LOWER =
            new BooleanSetting("hushfacebook_feed_video_seek_bar_lower", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * With {@link #FEED_VIDEO_SEEK_BAR} on, the bar runs along the video's bottom edge, and Facebook's
     * buttons in the video's bottom corners move up to sit above it. Wins over
     * {@link #FEED_VIDEO_SEEK_BAR_LOWER} (#431). Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_SEEK_BAR_EDGE =
            new BooleanSetting("hushfacebook_feed_video_seek_bar_edge", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * With {@link #FEED_VIDEO_SEEK_BAR} on, the bar is a thin line flush with the video's bottom
     * edge, as on Instagram, with no thumb until a drag, and a live video that can be rewound gets
     * it too. It sits on the edge as {@link #FEED_VIDEO_SEEK_BAR_EDGE} does (#431). With
     * {@link #FEED_VIDEO_SEEK_BAR_TIMES} on, its times sit just above its two ends (#487).
     * Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_SEEK_BAR_THIN =
            new BooleanSetting("hushfacebook_feed_video_seek_bar_thin", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * With {@link #FEED_VIDEO_SEEK_BAR_THIN} on, a drag keeps the line on the video's bottom edge, a
     * little thicker, with its dot centered on that edge and the time in the middle above it, as
     * Instagram's does, where the line otherwise rises into the full bar with a time bubble (#539).
     * Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_SEEK_BAR_FLAT_DRAG =
            new BooleanSetting("hushfacebook_feed_video_seek_bar_flat_drag", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * A touch on a feed video's seek bar waits to see which way it goes (#650): a swipe up or down
     * scrolls the feed under the bar, and the bar only rises and moves the video once the finger has
     * gone sideways. A tap still jumps there. Off, the bar takes every touch that lands on it, as a
     * SeekBar does. Starts off. Asked as each touch starts.
     */
    public static final BooleanSetting FEED_VIDEO_SEEK_BAR_SIDEWAYS =
            new BooleanSetting("hushfacebook_feed_video_seek_bar_scroll_past", FALSE);

    /**
     * A seek bar along the bottom of a video story, where {@link #STORY_PROGRESS_BAR} draws, which
     * makes way for it. A drag holds the story and the let go moves it there (#386). Starts off.
     */
    public static final BooleanSetting STORY_SEEK_BAR =
            new BooleanSetting("hushfacebook_story_seek_bar", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * With {@link #STORY_SEEK_BAR} on, the bar fades a few seconds after the story starts or was
     * last touched. Its own switch, apart from the feed's (#386). Starts off.
     */
    public static final BooleanSetting STORY_SEEK_BAR_FADE =
            new BooleanSetting("hushfacebook_story_seek_bar_fade", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * With {@link #STORY_SEEK_BAR} on, the time so far and the story's length show at the right end
     * of the bar, as "0:03 / 0:15" (#563). Its own switch, apart from the feed's times. Starts off.
     */
    public static final BooleanSetting STORY_SEEK_BAR_TIMES =
            new BooleanSetting("hushfacebook_story_seek_bar_times", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * A button on a feed video, beside the play/pause one, that opens the video in Facebook's own
     * full player with all its controls, the way Recently watched opens one (#239). Live videos
     * get it too. Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_FULL_PLAYER_BUTTON =
            new BooleanSetting("hushfacebook_feed_video_full_player_button", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * With {@link #FEED_VIDEO_FULL_PLAYER_BUTTON} on, the button sits in the video's bottom corner
     * where Facebook's speaker was, and the speaker moves over to make room (#431). A live video, or
     * one without the speaker, keeps it in the row at the top. Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_FULL_PLAYER_CORNER =
            new BooleanSetting("hushfacebook_feed_video_full_player_corner", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * Two buttons on a feed video, beside the play/pause one, that jump back or ahead 10 seconds,
     * as in Facebook's own player (#239). Live videos don't get them. Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_SKIP_BUTTONS =
            new BooleanSetting("hushfacebook_feed_video_skip_buttons", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * A double tap on the right or left side of a started feed video jumps it 10 seconds ahead or
     * back, a live one too while it can be rewound, and a lone tap on a side opens it a moment later
     * (#432). Asked at each press. Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_DOUBLE_TAP_SKIP =
            new BooleanSetting("hushfacebook_feed_video_double_tap_skip", FALSE);

    /**
     * A tap on a feed video brings up a play/pause button in its middle, as Facebook's reels viewer
     * does, rather than opening it, and the video goes on playing. A tap on the video while the
     * button shows opens it as before (#538). Taps are asked at each press. Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_TAP_SHOWS_PAUSE =
            new BooleanSetting("hushfacebook_feed_video_tap_shows_pause", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * A button on a feed video that shows its speed and steps it on a tap: 1x, 1.25x, 1.5x, 2x,
     * then 0.5x (#239). Needs Hold a reel for 2x in the build, whose patch reaches the player's
     * speed. Facebook's full screen player gets it too, and so does the upright viewer a tapped feed
     * video opens in on 589, and with Keep the video speed on a pick carries to the next videos
     * (#749). Live videos don't get it. Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_SPEED_BUTTON =
            new BooleanSetting("hushfacebook_feed_video_speed_button", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * With {@link #FEED_VIDEO_SEEK_BAR} on, the time so far shows at the bar's left end and the
     * time left at its right, as in Facebook's own player (#239). Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_SEEK_BAR_TIMES =
            new BooleanSetting("hushfacebook_feed_video_seek_bar_times", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * With {@link #FEED_VIDEO_SEEK_BAR_TIMES} on, the bar's right end shows the video's whole length
     * in place of the time left (#487). Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_SEEK_BAR_LENGTH =
            new BooleanSetting("hushfacebook_feed_video_seek_bar_length", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * With {@link #FEED_VIDEO_SEEK_BAR_TIMES} on, the time so far and the video's length show
     * together at the bar's left end, "0:03 / 2:27", as Facebook's own feed player writes them, in
     * place of one at each end (#730). Starts off.
     */
    public static final BooleanSetting FEED_VIDEO_SEEK_BAR_TIMES_TOGETHER =
            new BooleanSetting("hushfacebook_feed_video_seek_bar_times_together", FALSE) {
                @Override
                protected void onValueChanged() {
                    FeedVideoControls.settingsChanged();
                }
            };

    /**
     * A video opened in Facebook's full screen player, from a comment or a link, starts with its
     * details and comments folded away, so it sits in the middle of the screen the way the
     * player's own chevron leaves it (#242). Asked as each video is set up. Starts off.
     */
    public static final BooleanSetting CENTER_FULL_SCREEN_VIDEOS =
            new BooleanSetting("hushfacebook_center_full_screen_videos", FALSE);

    /**
     * A video longer than two minutes that was left partway picks up where it was left, once, the
     * next time a player starts it ({@link app.morphe.extension.facebook.media.ResumePlayback}).
     * Starts off. Off or paused, nothing is saved or looked up and videos start as Facebook starts
     * them; the points already saved stay until they're 30 days old, and Facebook's start drops
     * them after that either way.
     */
    public static final BooleanSetting RESUME_LONG_VIDEOS =
            new BooleanSetting("hushfacebook_resume_long_videos", FALSE);

    /**
     * Keeps a list on the phone of the reels, videos and stories you watch, newest first, so one a
     * refresh took away can be opened again ({@link app.morphe.extension.facebook.media.RecentlyWatched},
     * #183). Starts off. Off or paused, nothing is added; what's listed stays for
     * {@link #RECENTLY_WATCHED_KEEP}.
     */
    public static final BooleanSetting RECENTLY_WATCHED =
            new BooleanSetting("hushfacebook_recently_watched", FALSE) {
                @Override
                protected void onValueChanged() {
                    RecentlyWatched.recordingChanged();
                }
            };

    /**
     * How long a Recently watched entry stays after it's watched, whether the list is recording or
     * not. 30 days to start with. A list an earlier build kept, when entries never expired, stays
     * until it's cleared instead, until another time is picked.
     */
    public static final EnumSetting<RecentlyWatched.Keep> RECENTLY_WATCHED_KEEP =
            new EnumSetting<RecentlyWatched.Keep>(RecentlyWatched.KEEP_KEY, RecentlyWatched.Keep.THIRTY_DAYS) {
                @Override
                protected void onValueChanged() {
                    RecentlyWatched.keepChanged();
                }
            };

    /**
     * A Recently watched row at the end of Settings and privacy in Facebook's Menu, which opens the
     * list over the Menu itself (#529). Needs Hushfacebook in the Menu in the build. Starts off. The
     * Menu asks for its rows each time it builds them, so a change shows the next time it opens.
     */
    public static final BooleanSetting RECENTLY_WATCHED_MENU_ROW =
            new BooleanSetting("hushfacebook_recently_watched_menu_row", FALSE);

    /**
     * With a reel or video paused, a tap on its right third steps it one frame forward and a tap on
     * its left third one frame back ({@link app.morphe.extension.facebook.media.FrameStep}). Starts
     * off. Off or paused, every tap goes to Facebook as before.
     */
    public static final BooleanSetting FRAME_STEP =
            new BooleanSetting("hushfacebook_frame_step", FALSE);

    /**
     * Two fingers on a profile's photo, a story, a feed video or a photo in Photo carousel's row zoom
     * it in place, and it springs back when they lift ({@link
     * app.morphe.extension.facebook.media.PinchZoom}, #220). Starts off. Asked as each
     * second finger lands, so a change shows from the next pinch. Off or paused, every touch goes to
     * Facebook as before.
     */
    public static final BooleanSetting PINCH_TO_ZOOM =
            new BooleanSetting("hushfacebook_pinch_to_zoom", FALSE);

    /**
     * Pinch to zoom's second switch (#220): a zoom stays where the fingers left it when they lift,
     * until a tap, a pinch back to 1x, Back or the window losing focus lets it go. Starts off. Asked
     * as each zoom starts.
     */
    public static final BooleanSetting PINCH_TO_ZOOM_KEEP =
            new BooleanSetting("hushfacebook_pinch_to_zoom_keep", FALSE, Setting.parent(PINCH_TO_ZOOM));

    /**
     * Pinch to zoom's third switch (#220): two quick taps on a profile photo zoom it to twice its size
     * about the tap, and two more put it back. The first tap waits the double tap time, so a lone tap
     * still opens the photo, just that much later. A finger that lands while the profile is still
     * scrolling stops it at once and never waits. Never in the story viewer. Starts off. Asked on
     * each tap, so a change shows from the next one.
     */
    public static final BooleanSetting PINCH_TO_ZOOM_DOUBLE_TAP =
            new BooleanSetting("hushfacebook_pinch_to_zoom_double_tap", FALSE, Setting.parent(PINCH_TO_ZOOM));

    /**
     * Pinch to zoom's fourth switch (#220): the screen around a zoomed photo or story darkens as the
     * zoom grows. Off, the zoom grows over the screen as it is. Starts on, the way zooms always
     * looked. Asked as each zoom starts.
     */
    public static final BooleanSetting PINCH_TO_ZOOM_DIM =
            new BooleanSetting("hushfacebook_pinch_to_zoom_dim", TRUE, Setting.parent(PINCH_TO_ZOOM));

    /**
     * Pinch to zoom's fifth switch (#220): a zoomed video keeps playing in the zoom, its copy redrawn
     * from the video's own surface, and a press and hold on a kept zoom pauses the video and plays it
     * again. A story plays on too, unless it was held before the pinch, which zooms the frame it
     * paused on. Off, a video zooms on the frame it showed. Asked as each zoom starts.
     */
    public static final BooleanSetting PINCH_TO_ZOOM_LIVE =
            new BooleanSetting("hushfacebook_pinch_to_zoom_live", FALSE, Setting.parent(PINCH_TO_ZOOM));

    /**
     * Pinch to zoom's sixth switch (#707): two fingers on a reel in a reel viewer, the Reels tab's or
     * a reel open full screen, zoom it while it plays, and it springs back when they lift. A hold for
     * 2x, swipes and taps stay Facebook's, and Fill the screen with reels' pinch steps aside. Starts
     * off. Asked as each second finger lands.
     */
    public static final BooleanSetting PINCH_TO_ZOOM_REELS =
            new BooleanSetting("hushfacebook_pinch_to_zoom_reels", FALSE, Setting.parent(PINCH_TO_ZOOM));

    /**
     * Pinch to zoom reels' own Stay zoomed (#721): a reel's zoom stays where the fingers left it when
     * they lift, the reel playing on under it, until a tap, a pinch back to 1x or Back lets it go. While
     * it stays, a swipe moves the zoom instead of going to the next reel. Starts off, which springs a
     * reel's zoom back on the lift. Asked as each zoom starts.
     */
    public static final BooleanSetting PINCH_TO_ZOOM_KEEP_REELS =
            new BooleanSetting("hushfacebook_pinch_to_zoom_keep_reels", FALSE, Setting.parent(PINCH_TO_ZOOM_REELS));

    /**
     * Videos, reels and video stories start at the quality in {@link #PLAYBACK_QUALITY}, through
     * the same per-video choice Facebook's own quality menu makes
     * ({@link app.morphe.extension.facebook.media.QualityChoice}). A pick in that menu still wins
     * for its video. With the quality left as Facebook's, the switch changes nothing, and off or
     * paused, Facebook picks the quality as it plays.
     */
    public static final BooleanSetting DEFAULT_PLAYBACK_QUALITY =
            new BooleanSetting("hushfacebook_default_playback_quality", FALSE);

    /**
     * A playing reel or full-screen video shrinks into a window when you leave Facebook, through the picture-in-picture
     * Facebook ships for its Reels viewer behind server flags
     * ({@link app.morphe.extension.facebook.media.PictureInPicture}). Starts off. Off or
     * paused, Facebook decides as before.
     */
    public static final BooleanSetting PICTURE_IN_PICTURE =
            new BooleanSetting("hushfacebook_picture_in_picture", FALSE);

    /**
     * With Picture-in-picture on, leaving Facebook opens no window and only the Picture-in-picture
     * row in a reel's More menu does (#44,
     * {@link app.morphe.extension.facebook.media.PictureInPictureRow}). Starts off, so leaving
     * still opens it. Off, paused or with Picture-in-picture off, it changes nothing.
     */
    public static final BooleanSetting PICTURE_IN_PICTURE_FROM_MENU =
            new BooleanSetting("hushfacebook_picture_in_picture_from_menu", FALSE);

    /**
     * With Picture-in-picture on, a small button floats over the screen the window is armed on, and
     * its tap opens the window right away (#44,
     * {@link app.morphe.extension.facebook.media.PictureInPictureButton}). Starts off. Off, paused
     * or with Picture-in-picture off, no button is drawn.
     */
    public static final BooleanSetting PICTURE_IN_PICTURE_BUTTON =
            new BooleanSetting("hushfacebook_pip_button", FALSE);

    /**
     * With Picture-in-picture on, a reel that ends in the window hands on to the next reel from
     * Reels, which plays there in its place (#578,
     * {@link app.morphe.extension.facebook.media.WindowNextReel}). Starts off. Off, paused or with
     * Picture-in-picture off, the reel in the window plays over and over, as Facebook has it.
     */
    public static final BooleanSetting NEXT_REEL_IN_WINDOW =
            new BooleanSetting("hushfacebook_next_reel_in_window", FALSE);

    /**
     * A video you started keeps its sound after you leave Facebook, in Facebook's own background
     * player with its notification ({@link app.morphe.extension.facebook.media.BackgroundPlay}). Off
     * by default: it keeps a player going once Facebook is out of sight, which not everyone wants.
     */
    public static final BooleanSetting KEEP_PLAYING_IN_BACKGROUND =
            new BooleanSetting("hushfacebook_keep_playing_in_background", FALSE);

    /**
     * With {@link #KEEP_PLAYING_IN_BACKGROUND} on, a reel playing in the background goes on to the
     * reel the Reels viewer had ready after it instead of starting over (D#524,
     * {@link app.morphe.extension.facebook.media.NextReel}). Starts off. Off or paused, the reel you
     * left on plays over and over, as Facebook has it.
     */
    public static final BooleanSetting NEXT_REEL_IN_BACKGROUND =
            new BooleanSetting("hushfacebook_next_reel_in_background", FALSE);

    /**
     * The picture-in-picture window gets a headphones button that closes the window and keeps the
     * sound going in Facebook's background player, with its notification (#455,
     * {@link app.morphe.extension.facebook.media.BackgroundPlay}). Works with {@link
     * #KEEP_PLAYING_IN_BACKGROUND} on or off. Starts off. Off or paused, the window has Facebook's
     * buttons alone.
     */
    public static final BooleanSetting BACKGROUND_PLAY_BUTTON =
            new BooleanSetting("hushfacebook_background_play_button", FALSE);

    /**
     * HDR videos and photos stay in the screen's usual range instead of turning it up to full
     * brightness ({@link app.morphe.extension.facebook.media.HdrBrightness}). Starts off. Off
     * or paused, Facebook asks for its HDR window again.
     */
    public static final BooleanSetting TURN_OFF_HDR_BRIGHTNESS =
            new BooleanSetting("hushfacebook_turn_off_hdr_brightness", FALSE);

    /**
     * An HDR video Facebook also serves in SDR at the same height or taller plays the SDR version
     * ({@link app.morphe.extension.facebook.media.SdrRenditions}, #66). Works with {@link
     * #TURN_OFF_HDR_BRIGHTNESS} on or off. Starts off. Off or paused, the next video's manifest
     * reaches the player whole.
     */
    public static final BooleanSetting PREFER_SDR_RENDITIONS =
            new BooleanSetting("hushfacebook_prefer_sdr_renditions", FALSE);

    /**
     * Videos and reels draw into a TextureView, composed with the rest of the screen, instead of a
     * SurfaceView of their own ({@link app.morphe.extension.facebook.media.TextureVideo}, #308).
     * Starts off. Off or paused, the next player Facebook builds picks its own view again.
     */
    public static final BooleanSetting DRAW_VIDEOS_WITH_THE_SCREEN =
            new BooleanSetting("hushfacebook_draw_videos_with_the_screen", FALSE);

    /**
     * Facebook's AV1 decoder labels each SDR frame with its color range even where its server flag
     * says to skip that ({@link app.morphe.extension.facebook.media.Av1ColorRange}, #784), so AV1
     * videos don't show pale and keep their own layer. Starts off. Off or paused, the next video's
     * player takes Facebook's flag again.
     */
    public static final BooleanSetting AV1_COLOR_RANGE =
            new BooleanSetting("hushfacebook_av1_color_range", TRUE);

    /**
     * Videos, reels and stories play past the silent stretches in their sound ({@link
     * app.morphe.extension.facebook.media.SkipSilence}). Starts off. Off or paused, each player
     * gets Facebook's own flag again from its next seek or video.
     */
    public static final BooleanSetting SKIP_SILENT_PARTS =
            new BooleanSetting("hushfacebook_skip_silent_parts", FALSE);

    /**
     * Feed videos start muted in every new session, and only a tap or the volume up key turns their
     * sound on ({@link app.morphe.extension.facebook.media.FeedSound}). Starts off. Off or paused,
     * Facebook sets the feed's sound as before. A restart starts the new session that mutes it.
     */
    public static final BooleanSetting KEEP_FEED_VIDEOS_MUTED =
            new BooleanSetting("hushfacebook_keep_feed_videos_muted", FALSE, true);

    /**
     * Stories play with their sound off until you turn the sound on with a speaker tap or the
     * volume up key, and again from each new session
     * ({@link app.morphe.extension.facebook.media.StorySound}, #261). Works with
     * {@link #KEEP_FEED_VIDEOS_MUTED} on or off.
     */
    public static final BooleanSetting MUTE_STORIES =
            new BooleanSetting("hushfacebook_mute_stories", FALSE);

    /**
     * A video opened from the feed plays with its sound as Facebook picks, and back in the feed the
     * sound is what it was before you opened it, however long you watched
     * ({@link app.morphe.extension.facebook.media.FeedSound#viewerSoundTime}, #350). Off, a long
     * watch with sound turns the feed's sound on. Works with {@link #KEEP_FEED_VIDEOS_MUTED} on or off.
     */
    public static final BooleanSetting RESTORE_FEED_SOUND =
            new BooleanSetting("hushfacebook_restore_feed_sound", FALSE);

    /**
     * A reel's progress bar stays full size, thumb and all, and a full-screen video's controls stay
     * until a tap hides them ({@link app.morphe.extension.facebook.media.ProgressBar}). Off by
     * default. Off or paused, Facebook shrinks the bar and fades the controls as before.
     */
    public static final BooleanSetting KEEP_PROGRESS_BAR =
            new BooleanSetting("hushfacebook_keep_progress_bar", FALSE);

    /**
     * With {@link #KEEP_PROGRESS_BAR} on, a reel's elapsed and total time stay up above the bar and
     * keep counting ({@link app.morphe.extension.facebook.media.ProgressBar}). Starts on. Off, the
     * time shows only while you drag the bar, as Facebook has it.
     */
    public static final BooleanSetting KEEP_PROGRESS_BAR_TIME =
            new BooleanSetting("hushfacebook_keep_progress_bar_time", TRUE);

    /**
     * With {@link #KEEP_PROGRESS_BAR_TIME} on, the time sits at the end of the bar, on the bar's line,
     * and the bar's track ends before it, as TikTok has it, so the time can't land on a caption
     * (#729, {@link app.morphe.extension.facebook.reels.SeekPreviewRoom}). Off by default: the time
     * stays above the bar. The key says "at end": "beside" holds "sid", so a report hid its value.
     */
    public static final BooleanSetting KEEP_PROGRESS_BAR_TIME_BESIDE =
            new BooleanSetting("hushfacebook_keep_progress_bar_time_at_end", FALSE);

    /**
     * Pressing a reel's progress bar leaves its name, caption and buttons on screen
     * ({@link app.morphe.extension.facebook.media.ProgressBar}). Off by default. Off or paused,
     * Facebook clears them until you let go, as before.
     */
    public static final BooleanSetting KEEP_REEL_OVERLAY =
            new BooleanSetting("hushfacebook_keep_reel_overlay", FALSE);

    /**
     * A tap anywhere on a reel's or video's progress bar jumps there, where Facebook's bar only seeks
     * on a drag from its thumb ({@link app.morphe.extension.facebook.media.TapToSeek}).
     * Works with {@link #KEEP_PROGRESS_BAR} on or off. Off by default, and asked on every press, so
     * no restart.
     */
    public static final BooleanSetting TAP_TO_SEEK =
            new BooleanSetting("hushfacebook_tap_to_seek", FALSE);

    /**
     * Facebook's own text, React Native screens' included, drawn in the font {@link #FONT_SOURCE}
     * names instead of Meta's Optimistic, at the same weight and slant. A typeface already on
     * screen keeps its font until Facebook restarts, so a change brings up the restart row.
     */
    public static final BooleanSetting USE_SYSTEM_FONT =
            new BooleanSetting("hushfacebook_use_system_font", FALSE, true);

    /**
     * Emoji drawn with the phone's own emoji font instead of the one Meta downloads. An emoji
     * already laid out keeps its look until its text is drawn again, and the quick emoji picker
     * until Facebook restarts, so a change brings up the restart row. Reactions and stickers are
     * pictures, not text, and don't change.
     */
    public static final BooleanSetting USE_SYSTEM_EMOJI =
            new BooleanSetting("hushfacebook_use_system_emoji", FALSE, true);

    /** Web links leave Facebook's in-app browser for the default browser. */
    public static final BooleanSetting OPEN_LINKS_EXTERNALLY =
            new BooleanSetting("hushfacebook_open_links_externally", TRUE);

    /**
     * The package of the Instagram that Instagram links Facebook opens go to (#679), picked from the
     * installed apps that take instagram.com links. Empty, the default, follows the app Android opens
     * instagram.com links in ({@link app.morphe.extension.facebook.coexist.InstagramApp}).
     */
    public static final StringSetting INSTAGRAM_APP = new StringSetting("hushfacebook_instagram_app", "");

    /**
     * Facebook's own browser builds neither of its link history writers
     * ({@link app.morphe.extension.facebook.misc.LinkHistory}), so a link that opens in it isn't
     * recorded for your link history or sent as a navigation event. On by default. A change applies
     * to the next link opened.
     */
    public static final BooleanSetting HOLD_LINK_HISTORY =
            new BooleanSetting("hushfacebook_hold_link_history", TRUE);

    /** The tracking keys come off the links Facebook hands out when someone shares. */
    public static final BooleanSetting SANITIZE_SHARING_LINKS =
            new BooleanSetting("hushfacebook_sanitize_sharing_links", TRUE);

    /**
     * A shared post's link is its own address, not the facebook.com/share/ link Facebook makes for
     * each share (#98). Copy link and the share sheet's other link shares take theirs from the
     * same place.
     */
    public static final BooleanSetting SHARE_POST_OWN_LINK =
            new BooleanSetting("hushfacebook_share_post_own_link", FALSE);

    /**
     * Facebook's own update prompts, which a build signed with the patcher's key can't act on:
     * the Meta App Manager promotions, the push that has the manager look for an update, and the
     * chat promotions aimed at versions below a ceiling.
     */
    public static final BooleanSetting STOP_UPDATE_PROMPTS =
            new BooleanSetting("hushfacebook_stop_update_prompts", TRUE);

    /**
     * The "Get the Messenger app" card at the top of Facebook's own Chats, while Messenger is
     * installed. Facebook drops it by itself only for a Messenger signed with its own key, which a
     * re-signed Facebook never matches. Without Messenger the card stays, and so does its way to
     * install it.
     */
    public static final BooleanSetting HIDE_GET_MESSENGER_CARD =
            new BooleanSetting("hushfacebook_hide_get_messenger_card", TRUE);

    /**
     * The row of friends' notes and active friends above the chats in Facebook's own Chats. Starts
     * off. The chats, search and new messages stay.
     */
    public static final BooleanSetting HIDE_CHAT_NOTES_TRAY =
            new BooleanSetting("hushfacebook_hide_chat_notes_tray", FALSE);

    /**
     * The promotional banners at the top of Facebook's own Chats, like the one asking you to turn
     * on notifications. Starts off.
     */
    public static final BooleanSetting HIDE_CHAT_PROMOTIONS =
            new BooleanSetting("hushfacebook_hide_chat_promotions", FALSE);

    /**
     * The Meta AI button beside the search box in Facebook's own Chats, at the top of the list and
     * on the search screen. Starts off. The search box and chats with Meta AI stay.
     */
    public static final BooleanSetting HIDE_CHAT_META_AI_BUTTON =
            new BooleanSetting("hushfacebook_hide_chat_meta_ai_button", FALSE);

    /**
     * A tap on the Messenger icon at the top of Facebook opens the Messenger app, while it's
     * installed, instead of Facebook's own Chats. Starts off. Without Messenger, Chats opens as it
     * always did.
     */
    public static final BooleanSetting OPEN_MESSENGER_APP =
            new BooleanSetting("hushfacebook_open_messenger_app", FALSE);

    /**
     * While Messenger is installed and enabled, Facebook doesn't ring for calls or post
     * notifications for new messages, reactions, message requests and missed calls, so only
     * Messenger does. Starts off. Without Messenger, or with it disabled when Facebook starts,
     * Facebook rings and notifies as it always did. A restart rebuilds Facebook's MQTT connection
     * without its VOIP capability.
     */
    public static final BooleanSetting LEAVE_CALLS_AND_CHATS_TO_MESSENGER =
            new BooleanSetting("hushfacebook_leave_calls_and_chats_to_messenger", FALSE, true);

    /**
     * While Meta's Messenger is installed and enabled, chats open in Messenger instead of inside
     * Facebook, the Message button on a profile included (#392). Starts off. Facebook keeps its
     * Messenger lookup for the process, so the switch restarts it. Without Messenger, chats stay in
     * Facebook.
     */
    public static final BooleanSetting OPEN_CHATS_IN_MESSENGER =
            new BooleanSetting("hushfacebook_open_chats_in_messenger", FALSE, true);

    /**
     * Facebook chats in Android's share menu (#568): a photo or video shared there goes to the
     * gallery and text to the clipboard, and Facebook opens on Chats to pick one. Starts off, and
     * the share target stays out of the share menu until it's on.
     */
    public static final BooleanSetting SHARE_TO_CHATS =
            new BooleanSetting("hushfacebook_share_to_chats", FALSE);

    /**
     * The color behind the messages of every chat inside Facebook, drawn on this phone only (#573,
     * {@link app.morphe.extension.facebook.chats.ChatBackground}): blank for Facebook's own, one
     * {@code #RRGGBB} code, or two for a fade from top to bottom. A chat with a color of its own in
     * {@link #CHAT_BACKGROUNDS} takes that one. Not a switch, and a paused Facebook reads it blank.
     * A settings file carries it as its row keeps it ({@link SettingsBackup#CHAT_BACKGROUND}).
     */
    public static final StringSetting CHAT_BACKGROUND_COLOR =
            new StringSetting("hushfacebook_chat_background_color", "");

    /**
     * The chats with a color of their own, one {@code <thread key><TAB><code>} line each, the code
     * kept as {@link #CHAT_BACKGROUND_COLOR}'s is. The keys are this account's chats, so a settings
     * file leaves it out.
     */
    public static final StringSetting CHAT_BACKGROUNDS =
            new StringSetting("hushfacebook_chat_backgrounds", "");

    /**
     * The last chat seen inside Facebook, as {@code <thread key><TAB><name on its top bar>}, which the
     * settings offer a color of its own. Hushfacebook writes it, never a person, and a settings file
     * leaves it out.
     */
    public static final StringSetting CHAT_BACKGROUND_LAST =
            new StringSetting("hushfacebook_chat_background_last", "");

    /**
     * The Upgrades section of Facebook's Menu, the group Facebook types UPSELL, with its offers.
     * Only that group goes: Settings, Help and support and the rest of the Menu stay. A Menu built
     * before the switch changed keeps the group on screen even though its sections ask again (#184),
     * so the change waits for a restart.
     */
    public static final BooleanSetting HIDE_MENU_UPGRADES =
            new BooleanSetting("hushfacebook_hide_menu_upgrades", TRUE, true);

    /**
     * The Also from Meta section of Facebook's Menu, the group Facebook types
     * PRODUCTS_FROM_FACEBOOK: its links to Meta's other apps and its cards for Meta's devices.
     * Like Upgrades, it waits for a restart.
     */
    public static final BooleanSetting HIDE_MENU_ALSO_FROM_META =
            new BooleanSetting("hushfacebook_hide_menu_also_from_meta", TRUE, true);

    /**
     * The Help and support section of Facebook's Menu, the group Facebook types HELP, with its
     * header and rows (issue #224). Off until it's turned on. Like Upgrades, it waits for a restart.
     */
    public static final BooleanSetting HIDE_MENU_HELP =
            new BooleanSetting("hushfacebook_hide_menu_help", FALSE, true);

    /**
     * The Your shortcuts row of Facebook's Menu, the groups and Pages Facebook pins under the profile
     * card, which come back after being hidden one by one (issue #445). Facebook builds it either as
     * a folder in the server section of the group it types PROFILE or inside that group's Bloks view.
     * Off until it's turned on. Like Upgrades, it waits for a restart.
     */
    public static final BooleanSetting HIDE_MENU_SHORTCUTS =
            new BooleanSetting("hushfacebook_hide_menu_shortcuts", FALSE, true) {
                @Override
                protected void onValueChanged() {
                    MenuBloks.SWITCHES.changed();
                }
            };

    /**
     * The Create Facebook Page row under the profile card at the top of Facebook's Menu, drawn inside
     * the Bloks view of the group Facebook types PROFILE (issue #445). Off until it's turned on. Like
     * Upgrades, it waits for a restart.
     */
    public static final BooleanSetting HIDE_MENU_CREATE_PAGE =
            new BooleanSetting("hushfacebook_hide_menu_create_page", FALSE, true) {
                @Override
                protected void onValueChanged() {
                    MenuBloks.SWITCHES.changed();
                }
            };

    /**
     * Keeps the Settings and privacy section of Facebook's Menu, the group Facebook types SETTINGS,
     * open under its header instead of folded up, so its rows show without a tap (issue #224). Off
     * until it's turned on. A Menu already built keeps its own state, so it waits for a restart.
     */
    public static final BooleanSetting KEEP_MENU_SETTINGS_EXPANDED =
            new BooleanSetting("hushfacebook_keep_menu_settings_expanded", FALSE, true);

    /**
     * The Muse card in Facebook's Menu, Meta's ad for its AI agent app, which reads as dismissed
     * the way Facebook's own Dismiss leaves it.
     */
    public static final BooleanSetting HIDE_MENU_MUSE =
            new BooleanSetting("hushfacebook_hide_menu_muse", TRUE);

    /**
     * The Meta AI shortcut in Facebook's Menu, beside Feeds, Marketplace, Reels and Groups, taken
     * out of the bookmarks list it's drawn from ({@link app.morphe.extension.facebook.menu.MenuShortcuts}).
     * Off until it's turned on, like the other ways into Meta AI that some people use.
     */
    public static final BooleanSetting HIDE_MENU_META_AI =
            new BooleanSetting("hushfacebook_hide_menu_meta_ai", FALSE);

    /**
     * Facebook's Menu shows every tile with no See more row, as if See more were tapped (#721): the
     * count of tiles above See more is answered as more than any Menu holds. Asked each time the
     * Menu builds its tiles, so a change shows the next time it opens. Off until it's turned on.
     */
    public static final BooleanSetting OPEN_MENU_SEE_MORE =
            new BooleanSetting("hushfacebook_open_menu_see_more", FALSE);

    /**
     * Edits outside the Menu: the button and badge in the Reels composer's header, and the Edits
     * pill under feed videos, which the feed's requests stop asking the server for
     * ({@link app.morphe.extension.facebook.misc.MetaUpsells}). Off until it's turned on.
     */
    public static final BooleanSetting HIDE_EDITS_UPSELLS =
            new BooleanSetting("hushfacebook_hide_edits_upsells", FALSE);

    /** The composer's onboarding for cross-posting to Threads. Off until it's turned on. */
    public static final BooleanSetting HIDE_THREADS_CROSS_POSTING =
            new BooleanSetting("hushfacebook_hide_threads_cross_posting", FALSE);

    /** The share sheet's button for sharing to Threads. Off until it's turned on. */
    public static final BooleanSetting HIDE_THREADS_SHARE_BUTTON =
            new BooleanSetting("hushfacebook_hide_threads_share_button", FALSE);

    /**
     * The share sheet's Muse button, Meta's AI agent app, wherever Facebook's one list of share
     * items reaches. Off until it's turned on.
     */
    public static final BooleanSetting HIDE_MUSE_SHARE_BUTTON =
            new BooleanSetting("hushfacebook_hide_muse_share_button", FALSE);

    /**
     * The share sheet items Share sheet items keeps out, as the item enum's constant names separated
     * by commas. Empty, every sheet is Facebook's own.
     */
    public static final StringSetting HIDDEN_SHARE_ITEMS =
            new StringSetting("hushfacebook_hidden_share_items", "");

    /**
     * The share sheet item types Facebook has offered on this install, in the order they first
     * came, so the list of items to hide shows real ones. Written by the hook, never by a person.
     */
    public static final StringSetting SEEN_SHARE_ITEMS =
            new StringSetting("hushfacebook_seen_share_items", "");

    /**
     * The kinds of post menu row Post menu items keeps out (#475), as the kind enum's constant names
     * separated by commas. Empty, every post menu is Facebook's own.
     */
    public static final StringSetting HIDDEN_POST_MENU_ITEMS =
            new StringSetting("hushfacebook_hidden_post_menu_items", "");

    /**
     * The kinds of post menu row Facebook has shown on this install, in the order they first came, so
     * the list of rows to hide shows real ones. Written by the hook, never by a person.
     */
    public static final StringSetting SEEN_POST_MENU_ITEMS =
            new StringSetting("hushfacebook_seen_post_menu_items", "");

    /**
     * 3-dot menu order (#705): the rows a person puts on top of a post's three-dot menu, then after a
     * semicolon the ones for a reel's More sheet, each list as kinds separated by commas in the order
     * picked. Rides on Post menu items' hooks. Empty, or paused, and every menu keeps Facebook's
     * order ({@link app.morphe.extension.facebook.misc.MenuOrder}).
     */
    public static final StringSetting MENU_ORDER =
            new StringSetting("hushfacebook_menu_order", "");

    /**
     * A post's three-dot menu opens whole, with the rows Facebook keeps behind More options under
     * Save post, in place of the short sheet of Save post and More options (#629). It rides on Post
     * menu items' sheet hook. Off, paused, or a build where the sheet moved, and the menu opens the
     * way Facebook sorts it.
     */
    public static final BooleanSetting FULL_POST_MENU =
            new BooleanSetting("hushfacebook_full_post_menu", FALSE);

    /**
     * A post's three-dot menu sheet turns to frosted glass: the screen behind it blurred under a
     * see-through coat of the sheet's own colour, in dark mode and light (#641,
     * {@link app.morphe.extension.facebook.navigation.GlassSheet}). It rides on Post menu items'
     * sheet hook and takes the bars' Bar opacity and Blur strength. Asked as each sheet opens, so a
     * change shows on the next one. Android 10 and newer.
     */
    public static final BooleanSetting FROSTED_POST_MENU =
            new BooleanSetting("hushfacebook_frosted_post_menu", FALSE);

    /**
     * The Menu tiles kept out of the shortcut list (#153), as the first word of each tile's deep link
     * ({@code marketplace}, {@code gaming}), separated by commas. Empty, the Menu is Facebook's own.
     */
    public static final StringSetting HIDDEN_MENU_TILES =
            new StringSetting("hushfacebook_hidden_menu_tiles", "");

    /**
     * The Menu tiles put first (#721), keyed as {@link #HIDDEN_MENU_TILES} keys them, separated by
     * commas, in the order they go above the rest. Empty, the tiles keep Facebook's order.
     */
    public static final StringSetting MENU_TILE_ORDER =
            new StringSetting("hushfacebook_menu_tile_order", "");

    /**
     * How many tiles Facebook's Menu shows above See more (#721), as digits, from 1 to
     * {@link app.morphe.extension.facebook.menu.MenuTiles#MAX_SHOWN}. Blank, Facebook picks.
     */
    public static final StringSetting MENU_TILES_SHOWN =
            new StringSetting("hushfacebook_menu_tiles_shown", "");

    /**
     * The Menu tiles Facebook has shown on this install, a {@code key=name} line each in the Menu's
     * order, so the list of tiles to hide shows this Menu's own in its words. Written by the hook,
     * never by a person.
     */
    public static final StringSetting SEEN_MENU_TILES =
            new StringSetting("hushfacebook_seen_menu_tiles", "");

    /**
     * The settings file as it stood just before the last Reset settings, which Undo the reset
     * applies, or blank when there's nothing to undo. Never in a settings file of its own.
     */
    public static final StringSetting RESET_UNDO =
            new StringSetting("hushfacebook_reset_undo", "");

    /**
     * The share sheet's Send to group button, which makes a new group chat of the people picked,
     * and its new-group row, header icon and search button. Send separately stays. Off until it's
     * turned on.
     */
    public static final BooleanSetting HIDE_SHARE_GROUP_BUTTONS =
            new BooleanSetting("hushfacebook_hide_share_group_buttons", FALSE);

    /**
     * The share sheet's row of round profile pictures of people to send the post to, and its
     * loading placeholder. The search box and the other ways to share stay. Off until it's turned on.
     */
    public static final BooleanSetting HIDE_SHARE_PEOPLE_ROW =
            new BooleanSetting("hushfacebook_hide_share_people_row", FALSE);

    /**
     * The Meta Verified offer sheet after you post, and the Meta Verified label under some posts'
     * headers. Off until it's turned on.
     */
    public static final BooleanSetting HIDE_META_VERIFIED_UPSELLS =
            new BooleanSetting("hushfacebook_hide_meta_verified_upsells", FALSE);

    /** The avatar sticker upsells in comments and Facebook's promotion slots. Off until it's turned on. */
    public static final BooleanSetting HIDE_AVATAR_UPSELLS =
            new BooleanSetting("hushfacebook_hide_avatar_upsells", FALSE);

    /**
     * Meta AI's Imagine: the Imagine me button under posts, the post composer's Imagine and Create
     * story's Imagine tile. Off until it's turned on.
     */
    public static final BooleanSetting HIDE_META_AI_IMAGINE =
            new BooleanSetting("hushfacebook_hide_meta_ai_imagine", FALSE);

    /**
     * The other Meta AI buttons the post call-to-action selector can put under a post: AI styles
     * and Meta AI's deep dive and chat starter. Off until it's turned on.
     */
    public static final BooleanSetting HIDE_META_AI_POST_BUTTONS =
            new BooleanSetting("hushfacebook_hide_meta_ai_post_buttons", FALSE);

    /**
     * The screen offering Meta's Forum app that Facebook can open as you go into a group: closed
     * before it shows, the way its own close button closes it (#636). Off until it's turned on.
     */
    public static final BooleanSetting HIDE_FORUM_OFFER =
            new BooleanSetting("hushfacebook_hide_forum_offer", FALSE);

    /**
     * Facebook Plus offers in stories (#773): holding a story in the stories row or on a profile
     * opens Facebook's usual menu, without the blurred preview asking you to unlock story
     * previews, and the story viewer's menu leaves out its Facebook Plus row. The entry point
     * resolver answers "no offer" for those two places, as it does for an account that isn't
     * offered one; nothing paid is unlocked. Off until it's turned on.
     */
    public static final BooleanSetting HIDE_STORY_SUBSCRIPTION_OFFERS =
            new BooleanSetting("hushfacebook_hide_story_subscription_offers", FALSE);

    /**
     * Meta AI in Facebook's search: the answer a results page adds on top, the Meta AI modules and
     * "Ask Meta AI" prompts among the results, and the suggestions Facebook's server sets to open in
     * Meta AI. People, groups, pages and posts stay, and so do the Meta AI button and the results
     * page's own Meta AI tab.
     */
    public static final BooleanSetting HIDE_META_AI_IN_SEARCH =
            new BooleanSetting("hushfacebook_hide_meta_ai_in_search", TRUE);

    /**
     * What you search for, from the main search bar, Reels or Watch, stops being added to your
     * Facebook search history: the recent searches store takes Facebook's own "don't add this one"
     * branch ({@link app.morphe.extension.facebook.search.SearchHistory}, #196). Searches already
     * in the history stay. Off by default.
     */
    public static final BooleanSetting DONT_SAVE_SEARCH_HISTORY =
            new BooleanSetting("hushfacebook_dont_save_search_history", FALSE);

    /**
     * Profiles and pages you open stop going into your Facebook search history, while what you
     * search for still does (#780): the two profile visit events Don't save search history keeps
     * out ({@link app.morphe.extension.facebook.search.SearchHistory#keepVisitOut}) are kept out
     * on their own, so a profile you open to watch someone's story, or a story's owner you open
     * from the story viewer, isn't added. Off by default.
     */
    public static final BooleanSetting DONT_SAVE_PROFILE_VISITS =
            new BooleanSetting("hushfacebook_dont_save_profile_visits", FALSE);

    /**
     * The Posted date filter in post search opens Facebook's own from and to month picker, with a
     * day wheel for each end, in place of the list of years
     * ({@link app.morphe.extension.facebook.search.SearchDateRange}, #279).
     * Off by default.
     */
    public static final BooleanSetting SEARCH_DATE_RANGE =
            new BooleanSetting("hushfacebook_search_date_range", FALSE);

    /**
     * The Posts chip goes back in the row over search results, after Reels, and Facebook builds it
     * like its other tabs ({@link app.morphe.extension.facebook.search.SearchPostsTab}, #339). On by
     * default: it only adds the chip Facebook stopped listing.
     */
    public static final BooleanSetting SEARCH_POSTS_TAB =
            new BooleanSetting("hushfacebook_search_posts_tab", TRUE);

    /**
     * A Videos chip goes in the row over search results, after Posts, labelled and opened through
     * Facebook's own table of tab labels like the Posts chip (#483). Off by default.
     */
    public static final BooleanSetting SEARCH_VIDEOS_TAB =
            new BooleanSetting("hushfacebook_search_videos_tab", FALSE);

    /**
     * The Meta AI chip leaves the row over search results (#667), through the same hook as the Posts
     * and Videos chips. Hide Meta AI in search leaves that chip, so this is its own switch. Off by default.
     */
    public static final BooleanSetting HIDE_META_AI_SEARCH_TAB =
            new BooleanSetting("hushfacebook_hide_meta_ai_search_tab", FALSE);

    /**
     * A Saved button at the end of the search bar opens Facebook's Saved screen
     * ({@link app.morphe.extension.facebook.search.SearchSavedButton}, #433). Off by default. The
     * button goes in as Facebook builds the bar, so turning it on takes a restart.
     */
    public static final BooleanSetting SEARCH_SAVED_BUTTON =
            new BooleanSetting("hushfacebook_search_saved_button", FALSE, true);

    /**
     * The search button at the top of a profile or Page searches that profile or Page, through the
     * scoped search Facebook builds for its own profile Search button
     * ({@link app.morphe.extension.facebook.search.ProfileSearch}, #622). Off by default. It's read
     * on each tap, so it takes no restart.
     */
    public static final BooleanSetting SEARCH_INSIDE_PROFILES =
            new BooleanSetting("hushfacebook_search_in_profiles", FALSE);

    /**
     * The group results of each page of search results go in member order, biggest first, read
     * off the line under each group's name, and a later page's groups go in among the rows of the
     * results list not yet on screen ({@link app.morphe.extension.facebook.search.GroupSearchOrder},
     * #683, #715). Off by default. It's read as each page comes in, so it takes no restart.
     */
    public static final BooleanSetting SORT_GROUP_SEARCH =
            new BooleanSetting("hushfacebook_sort_group_search", FALSE);

    /**
     * The For you section of searches Facebook suggests, on the search screen before anything is
     * typed (#80), found by the module name Facebook gives its entry. Recent searches, the search box
     * and the suggestions while typing stay. Part of Hide suggested and promoted posts, off until picked.
     */
    public static final BooleanSetting HIDE_SEARCH_FOR_YOU =
            new BooleanSetting("hushfacebook_hide_search_for_you", FALSE);

    /**
     * People you may know on the search screen before anything is typed (#80), found by the module
     * name Facebook gives its entry, the same way as For you. Recent searches, the search box and the
     * suggestions while typing stay. Part of Hide suggested and promoted posts, off until picked.
     */
    public static final BooleanSetting HIDE_SEARCH_PEOPLE_YOU_MAY_KNOW =
            new BooleanSetting("hushfacebook_hide_search_people_you_may_know", FALSE);

    /**
     * The grid of reels Facebook suggests on the search screen before anything is typed, found by the
     * module name Facebook gives its entry (Null_State_Reels_Grid), the same way as For you. Recent
     * searches, the suggestions while typing and the reels among search results stay. Part of Hide
     * suggested and promoted posts, off until picked.
     */
    public static final BooleanSetting HIDE_SEARCH_REELS =
            new BooleanSetting("hushfacebook_hide_search_reels", FALSE);

    /**
     * People you may know in the Friends tab (#600): its section header and the person rows under it,
     * found by the row type names and the header's section type. Friend requests, the friends list
     * and the Suggestions button stay. Part of Hide suggested and promoted posts, off until picked,
     * since the Friends tab is where people go to find friends.
     */
    public static final BooleanSetting HIDE_FRIENDS_TAB_PEOPLE_YOU_MAY_KNOW =
            new BooleanSetting("hushfacebook_hide_friends_tab_people_you_may_know", FALSE);

    /**
     * Push notifications Facebook types TOP_TRENDING_VIDEO or PERSONALIZED_REELS: trending videos
     * and reels it picked for you. Off by default, like every notification switch: each one drops a
     * whole kind of notification, so it's yours to turn on.
     */
    public static final BooleanSetting BLOCK_TRENDING_VIDEO_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_block_trending_video_notifications", FALSE);

    /** Push notifications Facebook types ONTHISDAY: its "On this day" memories. */
    public static final BooleanSetting BLOCK_MEMORY_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_block_memory_notifications", FALSE);

    /** Push notifications Facebook types BIRTHDAY_REMINDER: a friend's birthday is today. */
    public static final BooleanSetting BLOCK_BIRTHDAY_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_block_birthday_notifications", FALSE);

    /**
     * Push notifications Facebook types GROUP_HIGHLIGHTS, GROUP_NF_HIGHLIGHTS, PAGE_HIGHLIGHTS or
     * CREATOR_HIGHLIGHTS: digests of what happened in groups, pages and creators you follow.
     * Comments, replies and mentions in groups are other kinds and still come through.
     */
    public static final BooleanSetting BLOCK_HIGHLIGHT_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_block_highlight_notifications", FALSE);

    /** Push notifications Facebook types PYMK_EMAIL: friend suggestions. Friend requests still come through. */
    public static final BooleanSetting BLOCK_PEOPLE_YOU_MAY_KNOW_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_block_people_you_may_know_notifications", FALSE);

    /** Push notifications Facebook types PLACE_FEED_NEARBY, NEAR_SAVED_PLACE or WEATHER_NOWCAST. */
    public static final BooleanSetting BLOCK_NEARBY_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_block_nearby_notifications", FALSE);

    /**
     * Push notifications typed FB_REGISTRATION_REMINDER: "finish setting up your account" reminders
     * that keep coming to a phone already signed in. Facebook's server sends the type, which its own
     * NotificationType doesn't name, so Facebook would show them under a generic kind.
     */
    public static final BooleanSetting BLOCK_ACCOUNT_SETUP_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_block_account_setup_notifications", FALSE);

    /**
     * Push notifications Facebook types GROUP_ACTIVITY: new activity in your groups. Comments,
     * replies and mentions in groups are other kinds and still come through.
     */
    public static final BooleanSetting BLOCK_GROUP_ACTIVITY_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_block_group_activity_notifications", FALSE);

    /** Push notifications Facebook types EVENT_INVITE: invites to events. */
    public static final BooleanSetting BLOCK_EVENT_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_block_event_notifications", FALSE);

    /** Push notifications Facebook types LIVE_VIDEO or LIVE_VIDEO_EXPLICIT: someone is live. */
    public static final BooleanSetting BLOCK_LIVE_VIDEO_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_block_live_video_notifications", FALSE);

    /**
     * Push notifications Facebook types LIKE or FEEDBACK_REACTION_GENERIC: likes and reactions to
     * your posts and comments. Comments themselves are other kinds and still come through.
     */
    public static final BooleanSetting BLOCK_REACTION_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_block_reaction_notifications", FALSE);

    /**
     * The notification switches above block their kinds only between {@link #QUIET_HOURS_FROM}
     * and {@link #QUIET_HOURS_UNTIL}, and the rest of the day those kinds come through. Off by
     * default, when a switch blocks its kinds all day.
     */
    public static final BooleanSetting NOTIFICATION_QUIET_HOURS =
            new BooleanSetting("hushfacebook_notification_quiet_hours", FALSE);

    /**
     * Once a day, when Facebook starts, ask api.github.com whether a newer Hushfacebook release is
     * out, and say so on the settings screen ({@link ReleaseCheck}). It's the settings entry's own
     * switch rather than a patch's, so every build has it ({@link PatchFamily#ENTRY_SWITCHES}). Off
     * by default, and a settings file never carries it: a file shouldn't be able to put a phone
     * online.
     */
    public static final BooleanSetting CHECK_FOR_RELEASES =
            new BooleanSetting("hushfacebook_check_releases", FALSE);

    /** A launcher shortcut to Saved, added only when it won't displace an existing entry. */
    public static final BooleanSetting SAVED_SHORTCUT =
            new BooleanSetting("hushfacebook_saved_shortcut", FALSE);

    /**
     * A launcher shortcut and a Menu row to the videos you've watched, reels included (Facebook's
     * Activity log, Videos you've watched), added only when the shortcut won't displace an existing
     * entry.
     */
    public static final BooleanSetting WATCH_HISTORY_SHORTCUT =
            new BooleanSetting("hushfacebook_watch_history_shortcut", FALSE);

    /**
     * A launcher shortcut and a Menu row to your likes and reactions (Facebook's Activity log, Likes
     * and reactions), added only when the shortcut won't displace an existing entry (#677).
     */
    public static final BooleanSetting LIKES_SHORTCUT =
            new BooleanSetting("hushfacebook_likes_shortcut", FALSE);

    /**
     * A launcher shortcut and a Menu row to Facebook's own page with only stories, added only when
     * the shortcut won't displace an existing entry (#764).
     */
    public static final BooleanSetting STORIES_SHORTCUT =
            new BooleanSetting("hushfacebook_stories_shortcut", FALSE);

    /**
     * A launcher shortcut and a Menu row to Marketplace's free listings (the web's Free Stuff
     * category, which Facebook's link handler opens in Marketplace), added only when the shortcut
     * won't displace an existing entry (Discussion #52).
     */
    public static final BooleanSetting FREE_STUFF_SHORTCUT =
            new BooleanSetting("hushfacebook_free_stuff_shortcut", FALSE);

    /**
     * The Hushfacebook settings shortcut in the menu a long press on Facebook's launcher icon opens
     * ({@link SettingsEntry}). On by default, as it always was. Off, the shortcut goes at once and
     * isn't published again; the Menu row and the logo's long press still open the screen (#146).
     * Kept while paused, since it's a way back to the switch that resumes Hushfacebook.
     */
    public static final BooleanSetting SETTINGS_SHORTCUT =
            new BooleanSetting("hushfacebook_settings_shortcut", TRUE);

    /**
     * A long press on the Facebook logo opens the settings ({@link SettingsEntry}). On by default,
     * as it always was. Off, the press is Facebook's again. Kept while paused, like the shortcut.
     * Whichever of the three ways in is the last one on can't be turned off (#146).
     */
    public static final BooleanSetting SETTINGS_LOGO_PRESS =
            new BooleanSetting("hushfacebook_settings_logo_press", TRUE);

    /**
     * The Hushfacebook row at the end of Settings and privacy in Facebook's Menu
     * ({@link app.morphe.extension.facebook.menu.MenuSettingsRow}). On by default. Off, the row
     * leaves the list. Kept while paused, and never the last way in turned off (#146).
     */
    public static final BooleanSetting SETTINGS_MENU_ROW =
            new BooleanSetting("hushfacebook_settings_menu_row", TRUE);

    /**
     * The settings home shows its sections as tiles in two columns, three on a wide screen
     * ({@link CategoryGrid}), in place of a row each. A tap on a tile opens its section under the
     * tiles. Off by default. A look of this screen and nothing in Facebook, so it's kept while paused.
     */
    public static final BooleanSetting CATEGORY_GRID =
            new BooleanSetting("hushfacebook_settings_category_grid", FALSE);

    /**
     * A tap on a section on the settings home opens that section on a page of its own, with its
     * icon beside its name and chips to the other sections, as HushGram's settings do. On by
     * default. Off, the section opens in place under its row. A look of this screen and nothing in
     * Facebook, so it's kept while paused.
     */
    public static final BooleanSetting CATEGORY_OWN_PAGE =
            new BooleanSetting("hushfacebook_settings_category_own_page", TRUE);

    /**
     * Each switch on the settings screen shows its name alone, with its description behind a small
     * "?" at the end of the name ({@link DescriptionInfo}). On by default, as HushGram's are. A look
     * of this screen and nothing in Facebook, so it's kept while paused.
     */
    public static final BooleanSetting DESCRIPTIONS_BEHIND_INFO =
            new BooleanSetting("hushfacebook_settings_descriptions_behind_info", TRUE);

    /**
     * A cold start, and a return after {@link #APP_LOCK_AFTER}, ask for the phone's screen lock
     * before Facebook shows ({@link app.morphe.extension.facebook.misc.AppLock}). The settings
     * entry's own switch, so every build has it ({@link PatchFamily#ENTRY_SWITCHES}). Off by default.
     * It keeps its value while Hushfacebook is paused, see the block after {@link #APP_LOCK_AFTER}.
     */
    public static final BooleanSetting APP_LOCK =
            new BooleanSetting("hushfacebook_app_lock", FALSE);

    /**
     * A Java crash that ends the app also goes to Download/Hushfacebook as a text file
     * ({@link CrashFile}), so it can be sent with a bug report when Facebook won't open. The
     * settings entry's own switch, so every build has it ({@link PatchFamily#ENTRY_SWITCHES}). On
     * by default: the file holds only what the diagnostic report's crash section shows, redacted
     * the same way. Like the other switches it answers off while Hushfacebook is paused.
     */
    public static final BooleanSetting SAVE_CRASH_FILE =
            new BooleanSetting("hushfacebook_save_crash_file", TRUE);

    /**
     * A few seconds after you leave Facebook, its tasks leave the recent apps and its processes end
     * ({@link app.morphe.extension.facebook.misc.CloseWhenLeft}, #202). The settings entry's own
     * switch, so every build has it ({@link PatchFamily#ENTRY_SWITCHES}). Off by default: the next
     * start is a cold one, and notifications that need Facebook running can wait for it.
     */
    public static final BooleanSetting CLOSE_WHEN_LEFT =
            new BooleanSetting("hushfacebook_close_when_left", FALSE);

    /**
     * The people on Facebook's Blocking page show without their profile pictures
     * ({@link app.morphe.extension.facebook.misc.BlockedListPictures}, #361). The settings entry's
     * own switch, so every build has it ({@link PatchFamily#ENTRY_SWITCHES}). Off by default.
     */
    public static final BooleanSetting HIDE_BLOCKED_LIST_PICTURES =
            new BooleanSetting("hushfacebook_hide_blocked_list_pictures", FALSE);

    /** Show the number of people loaded on Facebook's Blocking page (#748). */
    public static final BooleanSetting BLOCKED_LIST_COUNT =
            new BooleanSetting("hushfacebook_blocked_list_count", FALSE);

    /** Review and cancel selected requests on Facebook's Sent Requests page (#746). */
    public static final BooleanSetting CANCEL_SENT_REQUESTS =
            new BooleanSetting("hushfacebook_cancel_sent_requests", FALSE);

    /**
     * An HTTP proxy Facebook's connections go through, as host:port, blank for the phone's own way
     * out ({@link InAppProxy}, #504). The settings entry's own, so every build has it, and Pause
     * leaves it be, as it does Lock Facebook. Set as each of Facebook's processes starts, so a change
     * brings up the restart row. Not a switch.
     */
    public static final StringSetting IN_APP_PROXY =
            new StringSetting("hushfacebook_in_app_proxy", "", true);

    /**
     * Opening Facebook from its icon puts a cover that counts down {@link #OPENING_PAUSE_LENGTH}
     * over its first screen ({@link app.morphe.extension.facebook.misc.OpeningPause}). The settings
     * entry's own switch, so every build has it ({@link PatchFamily#ENTRY_SWITCHES}). Off by default.
     */
    public static final BooleanSetting OPENING_PAUSE =
            new BooleanSetting("hushfacebook_opening_pause", FALSE);

    /**
     * Browsing for {@link #BREAK_AFTER} starts a break of {@link #BREAK_LENGTH} that covers Home,
     * Feeds, Video and Reels ({@link app.morphe.extension.facebook.misc.BreakTimer}). The settings
     * entry's own switch, so every build has it ({@link PatchFamily#ENTRY_SWITCHES}). Off by default.
     */
    public static final BooleanSetting TAKE_BREAKS =
            new BooleanSetting("hushfacebook_take_breaks", FALSE);

    /**
     * {@link #TAKE_BREAKS} also starts a break once {@link #BREAK_REELS} different reels (20 unless
     * picked) have each played on for three seconds, whichever comes first (#248). Counted from
     * Resume long videos' player hook, so it's in that family. Off by default.
     */
    public static final BooleanSetting BREAK_AFTER_REELS =
            new BooleanSetting("hushfacebook_break_after_reels", FALSE, Setting.parent(TAKE_BREAKS));

    /**
     * {@link #TAKE_BREAKS} also starts a break once {@link #BREAK_POSTS} different posts (30 unless
     * picked) have gone by on Home, Feeds or Most recent, whichever comes first. Counted from Hide
     * seen posts' viewport hook, whatever that switch says, so it's in that family. Off by default.
     */
    public static final BooleanSetting BREAK_AFTER_POSTS =
            new BooleanSetting("hushfacebook_break_after_posts", FALSE, Setting.parent(TAKE_BREAKS));

    /**
     * {@link #TAKE_BREAKS}'s cover offers "5 more minutes" once a break: the cover goes, and the
     * break comes back 5 minutes later with no snooze on it. The settings entry's own, like Take
     * breaks. Off by default.
     */
    public static final BooleanSetting BREAK_SNOOZE =
            new BooleanSetting("hushfacebook_break_snooze", FALSE, Setting.parent(TAKE_BREAKS));

    /**
     * A {@link #TAKE_BREAKS} break from the use time or the reels or posts count, started with this on or
     * running when it comes on, is locked until it ends: its cover offers neither "5 more minutes"
     * nor Break settings, the break rows are greyed out, Pause Hushfacebook and a settings import
     * wait, and Take breaks turned off another way doesn't end it. Daily total and Night hours aren't
     * locked. Safe mode still lifts it. The settings entry's own, like Take breaks. Off by default.
     */
    public static final BooleanSetting BREAK_LOCK =
            new BooleanSetting("hushfacebook_break_lock", FALSE, Setting.parent(TAKE_BREAKS));

    /**
     * Over the last 5 minutes before a {@link #TAKE_BREAKS} break, the browsing screen in front turns
     * gray a step a minute and a drag on it moves the page less (BreakFade). The settings entry's
     * own, like Take breaks. Off by default.
     */
    public static final BooleanSetting BREAK_FADE =
            new BooleanSetting("hushfacebook_break_fade", FALSE, Setting.parent(TAKE_BREAKS));

    /**
     * Each break {@link #BREAK_AFTER_REELS} starts lasts one more {@link #BREAK_LENGTH} than the
     * last one it started since Facebook's cold start, up to an hour. In Resume long videos' family
     * with the reel count. Off by default.
     */
    public static final BooleanSetting BREAK_REELS_LONGER =
            new BooleanSetting("hushfacebook_break_reels_longer", FALSE,
                    Setting.parentsAll(TAKE_BREAKS, BREAK_AFTER_REELS));

    /**
     * {@link #TAKE_BREAKS} also counts browsing toward {@link #BREAK_DAILY_LIMIT} a day, and once
     * it's used covers Home, Feeds, Video and Reels until local midnight. The day's count stays on
     * the phone, across restarts of Facebook and of the phone. The settings entry's own, like Take
     * breaks. Off by default.
     */
    public static final BooleanSetting BREAK_DAILY =
            new BooleanSetting("hushfacebook_break_daily", FALSE, Setting.parent(TAKE_BREAKS));

    /**
     * {@link #TAKE_BREAKS} shows today's browsing time in a small line at the top of Home, Feeds,
     * Video and Reels. It's the count {@link #BREAK_DAILY} goes by, kept while either is on, and it
     * starts over at local midnight. The line takes no touches. The settings entry's own, like Take
     * breaks. Off by default.
     */
    public static final BooleanSetting BREAK_TODAY_READOUT =
            new BooleanSetting("hushfacebook_break_today_readout", FALSE, Setting.parent(TAKE_BREAKS));

    /**
     * {@link #TAKE_BREAKS} also covers Home, Feeds, Video and Reels from the start of
     * {@link #BREAK_NIGHT_FROM} until the start of {@link #BREAK_NIGHT_UNTIL}, by the phone's clock.
     * The settings entry's own, like Take breaks. Off by default.
     */
    public static final BooleanSetting BREAK_NIGHT =
            new BooleanSetting("hushfacebook_break_night", FALSE, Setting.parent(TAKE_BREAKS));

    static {
        // The crash handler is the shared library's, which can't name this class.
        CrashFile.useSwitch(SAVE_CRASH_FILE);
    }

    /**
     * The story viewer's menu offers Save on anyone's story, and Save runs Hushfacebook's own
     * download. Off, only your own stories offer it, and it's Facebook's own save.
     */
    public static final BooleanSetting DOWNLOAD_STORIES =
            new BooleanSetting("hushfacebook_download_stories", TRUE);

    /**
     * Save photo goes on every story whose media carries a picture beside its video, not only on
     * the ones Facebook marks as made from a photo (#38). See StoryPhoto.
     */
    public static final BooleanSetting SAVE_STORY_PHOTOS =
            new BooleanSetting("hushfacebook_save_story_photos", FALSE);

    /** The reel download actions in the sidebar and More menu. */
    public static final BooleanSetting DOWNLOAD_REELS =
            new BooleanSetting("hushfacebook_download_reels", TRUE);

    /**
     * The sidebar button alone (#244). Starts on to keep the existing layout. Turning this off
     * leaves Download in More, while DOWNLOAD_REELS still enables both save entry points.
     */
    public static final BooleanSetting SHOW_REEL_DOWNLOAD_BUTTON =
            new BooleanSetting("hushfacebook_show_reel_download_button", TRUE, Setting.parent(DOWNLOAD_REELS));

    /**
     * A reel's Download, from the sidebar or More, adds the reel to a queue that saves one reel at a
     * time in the background, with Pause and Cancel (#449). Starts off, so a tap saves at once as
     * before. Every reel in the queue is one that was tapped. See ReelQueue.
     */
    public static final BooleanSetting QUEUE_REEL_SAVES =
            new BooleanSetting("hushfacebook_queue_reel_saves", FALSE, Setting.parent(DOWNLOAD_REELS));

    /**
     * A Cast button on reels, under where Download goes (#182). Its tap hands the reel to a casting
     * app the way {@link #FEED_VIDEO_CAST_BUTTON} does for feed videos. Starts off. It saves nothing,
     * so it stands apart from DOWNLOAD_REELS.
     */
    public static final BooleanSetting REEL_CAST_BUTTON =
            new BooleanSetting("hushfacebook_reel_cast_button", FALSE);

    /**
     * A Not interested button on reels (D#763), which does what Facebook's own Not interested under a
     * held reel does, one tap instead of a hold and a tap. Starts off. See ReelNotInterested.
     */
    public static final BooleanSetting REEL_NOT_INTERESTED_BUTTON =
            new BooleanSetting("hushfacebook_reel_not_interested_button", FALSE);

    /**
     * Copy caption in a reel's More sheet, which copies the reel's whole caption (#240). Starts on.
     * It saves nothing, so it stands apart from DOWNLOAD_REELS.
     */
    public static final BooleanSetting COPY_REEL_CAPTION =
            new BooleanSetting("hushfacebook_copy_reel_caption", TRUE);

    /**
     * The Download to phone item the video patch adds to the menu of a feed or Watch video. Off,
     * the menu is Facebook's own.
     */
    public static final BooleanSetting DOWNLOAD_VIDEOS =
            new BooleanSetting("hushfacebook_download_videos", FALSE);

    /**
     * Download any video's second switch: coming back to Facebook with a reel or video link
     * copied offers to download it, once per link. Off until you turn it on, and it needs
     * {@link #DOWNLOAD_VIDEOS} on too. Off, the clipboard is never read.
     */
    public static final BooleanSetting CLIPBOARD_DOWNLOAD =
            new BooleanSetting("hushfacebook_clipboard_download", FALSE);

    /**
     * Save photo in the photo viewer's menu for every photo, saved at its biggest size where
     * downloads go. Off, the item shows only where the poster allows it and saves through Facebook.
     */
    public static final BooleanSetting DOWNLOAD_PHOTOS =
            new BooleanSetting("hushfacebook_download_photos", TRUE);

    /**
     * Download any photo's second switch: Save photo in the three-dot menu of a post holding
     * photos, saving its photo, or each photo of a multi-photo post. Off until you turn it on, and
     * it needs {@link #DOWNLOAD_PHOTOS} on too.
     */
    public static final BooleanSetting POST_MENU_PHOTO_SAVE =
            new BooleanSetting("hushfacebook_post_menu_photo_save", FALSE);

    /**
     * Download any photo's third switch (#245, #248): Search photo in the three-dot menu of a post
     * holding one photo, handing that photo to the app picked in Android's chooser, such as Google
     * Lens, to look up what's in it or copy its text. Off until you turn it on, and it needs
     * {@link #DOWNLOAD_PHOTOS} on too.
     */
    public static final BooleanSetting POST_MENU_PHOTO_SEARCH =
            new BooleanSetting("hushfacebook_post_menu_photo_search", FALSE);

    /**
     * Download any photo's sixth switch (#725): a photo you open loads the biggest copy Facebook has
     * instead of one about as wide as the screen ({@link app.morphe.extension.facebook.download.FullSizePhotos}).
     * Off until you turn it on, since a bigger photo takes more data and memory. It works without
     * {@link #DOWNLOAD_PHOTOS}, for zooming in.
     */
    public static final BooleanSetting FULL_SIZE_PHOTOS =
            new BooleanSetting("hushfacebook_full_size_photos", FALSE);

    /** Ask Android which app should read one photo or a frame from the playing video (#713). */
    public static final BooleanSetting COPY_TEXT_LENS =
            new BooleanSetting("hushfacebook_copy_text_lens", FALSE);

    /**
     * Download any photo's fourth switch (#515): a long press on a photo opened full screen from a
     * Marketplace listing saves it, the biggest size the listing sends, through the same save as
     * every other photo. Off until you turn it on, and it needs {@link #DOWNLOAD_PHOTOS} on too.
     */
    public static final BooleanSetting MARKETPLACE_PHOTO_SAVE =
            new BooleanSetting("hushfacebook_marketplace_photo_save", FALSE);

    /**
     * Download any photo's fifth switch: a long press on a photo in the feed offers Copy photo,
     * which puts the photo on the clipboard ({@link app.morphe.extension.facebook.download.FeedPhotoCopy}).
     * Off until you turn it on, and it needs {@link #DOWNLOAD_PHOTOS} on too. Turned on, it works on
     * the screen the settings close onto, with no need to leave it first.
     */
    public static final BooleanSetting COPY_FEED_PHOTOS =
            new BooleanSetting("hushfacebook_copy_feed_photos", FALSE) {
                @Override
                protected void onValueChanged() {
                    app.morphe.extension.facebook.download.FeedPhotoCopy.settingsChanged();
                }
            };

    /**
     * A PDF, document or other file downloaded from a post goes to the phone's public Downloads
     * folder, where a file manager can open it ({@link app.morphe.extension.facebook.download.FileDownloads},
     * #590). Off, it stays in DownloadManager's private cache as Facebook leaves it. Starts on, as
     * the report asked: a file nobody can find helps nobody. The key never spells "downloads":
     * SettingsBackupTest plants that word in a value no settings file may carry.
     */
    public static final BooleanSetting SAVE_FILES_TO_DOWNLOADS =
            new BooleanSetting("hushfacebook_save_files_to_download_folder", TRUE);

    /**
     * Moves Download to phone and Save photo from the end of a post's three-dot menu to the start of
     * its options list (issue #151), and the post menu sheet's hook then moves them out of More
     * options to the end of the first page, above Playback speed (#603). The row under a post has no
     * room for a button, so the menu is where a post's download lives. Off until you turn it on.
     */
    public static final BooleanSetting POST_MENU_DOWNLOAD_FIRST =
            new BooleanSetting("hushfacebook_post_menu_download_first", FALSE);

    /**
     * Open in another app, a second item in the menu of a feed or Watch video that hands the video's
     * file to a player or casting app (issue #182). Off until you turn it on. Off, the menu is
     * Facebook's own (and the Download item's, if that switch is on).
     */
    public static final BooleanSetting OPEN_IN_ANOTHER_APP =
            new BooleanSetting("hushfacebook_open_in_another_app", FALSE);

    /**
     * A start from Facebook's launcher icon opens the tab in {@link #START_TAB} instead of the one
     * Facebook would choose. Notifications, links and shortcuts keep their own destination.
     */
    public static final BooleanSetting OPEN_ON_CHOSEN_TAB =
            new BooleanSetting("hushfacebook_open_on_chosen_tab", FALSE);

    /**
     * Home asks Facebook for its most recent feed where it would ask for the ranked one
     * ({@link app.morphe.extension.facebook.feed.FollowingHome}). Off by default. The Feeds tab's
     * filters keep their own feeds, and a change shows the next time Home loads its feed.
     */
    public static final BooleanSetting FOLLOWING_FEED_HOME =
            new BooleanSetting("hushfacebook_following_feed_home", FALSE);

    /**
     * Which of the Feeds tab's filters Home shows while {@link #FOLLOWING_FEED_HOME} is on. All is
     * the most recent feed. A filter Facebook's feed types don't have leaves Home on All.
     */
    public static final EnumSetting<FeedsSubtab> HOME_FEED =
            new EnumSetting<>("hushfacebook_home_feed", FeedsSubtab.ALL, Setting.parent(FOLLOWING_FEED_HOME));

    /**
     * The tab bar keeps Marketplace, Notifications and the profile or Menu tab, and a start from
     * the launcher icon opens Marketplace whatever {@link #START_TAB} says. Home with the news feed,
     * Video, Friends, Feeds, Groups, Gaming and Events go. Facebook builds the bar once, so a change
     * shows when it restarts.
     */
    public static final BooleanSetting MARKETPLACE_ONLY =
            new BooleanSetting("hushfacebook_marketplace_only", FALSE, true);

    /**
     * Like {@link #MARKETPLACE_ONLY}, with Events in Marketplace's place (#164): the tab bar keeps
     * Events, Notifications and the profile or Menu tab, and a start from the launcher icon opens
     * Events. Marketplace only wins when both are on, and this greys out under it. Facebook builds
     * the bar once, so a change shows when it restarts.
     */
    public static final BooleanSetting EVENTS_ONLY =
            new BooleanSetting("hushfacebook_events_only", FALSE, true, Setting.parentNot(MARKETPLACE_ONLY));

    /** Silences only recognized social promotions while Marketplace only is selected. */
    public static final BooleanSetting MARKETPLACE_QUIET_NOTIFICATIONS =
            new BooleanSetting("hushfacebook_marketplace_quiet_notifications", FALSE);

    /** Skip only confirmed feed warm-ups once the tab bar has applied Marketplace only. */
    public static final BooleanSetting MARKETPLACE_SKIP_FEED_PREFETCH =
            new BooleanSetting("hushfacebook_marketplace_skip_feed_prefetch", FALSE);

    /**
     * The Reels tab, which some accounts call Video, stays off the tab bar, and a start sent to
     * it by {@link #START_TAB} opens Home. Facebook builds the bar once, so a change shows when it
     * restarts. A Reels tab Facebook's own tab bar settings hide stays hidden either way.
     */
    public static final BooleanSetting HIDE_REELS_TAB =
            new BooleanSetting("hushfacebook_hide_reels_tab", FALSE, true);

    /**
     * The Reels tab, which some accounts call Video, shows no new-item dot or count
     * ({@link app.morphe.extension.facebook.navigation.ReelsTabDot}). Off or paused, Facebook's
     * count comes back when the tab bar next asks for it.
     */
    public static final BooleanSetting HIDE_REELS_TAB_DOT =
            new BooleanSetting("hushfacebook_hide_reels_tab_dot", TRUE);

    /*
     * The tabs Hide tab badges takes the dot and count off
     * ({@link app.morphe.extension.facebook.navigation.TabBadges}), each off until you pick it. The
     * tab bar asks for each count as it changes, so a change shows the next time it asks.
     */
    public static final BooleanSetting HIDE_HOME_TAB_BADGE =
            new BooleanSetting("hushfacebook_hide_home_tab_badge", FALSE);

    public static final BooleanSetting HIDE_FRIENDS_TAB_BADGE =
            new BooleanSetting("hushfacebook_hide_friends_tab_badge", FALSE);

    public static final BooleanSetting HIDE_MARKETPLACE_TAB_BADGE =
            new BooleanSetting("hushfacebook_hide_marketplace_tab_badge", FALSE);

    public static final BooleanSetting HIDE_NOTIFICATIONS_TAB_BADGE =
            new BooleanSetting("hushfacebook_hide_notifications_tab_badge", FALSE);

    public static final BooleanSetting HIDE_MENU_TAB_BADGE =
            new BooleanSetting("hushfacebook_hide_menu_tab_badge", FALSE) {
                @Override
                protected void onValueChanged() {
                    MenuBloks.SWITCHES.changed();
                }
            };

    public static final BooleanSetting HIDE_GROUPS_TAB_BADGE =
            new BooleanSetting("hushfacebook_hide_groups_tab_badge", FALSE);

    /** Every tab but Reels and the six above: Feeds, Gaming, Events, Dating and the rest. */
    public static final BooleanSetting HIDE_OTHER_TAB_BADGES =
            new BooleanSetting("hushfacebook_hide_other_tab_badges", FALSE);

    public static final BooleanSetting HIDE_TAB_SPARKLES =
            new BooleanSetting("hushfacebook_hide_tab_sparkles", FALSE);

    /**
     * Facebook's own launcher badge writers put 0 on the app icon. Notifications still arrive. A
     * change shows the next time Facebook updates the badge.
     */
    public static final BooleanSetting HIDE_APP_ICON_COUNT =
            new BooleanSetting("hushfacebook_hide_app_icon_count", FALSE);

    /*
     * The tabs Hide tabs takes off the tab bar ({@link app.morphe.extension.facebook.navigation.HiddenTabs}),
     * each off until it's picked. Facebook builds the bar once, so a change shows when it restarts.
     */
    public static final BooleanSetting HIDE_FEEDS_TAB =
            new BooleanSetting("hushfacebook_hide_feeds_tab", FALSE, true);

    public static final BooleanSetting HIDE_FRIENDS_TAB =
            new BooleanSetting("hushfacebook_hide_friends_tab", FALSE, true);

    public static final BooleanSetting HIDE_MARKETPLACE_TAB =
            new BooleanSetting("hushfacebook_hide_marketplace_tab", FALSE, true);

    public static final BooleanSetting HIDE_GROUPS_TAB =
            new BooleanSetting("hushfacebook_hide_groups_tab", FALSE, true);

    public static final BooleanSetting HIDE_GAMING_TAB =
            new BooleanSetting("hushfacebook_hide_gaming_tab", FALSE, true);

    public static final BooleanSetting HIDE_EVENTS_TAB =
            new BooleanSetting("hushfacebook_hide_events_tab", FALSE, true);

    public static final BooleanSetting HIDE_DATING_TAB =
            new BooleanSetting("hushfacebook_hide_dating_tab", FALSE, true);

    public static final BooleanSetting HIDE_PROFESSIONAL_DASHBOARD_TAB =
            new BooleanSetting("hushfacebook_hide_professional_dashboard_tab", FALSE, true);

    public static final BooleanSetting HIDE_SAVED_TAB =
            new BooleanSetting("hushfacebook_hide_saved_tab", FALSE, true);

    public static final BooleanSetting HIDE_AD_CENTER_TAB =
            new BooleanSetting("hushfacebook_hide_ad_center_tab", FALSE, true);

    public static final BooleanSetting HIDE_CREATE_TAB =
            new BooleanSetting("hushfacebook_hide_create_tab", FALSE, true);

    public static final BooleanSetting HIDE_EXPLORE_TAB =
            new BooleanSetting("hushfacebook_hide_explore_tab", FALSE, true);

    public static final BooleanSetting HIDE_JOBS_TAB =
            new BooleanSetting("hushfacebook_hide_jobs_tab", FALSE, true);

    /**
     * The order Hide tabs puts the tab bar's tabs in (#341,
     * {@link app.morphe.extension.facebook.navigation.TabOrder}): each tab's key, commas between,
     * the first tab first. Blank keeps Facebook's order. Facebook builds the bar once, so a change
     * shows when it restarts.
     */
    public static final StringSetting TAB_ORDER =
            new StringSetting("hushfacebook_tab_order", "", true);

    /**
     * The tab bar goes to the bottom of the screen on accounts Facebook gives it at the top
     * ({@link app.morphe.extension.facebook.navigation.BottomTabBar}). Facebook places the bar as
     * its main screen starts, so a change waits for a restart.
     */
    public static final BooleanSetting BOTTOM_TAB_BAR =
            new BooleanSetting("hushfacebook_bottom_tab_bar", FALSE, true);

    /**
     * The tab bar goes to the top of the screen, under the search row, as older Facebook had it
     * (#166, {@link app.morphe.extension.facebook.navigation.BottomTabBar}). Facebook places the bar
     * as its main screen starts, so a change waits for a restart. Greyed out while
     * {@link #BOTTOM_TAB_BAR} is on, which wins.
     */
    public static final BooleanSetting TOP_TAB_BAR =
            new BooleanSetting("hushfacebook_top_tab_bar", FALSE, true, Setting.parentNot(BOTTOM_TAB_BAR));

    /**
     * The tab bar at the bottom slides away while the feed scrolls down and comes back scrolling
     * up, through Facebook's own scroll-away
     * ({@link app.morphe.extension.facebook.navigation.TabBarScrollAway}). Facebook adds the bar to
     * the views that scroll away as its main screen starts, so a change waits for a restart.
     */
    public static final BooleanSetting TAB_BAR_SCROLL_AWAY =
            new BooleanSetting("hushfacebook_tab_bar_scroll_away", FALSE, true);

    /**
     * The tab bar at the bottom stays on screen while the feed scrolls, on the accounts Facebook's
     * server settings give scroll-away to. Facebook adds the bar to the views that scroll away as its
     * main screen starts, so a change waits for a restart. Greyed out while
     * {@link #TAB_BAR_SCROLL_AWAY} is on, which wins.
     */
    public static final BooleanSetting KEEP_TAB_BAR =
            new BooleanSetting("hushfacebook_keep_tab_bar", FALSE, true, Setting.parentNot(TAB_BAR_SCROLL_AWAY));

    /**
     * The top bar stays where it rests while the feed scrolls, instead of sliding away. Asked each
     * time Facebook moves it, so a change shows on the next scroll.
     */
    public static final BooleanSetting KEEP_TOP_BAR =
            new BooleanSetting("hushfacebook_keep_top_bar", FALSE);

    /**
     * A tablet or an unfolded phone gets Facebook's phone layout, so the tab bar switches work on
     * the big screen too (#149, {@link app.morphe.extension.facebook.navigation.BottomTabBar#bigScreenLayout}).
     * Facebook decides on its big screen layout as its main screen starts, so a change waits for a
     * restart.
     */
    public static final BooleanSetting PHONE_LAYOUT_ON_BIG_SCREENS =
            new BooleanSetting("hushfacebook_phone_layout_big_screens", FALSE, true);

    /**
     * A tablet or an unfolded phone gets Facebook's own tablet layout on an account Facebook's big
     * screen rollout left out (D#752, {@link app.morphe.extension.facebook.navigation.BottomTabBar#bigScreenLayout}).
     * Grayed out while {@link #PHONE_LAYOUT_ON_BIG_SCREENS} is on, which wins. Waits for a restart.
     */
    public static final BooleanSetting TABLET_LAYOUT_ON_BIG_SCREENS =
            new BooleanSetting("hushfacebook_tablet_layout_big_screens", FALSE, true,
                    Setting.parentNot(PHONE_LAYOUT_ON_BIG_SCREENS));

    /**
     * The tab bar goes away while the Reels tab is open, and the reel runs down to the bottom of the
     * screen ({@link app.morphe.extension.facebook.navigation.ReelsTabBarHidden}). Facebook pads the
     * Reels page for the bar as the page is set up, so a change waits for a restart.
     */
    public static final BooleanSetting HIDE_REELS_TAB_BAR =
            new BooleanSetting("hushfacebook_hide_reels_tab_bar", FALSE, true);

    /**
     * The thin line Facebook draws along the tab bar's edge goes on every tab (#521,
     * {@link app.morphe.extension.facebook.navigation.ReelsTabBarHidden}). Off by default. Facebook
     * restyles the bar each time a tab is selected, so a change shows on the next tab tapped.
     */
    public static final BooleanSetting HIDE_TAB_BAR_LINE =
            new BooleanSetting("hushfacebook_hide_tab_bar_line", FALSE);

    /**
     * A group's page, which Facebook opens on a screen of its own with no tab bar, gets a copy of the
     * main screen's tab bar along its bottom (#503, {@link app.morphe.extension.facebook.navigation.GroupTabBar}).
     * Off by default. Asked as each group's page comes to the front, so a change shows on the next one.
     */
    public static final BooleanSetting TAB_BAR_IN_GROUPS =
            new BooleanSetting("hushfacebook_tab_bar_in_groups", FALSE);

    /**
     * A long press on the profile tab, or the Menu tab on accounts that have it there, opens your
     * Activity log instead of Facebook's account switcher (#605,
     * {@link app.morphe.extension.facebook.navigation.ProfileTabHold}). Off by default. Asked on
     * each long press, so a change shows on the next one.
     */
    public static final BooleanSetting PROFILE_TAB_ACTIVITY_LOG =
            new BooleanSetting("hushfacebook_profile_tab_activity_log", FALSE);

    /**
     * A long press on the Home tab opens the Hushfacebook settings instead of Facebook's own long
     * press there, which works like a tap (#605,
     * {@link app.morphe.extension.facebook.navigation.HomeTabHold}). Off by default. Asked on each
     * long press, so a change shows on the next one. Paused, the press is Facebook's like the rest.
     */
    public static final BooleanSetting HOME_TAB_SETTINGS =
            new BooleanSetting("hushfacebook_home_tab_settings", FALSE);

    /**
     * A long press on the Home tab picks {@link #HIDE_POSTS_OLDER_THAN}'s age from a list over the
     * feed, and Home loads again with it (#669,
     * {@link app.morphe.extension.facebook.navigation.HomeTabAges}). With {@link #HOME_TAB_SETTINGS}
     * on too, the list's last row opens the settings. Off by default, and only offered with Hide
     * posts by words in the build. Asked on each long press, so a change shows on the next one.
     */
    public static final BooleanSetting HOME_TAB_POST_AGE =
            new BooleanSetting("hushfacebook_home_tab_post_age", FALSE);

    /**
     * The top bar and the tab bar let the feed show through, with a blur of it behind them on
     * Android 12 and newer (#124, {@link app.morphe.extension.facebook.navigation.TranslucentBars}).
     * Asked as each frame of the main screen draws, so a change shows right away. A kept tab bar is
     * the exception (#250): with it on, Facebook builds the layout that runs the pages under the bar
     * as the main screen starts, so there the change waits for a restart, and the settings page
     * shows its restart row ({@link app.morphe.extension.facebook.navigation.TabBarScrollAway#seeThroughRestartOwed}).
     */
    public static final BooleanSetting TRANSLUCENT_BARS =
            new BooleanSetting("hushfacebook_translucent_bars", FALSE);

    /**
     * How much of their own color See-through bars keep, a percent, digits only, blank for the
     * stock amount (#425, {@link app.morphe.extension.facebook.navigation.TranslucentBars#opacityPercent}).
     * Not a switch. Asked as each frame of the main screen draws.
     */
    public static final StringSetting SEE_THROUGH_OPACITY =
            new StringSetting("hushfacebook_see_through_opacity", "");

    /**
     * How strong See-through bars' blur is, a percent of the stock blur, digits only, blank for the
     * stock blur (#596, {@link app.morphe.extension.facebook.navigation.TranslucentBars#blurPercent}).
     * Not a switch. Asked as each frame of the main screen draws.
     */
    public static final StringSetting SEE_THROUGH_BLUR =
            new StringSetting("hushfacebook_see_through_blur", "");

    /**
     * Home's feed runs on up behind the status bar, where Facebook 588 paints a plain strip of the
     * top bar's color on Android 15 and newer, and that strip goes clear over the posts, or frosted
     * with See-through bars on (discussion #674, {@link app.morphe.extension.facebook.navigation.FeedReach}).
     * Off by default. Asked as each frame of the main screen draws, so a change shows right away;
     * every other tab, Reels and a paused Facebook get Facebook's own layout back.
     */
    public static final BooleanSetting FEED_BEHIND_STATUS_BAR =
            new BooleanSetting("hushfacebook_feed_behind_status_bar", FALSE);

    /**
     * A color of your own for the top bar on Home, the bar with the Facebook logo and the search
     * and Messenger buttons, as {@code #RRGGBB} (#671, {@link app.morphe.extension.facebook.navigation.TopBarColor}).
     * The strip behind the status bar above it takes it too. Blank keeps Facebook's own, and so do a
     * paused Facebook and every other tab. With See-through bars on, it keeps the Bar opacity
     * amount over the blur, as Facebook's color does. Not a switch. Asked as each frame of the main
     * screen draws, so a change shows right away. A settings file carries it.
     */
    public static final StringSetting TOP_BAR_COLOR =
            new StringSetting("hushfacebook_top_bar_color", "");

    /**
     * A second color for the top bar, as {@code #RRGGBB}, which {@link #TOP_BAR_COLOR} fades into
     * from left to right (#671). Blank keeps the first color solid, and alone it does nothing. Not
     * a switch. Asked as each frame of the main screen draws. A settings file carries it.
     */
    public static final StringSetting TOP_BAR_SECOND_COLOR =
            new StringSetting("hushfacebook_top_bar_second_color", "");

    /**
     * The tab bar at the bottom is drawn as a pill with round ends, a little smaller than the bar and
     * a few dp above the bottom of the screen (#344, {@link app.morphe.extension.facebook.navigation.RoundedTabBar}).
     * Asked as each frame of the main screen draws, so a change shows right away.
     */
    public static final BooleanSetting ROUNDED_TAB_BAR =
            new BooleanSetting("hushfacebook_rounded_tab_bar", FALSE);

    /**
     * The rounded tab bar's width as a percent of the screen's, digits only, blank for the stock
     * size (#425, {@link app.morphe.extension.facebook.navigation.RoundedTabBar#widthPercent}). Not
     * a switch. Asked as each frame of the main screen draws.
     */
    public static final StringSetting TAB_BAR_WIDTH =
            new StringSetting("hushfacebook_tab_bar_width", "");

    /**
     * How much of its height the rounded tab bar keeps, a percent, digits only, blank for all of it
     * (#425, {@link app.morphe.extension.facebook.navigation.RoundedTabBar#heightPercent}). Not a
     * switch. Asked as each frame of the main screen draws.
     */
    public static final StringSetting TAB_BAR_HEIGHT =
            new StringSetting("hushfacebook_tab_bar_height", "");

    /**
     * Glass tab bar (#596): with Rounded tab bar on, the pill gets a light rim and a soft shadow, and the
     * selected tab's spot slides over to the next tab ({@link app.morphe.extension.facebook.navigation.GlassLook}).
     * Asked as each frame of the main screen draws, so a change shows right away.
     */
    public static final BooleanSetting GLASS_TAB_BAR =
            new BooleanSetting("hushfacebook_glass_tab_bar", FALSE);

    /**
     * Run Reels behind the tab bar (#793): with {@link #TRANSLUCENT_BARS} or {@link #ROUNDED_TAB_BAR}
     * on and the tabs at the bottom, a reel's row runs under the tab bar, and a reel Facebook fits
     * inside it is set on the row's bottom edge, so it runs on behind the bar and Facebook's black band
     * goes above it ({@link app.morphe.extension.facebook.reels.ReelFill#behindTabBar}). Off by
     * default. Asked each time a player view is sized, so a change shows on the next reel.
     */
    public static final BooleanSetting REELS_BEHIND_TAB_BAR =
            new BooleanSetting("hushfacebook_reels_behind_tab_bar", FALSE);

    /**
     * Slide along the tab bar (#744): a finger that goes down on a tab and slides sideways opens each
     * tab it gets to, and the one under it when it lets go stays open
     * ({@link app.morphe.extension.facebook.navigation.TabSlide}). Read on every touch; the screen in
     * front is watched as the switch changes, so it works as soon as the settings close.
     */
    public static final BooleanSetting SLIDE_TAB_BAR =
            new BooleanSetting("hushfacebook_slide_tab_bar", FALSE) {
                @Override
                protected void onValueChanged() {
                    TabSlide.settingsChanged();
                }
            };

    /**
     * Android's status bar goes from Facebook's main screen, a swipe down from the top edge showing
     * it for a moment (#124, {@link app.morphe.extension.facebook.navigation.HiddenStatusBar}).
     * Asked as the main screen resumes, gets its focus back or lays itself out, so a change shows
     * when the settings close.
     */
    public static final BooleanSetting HIDE_STATUS_BAR =
            new BooleanSetting("hushfacebook_hide_status_bar", FALSE);

    /**
     * With the status bar hidden, the Reels tab stops below the phone's camera cutout, the notch or
     * the punch hole, instead of running up under it (#745). Off by default, which keeps the reel
     * at the top edge as before (#466). Asked each time Facebook pads the main screen for the
     * status bar, which a change of tab asks for, so a change shows on the next visit to the tab.
     */
    public static final BooleanSetting REELS_BELOW_CAMERA =
            new BooleanSetting("hushfacebook_reels_below_camera", FALSE, Setting.parent(HIDE_STATUS_BAR));

    /**
     * On a tablet or an unfolded phone, the feed and the other lists on the main screen and the
     * page screen (Menu, profiles, groups, Pages) keep to a column down the middle instead of
     * stretching edge to edge (#531, {@link app.morphe.extension.facebook.navigation.CenteredFeed}).
     * Off by default. Asked as each of those screens lays itself out, resumes or gets its focus back,
     * so a change shows when the settings close.
     */
    public static final BooleanSetting CENTER_FEED_ON_BIG_SCREENS =
            new BooleanSetting("hushfacebook_center_feed_big_screens", FALSE);

    /**
     * Center the feed on big screens' Feed column width (discussion #752): the column's width as a
     * percent of the window, from {@link app.morphe.extension.facebook.navigation.CenteredFeed#MIN_PICKED_PERCENT}
     * to {@link app.morphe.extension.facebook.navigation.CenteredFeed#MAX_PICKED_PERCENT}, never under
     * 360 dp. Blank keeps two thirds of the window, from 600 to 920 dp. Read at each check, so a
     * change shows when the settings close.
     */
    public static final StringSetting CENTER_FEED_WIDTH =
            new StringSetting("hushfacebook_center_feed_width", "");

    /**
     * In light mode the Reels tab keeps the light status bar, top bar and tab bar the other tabs
     * have, where Facebook turns them dark (#423,
     * {@link app.morphe.extension.facebook.navigation.LightReelsTabBars}). Asked each time the tab
     * is shown, so a change shows on the next visit to the Reels tab.
     */
    public static final BooleanSetting LIGHT_REELS_TAB_BARS =
            new BooleanSetting("hushfacebook_light_reels_tab_bars", FALSE);

    /**
     * In dark mode the tab bar keeps its light mode colours, so with See-through bars on it's light
     * frosted glass (#641, {@link app.morphe.extension.facebook.navigation.LightTabBar}). The Reels
     * tab's dark tab bar stays. Asked each time Facebook builds the tab bar's colours.
     */
    public static final BooleanSetting LIGHT_TAB_BAR_IN_DARK_MODE =
            new BooleanSetting("hushfacebook_light_tab_bar_in_dark_mode", FALSE);

    /**
     * The home top bar loses its Messenger button and the buttons beside it close up (#181,
     * {@link app.morphe.extension.facebook.navigation.TopBarButtons}). Facebook builds the bar as
     * the main screen starts, so a change waits for a restart.
     */
    public static final BooleanSetting HIDE_MESSENGER_BUTTON =
            new BooleanSetting("hushfacebook_hide_messenger_button", FALSE, true);

    /** The Messenger button keeps its place and loses only its unread count (#181). Shows with the next count. */
    public static final BooleanSetting HIDE_MESSENGER_COUNT =
            new BooleanSetting("hushfacebook_hide_messenger_count", FALSE);

    /**
     * The Facebook logo in the home top bar goes invisible but keeps its size, so the empty spot
     * still opens Hushfacebook settings on a long press (#181). A change waits for a restart.
     */
    public static final BooleanSetting HIDE_FACEBOOK_LOGO =
            new BooleanSetting("hushfacebook_hide_facebook_logo", FALSE, true);

    /**
     * Home's whole top bar goes, the space it took included, so the feed starts right under the
     * status bar (#781, {@link app.morphe.extension.facebook.navigation.TopBarButtons}). With the
     * tabs at the top only the bar above them goes. The bar stays when Menu or anything else of
     * Facebook's lives in it. Facebook builds the bar as the main screen starts, so a change waits
     * for a restart.
     */
    public static final BooleanSetting HIDE_TOP_BAR =
            new BooleanSetting("hushfacebook_hide_top_bar", FALSE, true);

    /**
     * The home top bar loses its Create (+) button and the buttons beside it close up (#257,
     * {@link app.morphe.extension.facebook.navigation.TopBarButtons}). A change waits for a restart.
     */
    public static final BooleanSetting HIDE_CREATE_BUTTON =
            new BooleanSetting("hushfacebook_hide_create_button", FALSE, true);

    /**
     * The home top bar loses its search button and the buttons beside it close up (#321,
     * {@link app.morphe.extension.facebook.navigation.TopBarButtons}). A change waits for a restart.
     */
    public static final BooleanSetting HIDE_SEARCH_BUTTON =
            new BooleanSetting("hushfacebook_hide_search_button", FALSE, true);

    /**
     * Facebook's own Search tab goes in the tab bar, before the last tab, and the top bar loses its
     * search button: the flag Facebook gives some accounts this layout with answers yes (#706,
     * {@link app.morphe.extension.facebook.navigation.SearchTab}). Off by default, which leaves the
     * flag as the server set it. Facebook builds the tab bar as the main screen starts, so a change
     * waits for a restart.
     */
    public static final BooleanSetting SEARCH_TAB =
            new BooleanSetting("hushfacebook_search_tab", FALSE, true);

    /**
     * With Search tab on, tapping the tab only opens it, and a second tap on it while it's open puts
     * the cursor in the search box with the keyboard up (#721). Off, the keyboard comes up each time
     * the tab opens, not only the first time as Facebook has it. Asked as the tab opens and on each tap.
     */
    public static final BooleanSetting SEARCH_TAB_KEYBOARD_ON_TAP =
            new BooleanSetting("hushfacebook_search_tab_keyboard_on_tap", FALSE, Setting.parent(SEARCH_TAB));

    /**
     * With Search tab on, the tab shows the plain magnifying glass the top bar's search button has,
     * instead of the newer search icon Facebook gives the tab (#721). Off by default. Facebook reads
     * the icon as it builds the tab bar, so a change waits for a restart.
     */
    public static final BooleanSetting SEARCH_TAB_CLASSIC_ICON =
            new BooleanSetting("hushfacebook_search_tab_classic_icon", FALSE, true, Setting.parent(SEARCH_TAB));

    /**
     * The tab bar Facebook built for its newer layout, Reels first, a Feed tab and the profile where
     * Menu was, goes back to the classic one: Home first, Reels second and Menu in the profile's place
     * (#724, {@link app.morphe.extension.facebook.navigation.ClassicTabs}). Facebook draws Home's house
     * and its logo in the top bar again once Reels isn't the first tab, and the Menu button leaves the
     * top bar once Menu is a tab. Off by default. Facebook builds the tab bar as the main screen starts,
     * so a change waits for a restart.
     */
    public static final BooleanSetting CLASSIC_TABS =
            new BooleanSetting("hushfacebook_classic_tabs", FALSE, true);

    /**
     * Classic Home and Menu tabs' Keep the profile tab (#724 follow-up): Home first and Reels second
     * as before, but the profile keeps its place on the bar and no Menu tab goes on, so Facebook
     * keeps Menu as a button in the top bar, the way accounts without the newer layout have it.
     * Off by default. Facebook builds the tab bar as the main screen starts, so a change waits for
     * a restart.
     */
    public static final BooleanSetting CLASSIC_TABS_KEEP_PROFILE =
            new BooleanSetting("hushfacebook_classic_tabs_keep_profile", FALSE, true, Setting.parent(CLASSIC_TABS));

    /**
     * Pressing and holding the top bar's search button opens Google Lens (#245,
     * {@link app.morphe.extension.facebook.search.PictureSearch}). The long press is set as the bar
     * makes the button, so turning it on waits for a restart.
     */
    public static final BooleanSetting SEARCH_WITH_PICTURE =
            new BooleanSetting("hushfacebook_search_with_picture", FALSE, true);

    /**
     * Facebook's dark mode controller answers dark whatever its own setting says
     * ({@link app.morphe.extension.facebook.theme.ForceDarkMode}), for tablets whose Facebook
     * settings have no Dark mode row. Facebook asks as each screen applies its theme, so a change
     * shows fully after a restart.
     */
    public static final BooleanSetting FORCE_DARK_MODE =
            new BooleanSetting("hushfacebook_force_dark_mode", FALSE, true);

    /**
     * While Facebook is dark, the pickers on its React Native screens (Dating's age range,
     * Marketplace's ranges) show light text, where Facebook leaves Android's near black
     * ({@link app.morphe.extension.facebook.theme.PickerText}, #806). Asked as each row draws, so a
     * change shows on the next screen opened. Starts off.
     */
    public static final BooleanSetting READABLE_PICKERS =
            new BooleanSetting("hushfacebook_readable_pickers", FALSE);

    /**
     * With the AMOLED black theme, a card, a comment or a popover takes the page's colour instead of
     * the near black that keeps its edge, and a secondary button takes an input's fill so it still
     * shows ({@link app.morphe.extension.facebook.theme.AmoledTheme}, issue #191). Facebook asks for
     * colours as each screen builds, so a change shows fully after a restart.
     */
    public static final BooleanSetting AMOLED_FLAT_CARDS =
            new BooleanSetting("hushfacebook_amoled_flat_cards", FALSE, true);

    /**
     * With the AMOLED black theme in the build, whether it runs (#704). Off, dark mode keeps
     * Facebook's own dark gray with no new patch ({@link app.morphe.extension.facebook.theme.AmoledSwitch}),
     * and light mode's Light background color still works. Its resources go back as Facebook starts,
     * so a change brings up the restart row. Starts on: picking the patch in Manager asked for the
     * theme. A pause leaves it as saved, as the theme stayed in while paused before it had a switch.
     */
    public static final BooleanSetting AMOLED_BLACK =
            new BooleanSetting("hushfacebook_amoled_black", TRUE, true);

    /**
     * With the Material You theme in the build, whether it runs (D#527). Off, Facebook keeps the
     * colours it has without the theme, AMOLED's with that one in the build, with no new patch
     * ({@link app.morphe.extension.facebook.theme.MaterialYouSwitch}). Its resources go back as
     * Facebook starts, so a change brings up the restart row. Starts on: picking the patch in
     * Manager asked for the theme.
     */
    public static final BooleanSetting MATERIAL_YOU =
            new BooleanSetting("hushfacebook_material_you", TRUE, true);

    /**
     * With the AMOLED black theme, the gap Facebook leaves between a list's rows, posts in the feed
     * among them, shows as a thin gray line instead of the page's black
     * ({@link app.morphe.extension.facebook.theme.FeedGaps}, issue #206). Rows read it as they
     * draw, so a change shows on the rows drawn after it.
     */
    public static final BooleanSetting AMOLED_FEED_GAPS =
            new BooleanSetting("hushfacebook_amoled_feed_gaps", FALSE, false);

    /**
     * With the AMOLED black theme, the dark colour its backgrounds take, as {@code #RRGGBB}, in place
     * of the one the patch's Background colour option wrote ({@link
     * app.morphe.extension.facebook.theme.AmoledTheme#load}, issue #214). Blank keeps the patch's,
     * and so does a paused Facebook. Read once as Facebook starts, so a change brings up the restart
     * row. Not a switch.
     */
    public static final StringSetting AMOLED_BACKGROUND =
            new StringSetting("hushfacebook_amoled_background", "", true);

    /**
     * With the AMOLED black theme, the light colour Facebook's light mode backgrounds take in place of
     * its white, as {@code #RRGGBB} ({@link app.morphe.extension.facebook.theme.AmoledTheme#load},
     * issue #214). Blank keeps Facebook's own, and so does a paused Facebook. Read once as Facebook
     * starts, so a change brings up the restart row. Not a switch.
     */
    public static final StringSetting AMOLED_LIGHT_BACKGROUND =
            new StringSetting("hushfacebook_amoled_light_background", "", true);

    /**
     * Words of your own at the top of Home in place of Facebook's wordmark, with the Home header text
     * patch in the build ({@link app.morphe.extension.facebook.misc.HeaderText}, #230). Blank keeps
     * the wordmark, and so does a paused Facebook. Facebook builds the header once, so a change brings
     * up the restart row. Not a switch.
     */
    public static final StringSetting HEADER_TEXT =
            new StringSetting("hushfacebook_header_text", "", true);

    /**
     * The font {@link #HEADER_TEXT}'s words draw in (#532). Bold is the one they always had. Your
     * font takes the file picked under Font file whether or not Use the system font is on. Facebook
     * builds the header once, so a change brings up the restart row.
     */
    public static final EnumSetting<HeaderFont> HEADER_TEXT_FONT =
            new EnumSetting<>("hushfacebook_header_text_font", HeaderFont.BOLD, true);

    /**
     * The name of a picture of your own for the top of Home, which takes the place of
     * {@link #HEADER_TEXT}'s words and Facebook's wordmark ({@link
     * app.morphe.extension.facebook.misc.HeaderPicture}, #230). Empty keeps the words or the
     * wordmark, and so does a paused Facebook. Only the settings screen writes it, after the shrunk
     * copy has been written to Facebook's files. It isn't a switch, and a settings file leaves it out:
     * the picture can't travel in one, and the name alone would point at nothing on another phone.
     */
    public static final StringSetting HEADER_PICTURE =
            new StringSetting("hushfacebook_header_picture", "");

    /**
     * The name of a picture of your own shown behind the Home feed, fixed while the posts scroll
     * over it ({@link app.morphe.extension.facebook.navigation.HomeFeedPicture}, #672). Empty keeps
     * Facebook's background, and so do a paused Facebook and every other tab. Only the settings
     * screen writes it, after the shrunk copy has been written to Facebook's files. Asked as each
     * frame of the main screen draws, so a change shows when these settings close. It isn't a
     * switch, and a settings file leaves it out: the picture can't travel in one, and the name alone
     * would point at nothing on another phone.
     */
    public static final StringSetting HOME_FEED_PICTURE =
            new StringSetting("hushfacebook_home_feed_picture", "");

    /**
     * The icon on the home screen and in the app drawer ({@link
     * app.morphe.extension.facebook.misc.AppIcon}, #467): the one Morphe drew when you patched, or one
     * of the patch's own. It changes once Facebook goes to the background, and a pause leaves it as
     * it is, so it isn't a switch. Like the Icon style Morphe drew, it belongs to this install, so a
     * settings file leaves it out.
     */
    public static final EnumSetting<app.morphe.extension.facebook.misc.AppIconChoice> APP_ICON =
            new EnumSetting<>("hushfacebook_app_icon", app.morphe.extension.facebook.misc.AppIconChoice.AS_PATCHED);

    /**
     * The recent apps screen shows the home screen icon on Facebook's card, in place of Facebook's
     * gray logo ({@link app.morphe.extension.facebook.misc.AppIcon#taskIcon}, #697): the icon of the
     * launcher entry that's on, so the one picked under App icon or the one Morphe drew. Off by
     * default. Read each time Facebook makes its task's description, so a change shows from the next
     * screen it opens.
     */
    public static final BooleanSetting APP_ICON_IN_RECENTS =
            new BooleanSetting("hushfacebook_recent_apps_icon", FALSE);

    /**
     * The strip some posts carry ("Are you interested in this post?", "Show less", who recently
     * commented, follow and chat suggestions) goes, and so does the room kept for it
     * ({@link app.morphe.extension.facebook.feed.PostPrompts}). A change shows on the posts drawn
     * after it.
     */
    public static final BooleanSetting HIDE_POST_PROMPTS =
            new BooleanSetting("hushfacebook_hide_post_prompts", TRUE);

    /**
     * The "Follow" link after the name in the header of posts from Pages and people you don't follow
     * goes, "Follow back" and "Following" too ({@link
     * app.morphe.extension.facebook.feed.PostPrompts#hideFollowRoute}, {@link
     * app.morphe.extension.facebook.feed.PostPrompts#followText}). Off by default. A change shows on
     * the posts drawn after it. Until #434 it also covered the Subscribe link.
     */
    public static final BooleanSetting HIDE_POST_FOLLOW_LINK =
            new BooleanSetting(SubscribeLinkSetting.FOLLOW_KEY, FALSE);

    /**
     * The "Subscribe" link after the name in the header of posts and videos from creators you can
     * subscribe to goes ({@link app.morphe.extension.facebook.feed.PostPrompts#showFollowLink}).
     * Split from {@link #HIDE_POST_FOLLOW_LINK} (#434), whose stored value it takes over once. Off by
     * default. A change shows on the posts drawn after it.
     */
    public static final BooleanSetting HIDE_POST_SUBSCRIBE_LINK =
            new SubscribeLinkSetting("hushfacebook_hide_post_subscribe_link");

    /**
     * The Join button after the group's name in the header of a post from a group you haven't joined
     * goes, and the dot before it ({@link app.morphe.extension.facebook.feed.PostPrompts#hideJoinButton},
     * #356), and so does the Join or Joined button beside a group's name on a group's reel
     * ({@link app.morphe.extension.facebook.feed.PostPrompts#reelJoinButton}, #649). Off by default.
     * A change shows on the posts drawn after it.
     */
    public static final BooleanSetting HIDE_POST_JOIN_BUTTON =
            new BooleanSetting("hushfacebook_hide_post_join_button", FALSE);

    /**
     * The X at the top of a feed post, next to its ⋯ menu, goes, and the header is drawn as for a
     * post Facebook gives no X ({@link app.morphe.extension.facebook.feed.PostPrompts#showPostX},
     * #389). The Reels row in the feed loses its X the same way
     * ({@link app.morphe.extension.facebook.feed.PostPrompts#showReelsRowX}). Off by default. A
     * change shows on the posts drawn after it.
     */
    public static final BooleanSetting HIDE_POST_X =
            new BooleanSetting("hushfacebook_hide_post_x", FALSE);

    /**
     * The numbers on a post's Like, Comment and Share buttons go and each button shows its word, as
     * on a post nobody has reacted to yet ({@link app.morphe.extension.facebook.feed.PostPrompts#hidePostCounts},
     * #180). The buttons stay where they are. Off by default. A change shows on the posts drawn after it.
     */
    public static final BooleanSetting HIDE_POST_COUNTS =
            new BooleanSetting("hushfacebook_hide_post_counts", FALSE);

    /**
     * The numbers on a post's Like, Comment and Share buttons read short, 43.8K for 43,878 and 1.2M
     * for 1,234,567 ({@link app.morphe.extension.facebook.feed.PostPrompts#postCountNumber}, #721).
     * Under 1,000 they stay Facebook's. Off by default. {@link #HIDE_POST_COUNTS} wins.
     */
    public static final BooleanSetting SHORT_POST_COUNTS =
            new BooleanSetting("hushfacebook_short_post_counts", FALSE);

    /** With {@link #SHORT_POST_COUNTS} on, a post's short numbers drop their decimal: 43K for 43,878 (#721). Off by default. */
    public static final BooleanSetting SHORT_POST_COUNTS_WHOLE =
            new BooleanSetting("hushfacebook_short_post_counts_whole", FALSE);

    /**
     * The stacked reaction faces at the end of a post's button row and the bling bar's reaction icons
     * with their count line are left undrawn, and a tap where they were still works
     * ({@link app.morphe.extension.facebook.feed.PostPrompts#hideReactionPreview}, #158). Off by default.
     * A change shows on the posts drawn after it.
     */
    public static final BooleanSetting HIDE_POST_REACTIONS =
            new BooleanSetting("hushfacebook_hide_post_reactions", FALSE);

    /**
     * With {@link #HIDE_POST_REACTIONS} on, a post's reaction count stays where Facebook draws it:
     * beside the Like button, on it, in the bling bar and on a search result's card, while the faces
     * and the names are left out (#721). Off by default, so the switch above takes the count too, as
     * it did for #483. A change shows on the posts drawn after it.
     */
    public static final BooleanSetting KEEP_REACTION_COUNT =
            new BooleanSetting("hushfacebook_keep_post_reaction_count", FALSE, Setting.parent(HIDE_POST_REACTIONS));

    /**
     * The reactions left out of the stacked faces under posts, at the top of a post's comments and on
     * comments, as a comma-separated list of codes (like, love, care, haha, wow, sad, angry): the other
     * faces close up, the counts stay Facebook's and a tap still opens the list of reactions
     * ({@link app.morphe.extension.facebook.feed.ReactionsLeftOut}, #721). Empty by default, so every
     * reaction shows. {@link #HIDE_POST_REACTIONS} wins. A change shows on the posts drawn after it.
     */
    public static final StringSetting PREVIEW_LEFT_OUT_REACTIONS =
            new StringSetting("hushfacebook_preview_left_out_reactions", "");

    /**
     * How big the faces of every reaction preview are, under posts, at the top of a post's comments
     * and on comments, in percent of Facebook's size, digits only, blank for Facebook's
     * ({@link app.morphe.extension.facebook.feed.ReactionFaceSize}, #721). Not a switch. Read as each
     * preview is made, but Home keeps the posts it already made (the S22, pass 8: comments took 150
     * at once, Home only after a cold start), so a change asks for a restart.
     */
    public static final StringSetting REACTION_FACE_SIZE =
            new StringSetting("hushfacebook_reaction_face_size", "", true);

    /**
     * The stacked reaction faces in the corner of a comment bubble are left undrawn, and a tap on them
     * still opens the list of reactions
     * ({@link app.morphe.extension.facebook.feed.PostPrompts#hideReactionPreview(boolean)}, #158). Off by
     * default. A change shows on the comments drawn after it.
     */
    public static final BooleanSetting HIDE_COMMENT_REACTIONS =
            new BooleanSetting("hushfacebook_hide_comment_reaction_preview", FALSE);

    /**
     * The number beside the reaction faces on a comment is left out, and the faces, their tap and
     * what TalkBack reads stay ({@link app.morphe.extension.facebook.feed.PostPrompts#commentReactionCount},
     * #483). Facebook's own setting for reaction counts misses comments. Off by default. A change
     * shows on the comments drawn after it.
     */
    public static final BooleanSetting HIDE_COMMENT_REACTION_COUNTS =
            new BooleanSetting("hushfacebook_hide_comment_reaction_counts", FALSE);

    /**
     * A post's stacked reaction faces leave the end of its button row and sit on its Like button,
     * right before the count ({@link app.morphe.extension.facebook.feed.LikeButtonFaces}, #541). Off
     * by default, and {@link #HIDE_POST_REACTIONS} overrules it. A change shows on the posts drawn
     * after it.
     */
    public static final BooleanSetting REACTIONS_ON_LIKE_BUTTON =
            new BooleanSetting("hushfacebook_reactions_on_like_button", FALSE);

    /**
     * With {@link #REACTIONS_ON_LIKE_BUTTON} on, a Like button with no count, on a post nobody reacted
     * to or one whose count is hidden, shows the blue Like face the counted posts show instead of
     * Facebook's plain thumb, or the viewer's own reaction once they react (#541). Off by default. A
     * change shows on the posts drawn after it.
     */
    public static final BooleanSetting LIKE_FACE_WITHOUT_COUNT =
            new BooleanSetting("hushfacebook_like_face_without_count", FALSE);

    /**
     * The friend bubbles over a post's photo or video, each a friend's picture with the reaction they
     * left, are left out, and the media is drawn as for a post nobody Facebook shows reacted to
     * ({@link app.morphe.extension.facebook.feed.PostPrompts#hideReactionBubbles}, #483). Off by
     * default. A change shows on the posts drawn after it.
     */
    public static final BooleanSetting HIDE_REACTION_BUBBLES =
            new BooleanSetting("hushfacebook_hide_reaction_bubbles", FALSE);

    /**
     * The line under a post that names who reacted ("Name and others reacted", "Name and 20 others")
     * is left out, and the bar under the post keeps whatever else it shows
     * ({@link app.morphe.extension.facebook.feed.PostPrompts#hideReactorNames}, #483). Off by
     * default. A change shows on the posts drawn after it.
     */
    public static final BooleanSetting HIDE_REACTOR_NAMES =
            new BooleanSetting("hushfacebook_hide_reactor_names", FALSE);

    /**
     * A post whose author turned comments off or limited who can comment keeps its Comment button,
     * so the comments already there can be read
     * ({@link app.morphe.extension.facebook.feed.PostPrompts#showsCommentButton}, #299). Off by
     * default. A change shows on the posts drawn after it.
     */
    public static final BooleanSetting SHOW_POST_COMMENT_BUTTON =
            new BooleanSetting("hushfacebook_show_post_comment_button", FALSE);

    /**
     * The profile picture leaves the top of posts, and the name moves over into its space
     * ({@link app.morphe.extension.facebook.feed.ProfilePictures}, #400). Off by default. Read as each
     * post's header draws.
     */
    public static final BooleanSetting HIDE_FEED_PROFILE_PICTURES =
            new BooleanSetting("hushfacebook_hide_feed_profile_pictures", FALSE);

    /**
     * The profile picture leaves comments, and the name and text move over into its space (#400). Off
     * by default. Read as each comment draws.
     */
    public static final BooleanSetting HIDE_COMMENT_PROFILE_PICTURES =
            new BooleanSetting("hushfacebook_hide_comment_profile_pictures", FALSE);

    /**
     * How big the profile picture at the top of posts is, in dp, digits only, blank for Facebook's
     * ({@link app.morphe.extension.facebook.feed.ProfilePictures}, #633). Not a switch. Read as each
     * post's header draws.
     */
    public static final StringSetting POST_PICTURE_SIZE =
            new StringSetting("hushfacebook_post_picture_size", "");

    /** The same for the picture beside comments, replies following in proportion (#633). Read as each comment draws. */
    public static final StringSetting COMMENT_PICTURE_SIZE =
            new StringSetting("hushfacebook_comment_picture_size", "");

    /**
     * Profile pictures on posts and comments drawn as rounded squares, the shape Facebook gives a
     * Page's picture, instead of circles (#633). Off by default. Read as each picture draws.
     */
    public static final BooleanSetting SQUARE_PROFILE_PICTURES =
            new BooleanSetting("hushfacebook_square_profile_pictures", FALSE);

    /**
     * The profile picture next to a reel's author leaves, and the name starts at the edge, the way
     * Facebook's own no-picture layout draws it
     * ({@link app.morphe.extension.facebook.feed.ProfilePictures#reelPictureHidden}, #633). Off by
     * default. Read as each reel's author line draws.
     */
    public static final BooleanSetting HIDE_REEL_PROFILE_PICTURES =
            new BooleanSetting("hushfacebook_hide_reel_profile_pictures", FALSE);

    /**
     * How big the profile picture next to a reel's author is, in dp, digits only, blank for
     * Facebook's (#633). Not a switch. Read as each reel's author line draws.
     */
    public static final StringSetting REEL_PICTURE_SIZE =
            new StringSetting("hushfacebook_reel_picture_size", "");

    /**
     * The profile picture next to a reel's author drawn as a rounded square, the shape Facebook gives
     * a Page's picture, with its story or LIVE ring following it, and a group reel's member picture
     * too ({@link app.morphe.extension.facebook.feed.ProfilePictures#reelPictureShape}, #633). Off by
     * default. A switch of its own, since Square profile pictures shipped for posts and comments.
     * Read as each reel's author line draws.
     */
    public static final BooleanSetting SQUARE_REEL_PROFILE_PICTURES =
            new BooleanSetting("hushfacebook_square_reel_profile_pictures", FALSE);

    /**
     * Posts you've already scrolled past stay out of the feed on later loads
     * ({@link app.morphe.extension.facebook.feed.SeenPosts}). Off by default: it remembers which
     * posts you saw, on the phone only. Posts already on screen are never touched, and a change
     * shows on the next feed load.
     */
    public static final BooleanSetting HIDE_SEEN_POSTS =
            new BooleanSetting("hushfacebook_hide_seen_posts", FALSE);

    /**
     * With {@link #HIDE_SEEN_POSTS} on, a post scrolled past shows up one more time and is hidden
     * only once it's scrolled past again (#186). Off by default, so a seen post stays out from its
     * first return.
     */
    public static final BooleanSetting SEEN_POSTS_COME_BACK_ONCE =
            new BooleanSetting("hushfacebook_seen_posts_come_back_once", FALSE, Setting.parent(HIDE_SEEN_POSTS));

    /**
     * With {@link #HIDE_SEEN_POSTS} on, a reel you played comes off the Reels viewer's later pages,
     * on the Reels tab and in the reels that follow one opened from Home, read from the same list
     * (#783). Off by default. The reel a viewer opened on and the one playing stay.
     */
    public static final BooleanSetting SEEN_POSTS_IN_REELS =
            new BooleanSetting("hushfacebook_seen_posts_in_reels", FALSE, Setting.parent(HIDE_SEEN_POSTS));

    /**
     * With {@link #SEEN_POSTS_IN_REELS} on, a reel that stays on screen about a second counts as
     * watched too, so one you swiped past after a look goes on the same list (#783). Off by default.
     */
    public static final BooleanSetting SEEN_POSTS_SWIPED_REELS =
            new BooleanSetting("hushfacebook_seen_posts_swiped_reels", FALSE, Setting.parent(SEEN_POSTS_IN_REELS));

    /**
     * How long a seen post stays hidden while {@link #HIDE_SEEN_POSTS} is on. It isn't a switch.
     * Its row is greyed out while the switch is off: the settings page enables each row by its
     * setting's availability after every change, which would otherwise undo the row's own greying.
     */
    public static final EnumSetting<SeenPosts.Keep> SEEN_POSTS_KEEP =
            new EnumSetting<>("hushfacebook_seen_posts_keep", SeenPosts.Keep.SEVEN_DAYS, Setting.parent(HIDE_SEEN_POSTS));

    /**
     * Posts come without the row of Meta AI questions Facebook adds under some of them
     * ({@link app.morphe.extension.facebook.feed.MetaAiQuestions}). A change shows on the posts
     * drawn after it.
     */
    public static final BooleanSetting HIDE_META_AI_QUESTIONS =
            new BooleanSetting("hushfacebook_hide_meta_ai_questions", TRUE);

    /**
     * Post headers keep the one line with the date instead of Facebook's rotating subtitle
     * ({@link app.morphe.extension.facebook.feed.PostDates}). A change shows on the headers drawn
     * after it.
     */
    public static final BooleanSetting KEEP_POST_DATES =
            new BooleanSetting("hushfacebook_keep_post_dates", TRUE);

    /**
     * The line under a poster's name leaves out the song the post plays (#533,
     * {@link app.morphe.extension.facebook.feed.PostDates#hideSong}), with no gap or extra dot. A
     * change shows on the headers drawn after it.
     */
    public static final BooleanSetting HIDE_POST_SONGS =
            new BooleanSetting("hushfacebook_hide_post_songs", FALSE);

    /**
     * A post's time under the poster's name ("15h", or the date) is bold like the name (#533,
     * {@link app.morphe.extension.facebook.feed.PostDates#boldTime}). A change shows on the headers
     * drawn after it.
     */
    public static final BooleanSetting BOLD_POST_TIMES =
            new BooleanSetting("hushfacebook_bold_post_times", FALSE);

    /**
     * Posts in the feed show their whole text instead of Facebook's cut with See more
     * ({@link app.morphe.extension.facebook.feed.FullPostText}). A change shows on the posts drawn
     * after it.
     */
    public static final BooleanSetting SHOW_FULL_POST_TEXT =
            new BooleanSetting(ReelCaptionSetting.FEED_KEY, FALSE);

    /**
     * A post's text shows in the regular font and size, without the bold, the bigger or smaller sizes
     * and the code font that a group post's headings and other text styles give it
     * ({@link app.morphe.extension.facebook.feed.FullPostText#plain}, #639). Italics stay. A change
     * shows on the posts drawn after it.
     */
    public static final BooleanSetting PLAIN_POST_TEXT =
            new BooleanSetting("hushfacebook_plain_post_text", FALSE);

    /**
     * How many lines a long post's text shows before See more (#497,
     * {@link app.morphe.extension.facebook.feed.FoldLongText}). Facebook's own fold until a count is
     * picked, and {@link #SHOW_FULL_POST_TEXT} on wins over it. A change shows on the posts drawn
     * after it.
     */
    public static final EnumSetting<FoldLines> FOLD_POST_TEXT =
            new EnumSetting<>("hushfacebook_fold_post_text", FoldLines.FACEBOOK);

    /**
     * How many lines a long comment shows before See more (#497), Facebook's own fold until a count
     * is picked. A change shows on the comments drawn after it.
     */
    public static final EnumSetting<FoldLines> FOLD_COMMENTS =
            new EnumSetting<>("hushfacebook_fold_comments", FoldLines.FACEBOOK);

    /**
     * How many lines a folded reel caption shows before more (#506), Facebook's own fold until a
     * count is picked. Its own choice since 0.24.0 tied it to {@link #FOLD_POST_TEXT}. A change shows
     * from the next reel.
     */
    public static final EnumSetting<FoldLines> FOLD_REEL_CAPTIONS =
            new EnumSetting<>("hushfacebook_fold_reel_captions", FoldLines.FACEBOOK);

    /**
     * Reel captions start whole instead of cut with "more" (#398, split from
     * {@link #SHOW_FULL_POST_TEXT}, whose stored value it takes over once). A change shows on the
     * reels drawn after it.
     */
    public static final BooleanSetting SHOW_FULL_REEL_CAPTIONS =
            new ReelCaptionSetting("hushfacebook_show_full_reel_captions");

    /**
     * An open reel caption sits on a dark rounded box, like subtitles (#419,
     * {@link app.morphe.extension.facebook.feed.CaptionBackdrop}). A change shows on the captions
     * drawn after it.
     */
    public static final BooleanSetting DIM_OPEN_REEL_CAPTIONS =
            new BooleanSetting("hushfacebook_dim_open_reel_captions", FALSE);

    /**
     * A folded reel caption, the one cut with "more", sits on the same dark box an open one gets
     * from {@link #DIM_OPEN_REEL_CAPTIONS} (#472,
     * {@link app.morphe.extension.facebook.feed.CaptionBackdrop}). Each switch covers its own kind,
     * so both on box every caption. A change shows on the captions drawn after it.
     */
    public static final BooleanSetting DIM_FOLDED_REEL_CAPTIONS =
            new BooleanSetting("hushfacebook_dim_folded_reel_captions", FALSE);

    /**
     * The name at the bottom of a reel, with the date line under it, sits on the caption's dark box (#490,
     * {@link app.morphe.extension.facebook.feed.CaptionBackdrop#forReelName} and
     * {@link app.morphe.extension.facebook.feed.CaptionBackdrop#forNameBlock}). Feed posts' names keep
     * Facebook's look. A change shows from the next reel.
     */
    public static final BooleanSetting DIM_REEL_NAMES =
            new BooleanSetting("hushfacebook_dim_reel_names", FALSE);

    /**
     * A name Facebook draws over a feed video, rather than above it, sits on the same dark box with the
     * date under it (#533, #490, {@link app.morphe.extension.facebook.feed.CaptionBackdrop#forReelName}).
     * A change shows on the headers drawn after it.
     */
    public static final BooleanSetting DIM_FEED_VIDEO_NAMES =
            new BooleanSetting("hushfacebook_dim_feed_video_names", FALSE);

    /**
     * A post's name that Facebook cuts short with "..." wraps onto the next lines instead (#533,
     * {@link app.morphe.extension.facebook.feed.CaptionBackdrop#nameLines}); a name that fits still
     * takes one line. A change shows on the headers drawn after it.
     */
    public static final BooleanSetting SHOW_FULL_NAMES =
            new BooleanSetting("hushfacebook_show_full_names", FALSE);

    /**
     * The same for the name at the bottom of a reel (#649,
     * {@link app.morphe.extension.facebook.feed.CaptionBackdrop#nameLines}): one Facebook cuts short
     * with "..." wraps onto the next lines. A change shows from the next reel.
     */
    public static final BooleanSetting SHOW_FULL_REEL_NAMES =
            new BooleanSetting("hushfacebook_show_full_reel_names", FALSE);

    /**
     * Names in the stories row and on an open story sit on the caption's dark box (#490,
     * {@link app.morphe.extension.facebook.feed.CaptionBackdrop#forStoryName}). A change shows the
     * next time the stories load.
     */
    public static final BooleanSetting DIM_STORY_NAMES =
            new BooleanSetting("hushfacebook_dim_story_names", FALSE);

    /**
     * How dark every dark box behind captions and names is, a percent, digits only, blank for the
     * subtitle black (#490, {@link app.morphe.extension.facebook.feed.CaptionBackdrop#darknessPercent}).
     * Not a switch. Read as each box is made.
     */
    public static final StringSetting TEXT_BOX_DARKNESS =
            new StringSetting("hushfacebook_text_box_darkness", "");

    /**
     * The dark boxes fade out past their edges instead of ending sharp (#490,
     * {@link app.morphe.extension.facebook.feed.CaptionBackdrop.SoftBox}). Read as each box is made.
     */
    public static final BooleanSetting SOFT_TEXT_BOXES =
            new BooleanSetting("hushfacebook_soft_text_boxes", FALSE);

    /**
     * A post in another language gets a Translate line under its text, and a tap sends the text to
     * Google Translate ({@link app.morphe.extension.facebook.feed.PostTranslation}). A change shows
     * on the posts drawn after it.
     */
    public static final BooleanSetting TRANSLATE_POST_LINK =
            new BooleanSetting("hushfacebook_translate_post_link", FALSE);

    /**
     * A post in another language shows translated by itself, with See original under it. Each such
     * post's text goes to Google Translate as it's drawn. Includes the line above, for the posts
     * whose answer doesn't come in time.
     */
    public static final BooleanSetting TRANSLATE_POSTS_BY_THEMSELVES =
            new BooleanSetting("hushfacebook_translate_posts_by_themselves", FALSE);

    /** The language posts are translated to, as Google Translate's code. Empty goes by the phone's language. */
    public static final StringSetting TRANSLATE_TO =
            new StringSetting("hushfacebook_translate_to", "");

    /** The languages posts stay in, as Google Translate's codes joined with commas. */
    public static final StringSetting TRANSLATE_LEAVE_ALONE =
            new StringSetting("hushfacebook_translate_leave_alone", "");

    /**
     * A post's three-dot menu gets See who shared, which opens Facebook's own list of the people
     * who shared it ({@link app.morphe.extension.facebook.feed.WhoShared}). A change shows on the
     * next menu opened.
     */
    public static final BooleanSetting SEE_WHO_SHARED =
            new BooleanSetting("hushfacebook_see_who_shared", FALSE);

    /**
     * A post with several photos or videos shows them in the row Facebook swipes through, one at a
     * time, instead of a grid ({@link app.morphe.extension.facebook.feed.PhotoCarousel}). A change
     * shows on the posts drawn after it.
     */
    public static final BooleanSetting PHOTO_CAROUSEL =
            new BooleanSetting("hushfacebook_photo_carousel", FALSE);

    /**
     * A photo or video Facebook covers with a warning someone can tap through shows right away
     * ({@link app.morphe.extension.facebook.feed.SensitiveCovers}, #768). Age limits, fact checks and
     * covers with no way past them stay. Off by default. A change shows on the posts drawn after it.
     */
    public static final BooleanSetting SKIP_SENSITIVE_COVERS =
            new BooleanSetting("hushfacebook_skip_sensitive_covers", FALSE);

    /**
     * The frame a post's photo, album or video sits in gets rounded corners
     * ({@link app.morphe.extension.facebook.feed.RoundedFeedMedia}, #690). Off by default. A change
     * shows on the posts drawn after it.
     */
    public static final BooleanSetting ROUNDED_FEED_MEDIA =
            new BooleanSetting("hushfacebook_rounded_feed_media", FALSE);

    /**
     * Posts, comments and reel captions keep the language they were written in, with Facebook's See
     * translation link under them ({@link app.morphe.extension.facebook.feed.AutoTranslation}). A
     * change shows on the posts, comments and reels drawn after it.
     */
    public static final BooleanSetting TURN_OFF_AUTO_TRANSLATION =
            new BooleanSetting("hushfacebook_turn_off_auto_translation", FALSE);

    /**
     * Posts in another language show without Facebook's See translation link under them, through the
     * same translation type ({@link app.morphe.extension.facebook.feed.AutoTranslation}, #638). With
     * the switch above on too, they keep their own text and get no link. Comments lose the link too,
     * unless {@link #TRANSLATE_EVERY_COMMENT} is on, which taps it as they load. A change shows on the
     * posts and comments drawn after it.
     */
    public static final BooleanSetting HIDE_SEE_TRANSLATION =
            new BooleanSetting("hushfacebook_hide_see_translation", FALSE);

    /**
     * Comments in another language show Facebook's translation as they load, the way a tap on See
     * translation shows it ({@link app.morphe.extension.facebook.feed.TranslateComments}, #522). A
     * change shows on the comments drawn after it.
     */
    public static final BooleanSetting TRANSLATE_EVERY_COMMENT =
            new BooleanSetting("hushfacebook_translate_every_comment", FALSE);

    /**
     * The Feeds tab opens on its posts, without the title row or the filters under it
     * ({@link app.morphe.extension.facebook.feed.FeedsHeader}). Facebook settles both as the tab is
     * built, so a change waits for a restart.
     */
    public static final BooleanSetting HIDE_FEEDS_HEADER =
            new BooleanSetting("hushfacebook_hide_feeds_header", FALSE, true);

    /**
     * Reels come without the "Are you interested in this reel?" prompt
     * ({@link app.morphe.extension.facebook.reels.ReelPrompts}) or the "To what extent does this
     * video match your interests?" survey card between them (#405,
     * {@link app.morphe.extension.facebook.reels.ReelMidCards}). A change shows on the reels built
     * after it.
     */
    public static final BooleanSetting HIDE_REEL_PROMPTS =
            new BooleanSetting("hushfacebook_hide_reel_prompts", TRUE);

    /**
     * The top folder saves go to: Movies for a video and Pictures for a photo, the default and
     * where Facebook's own saves go, or DCIM or Download for both (#42). The {@link #SAVE_FOLDER}
     * goes under it. Saves made before a change stay where they are. Like the folder, it isn't a
     * switch.
     */
    public static final EnumSetting<SaveTo> SAVE_TO =
            new EnumSetting<>("hushfacebook_save_to", SaveTo.MOVIES_AND_PICTURES);

    /**
     * The storage saves go to (#274): empty, the default, for the phone's own, or the MediaStore
     * volume name of an SD card ({@link app.morphe.extension.facebook.download.SaveStorage}). While
     * that card is out of the phone, saves go to the phone's storage. It isn't a switch, and it
     * stays out of settings files, since a card's name means nothing on another phone.
     */
    public static final StringSetting SAVE_STORAGE =
            new StringSetting("hushfacebook_save_storage", "");

    /**
     * The folder every save goes to, under the top folder {@link #SAVE_TO} names. The
     * settings row and an import keep it clean, and {@link SaveFolder#sanitize} cleans it again
     * wherever it's read, so whatever wrote the store, a save lands in one folder under each.
     * It isn't a switch, and a paused Facebook makes no Hushfacebook saves for it to steer.
     */
    public static final StringSetting SAVE_FOLDER =
            new StringSetting("hushfacebook_save_folder", SaveFolder.DEFAULT);

    /**
     * A folder inside {@link #SAVE_FOLDER} that video saves go in, or empty, the default, for the
     * save folder itself. {@link SaveFolder#subfolder} cleans it the way the save folder is cleaned,
     * so it's one folder name, never a path. It isn't a switch.
     */
    public static final StringSetting VIDEO_SUBFOLDER =
            new StringSetting("hushfacebook_video_subfolder", "");

    /** The same as {@link #VIDEO_SUBFOLDER}, for photo saves. */
    public static final StringSetting PHOTO_SUBFOLDER =
            new StringSetting("hushfacebook_photo_subfolder", "");

    /**
     * The quality a video save asks for: the best the player streams, a ceiling, or the smallest
     * file. Every save of a story, a reel or a feed video reads it when it starts, and one that
     * finds nothing at or under a ceiling takes the nearest above it. Photos always save whole.
     * Like the folder, it isn't a switch.
     */
    public static final EnumSetting<DownloadQuality> DOWNLOAD_QUALITY =
            new EnumSetting<>("hushfacebook_download_quality", DownloadQuality.BEST);

    /**
     * A reel's Download button and a feed or Watch video's Download to phone show the list of
     * qualities first, {@link #DOWNLOAD_QUALITY} checked, and the save takes the one picked for
     * itself alone (issue #448). Off by default, so a save starts at once at Download quality.
     * Every download patch has it ({@link PatchFamily#DOWNLOAD_SWITCHES}).
     */
    public static final BooleanSetting DOWNLOAD_QUALITY_ASK =
            new BooleanSetting("hushfacebook_download_quality_ask", FALSE);

    /**
     * A reel's Download button, the Download button under a post and a video's Download to phone
     * ask first, and only Continue starts the save (issue #511). Off by default, so a tap saves at
     * once. Every download patch has it ({@link PatchFamily#DOWNLOAD_SWITCHES}).
     */
    public static final BooleanSetting ASK_BEFORE_DOWNLOAD =
            new BooleanSetting("hushfacebook_download_ask_first", FALSE);

    /**
     * Video saves keep to what other apps open: H.264 video with AAC-LC or HE-AAC sound, within
     * {@link #DOWNLOAD_QUALITY}, or Facebook's single MP4 file when the manifest has no such pair.
     * The sharpest version Facebook streams is often AV1 with xHE-AAC sound, which Gallery and VLC
     * play and WhatsApp turns down (issue #11). Off by default, so a save keeps the sharpest. Every
     * download patch reads it ({@link PatchFamily#DOWNLOAD_SWITCHES}), and a paused Facebook makes
     * no Hushfacebook saves for it to steer.
     */
    public static final BooleanSetting DOWNLOAD_COMPATIBLE =
            new BooleanSetting("hushfacebook_download_compatible", FALSE);

    /**
     * With {@link #DOWNLOAD_COMPATIBLE} on, a VP9, AV1 or H.265 picture larger than the best H.264
     * one is converted to H.264 on the phone instead of the save keeping the smaller H.264 (#189).
     * Facebook often lists a reel's full size only as VP9 or AV1. Converting takes a while, so it's
     * off by default. Every download patch reads it ({@link PatchFamily#DOWNLOAD_SWITCHES}).
     */
    public static final BooleanSetting DOWNLOAD_CONVERT =
            new BooleanSetting("hushfacebook_download_convert", FALSE);

    /**
     * Saves go without the toasts that only say how a save went: Saving as it starts, Saved to as
     * it finishes, and Save canceled (issue #142). A failed save still says why, and the WhatsApp
     * warning still shows when no notification card carries it. Off by default. Every download
     * patch reads it ({@link PatchFamily#DOWNLOAD_SWITCHES}).
     */
    public static final BooleanSetting DOWNLOAD_QUIET =
            new BooleanSetting("hushfacebook_download_quiet", FALSE);

    /**
     * The name a saved video gets: {date}, {video_id}, {owner}, {owner_id} and {posted} fill in per
     * save, the last four only when the save knows them, and the default is Facebook's own FB_VID_
     * name, so nothing changes for anyone who leaves it. Photos have {@link #PHOTO_FILENAME_TEMPLATE}.
     * Cleaned like the folder wherever it's read ({@link FileNameTemplate#sanitize}), and like the
     * folder, it isn't a switch.
     */
    public static final StringSetting FILENAME_TEMPLATE =
            new StringSetting("hushfacebook_filename_template", FileNameTemplate.DEFAULT);

    /**
     * The name a saved photo gets, the same way: {date}, {photo_id}, {owner}, {owner_id} and
     * {posted}, and Facebook's own FB_IMG_ name by default. Cleaned wherever it's read
     * ({@link FileNameTemplate#sanitizePhoto}).
     */
    public static final StringSetting PHOTO_FILENAME_TEMPLATE =
            new StringSetting("hushfacebook_photo_filename_template", FileNameTemplate.PHOTO_DEFAULT);

    /**
     * What a tap on Download does for a reel or a feed or Watch video: save it here, the default,
     * or send its link to another app ({@link SendLink}, #41). Stories always save. Like the
     * quality, it isn't a switch.
     */
    public static final EnumSetting<SendLink.Action> DOWNLOAD_ACTION =
            new EnumSetting<>("hushfacebook_download_action", SendLink.Action.SAVE);

    /**
     * The app {@link #DOWNLOAD_ACTION} sends links to, by package name. Blank, or anything that
     * isn't a package name, leaves the choice to Android's chooser each time.
     */
    public static final StringSetting SEND_TO_APP =
            new StringSetting("hushfacebook_send_to_app", "");

    /**
     * The tab a start from the launcher icon opens on while {@link #OPEN_ON_CHOSEN_TAB} is on:
     * Marketplace, the one people asked for, unless it's changed. A tab this account's tab bar
     * hasn't got opens Home, which is what Facebook does with a notification about such a tab.
     * Stories isn't a tab: Facebook's page with only stories opens over Home (#764). It
     * isn't a switch, and a paused Facebook opens where it chooses.
     */
    public static final EnumSetting<StartTab> START_TAB =
            new EnumSetting<>("hushfacebook_start_tab", StartTab.MARKETPLACE);

    /**
     * The filter the Feeds tab opens on after a start from the launcher icon that
     * {@link #START_TAB} sends to Feeds (#56): All, which is whatever Facebook opens it on, unless
     * it's changed. Asked once per start, the first time the Feeds tab shows, so every filter tapped
     * after that stays as tapped. A filter this account's Feeds tab hasn't got leaves it as it
     * opened.
     */
    public static final EnumSetting<FeedsSubtab> FEEDS_SUBTAB =
            new EnumSetting<>("hushfacebook_feeds_subtab", FeedsSubtab.ALL);

    /**
     * The order comment sheets ask for while {@link #DEFAULT_COMMENT_ORDER} is on: Facebook's own
     * choice until someone picks Most relevant, Newest, All comments or Oldest, so picking the patch changes
     * nothing on its own. It isn't a switch, and a paused Facebook takes the order its servers
     * choose.
     */
    public static final EnumSetting<CommentOrder> COMMENT_ORDER =
            new EnumSetting<>("hushfacebook_comment_order", CommentOrder.FACEBOOK);

    /**
     * The quality videos start at while {@link #DEFAULT_PLAYBACK_QUALITY} is on: Facebook's own
     * choice until someone picks another, so picking the patch changes nothing on its own. It isn't
     * a switch, and a paused Facebook picks the quality itself.
     */
    public static final EnumSetting<PlaybackQuality> PLAYBACK_QUALITY =
            new EnumSetting<>("hushfacebook_playback_quality", PlaybackQuality.AUTO);

    /**
     * The quality reels start at while {@link #DEFAULT_PLAYBACK_QUALITY} is on: the same as
     * {@link #PLAYBACK_QUALITY} until someone picks one of their own, so an update changes nothing on
     * its own. It isn't a switch, and a paused Facebook picks the quality itself.
     */
    public static final EnumSetting<SurfaceQuality> REELS_PLAYBACK_QUALITY =
            new EnumSetting<>("hushfacebook_reels_playback_quality", SurfaceQuality.SAME);

    /** The quality video stories start at, the way {@link #REELS_PLAYBACK_QUALITY} is the reels'. */
    public static final EnumSetting<SurfaceQuality> STORIES_PLAYBACK_QUALITY =
            new EnumSetting<>("hushfacebook_stories_playback_quality", SurfaceQuality.SAME);

    /**
     * The quality videos start at on mobile data while {@link #DEFAULT_PLAYBACK_QUALITY} is on: the
     * same as {@link #PLAYBACK_QUALITY} until someone picks one, so an update changes nothing on its
     * own. A Reels or Stories quality of their own still wins. It isn't a switch.
     */
    public static final EnumSetting<SurfaceQuality> MOBILE_DATA_PLAYBACK_QUALITY =
            new EnumSetting<>("hushfacebook_mobile_data_playback_quality", SurfaceQuality.SAME);

    /**
     * How much of a video the player loads before it plays and keeps loaded ahead (#526,
     * {@link app.morphe.extension.facebook.media.VideoBuffer}). Facebook's own numbers until a size
     * is picked. It isn't a switch, and a paused Facebook uses its own numbers.
     */
    public static final EnumSetting<BufferSize> VIDEO_BUFFER =
            new EnumSetting<>("hushfacebook_video_buffer", BufferSize.FACEBOOK);

    /**
     * Audio delay (#696, {@link app.morphe.extension.facebook.media.AudioDelay}): plays the sound of
     * videos and reels {@link #AUDIO_DELAY_MS} later or earlier than the picture. Off by default.
     */
    public static final BooleanSetting AUDIO_DELAY = new BooleanSetting("hushfacebook_audio_delay", FALSE);

    /**
     * Audio delay's Sound delay row: how many milliseconds the sound plays after the picture, with a
     * minus sign for before it, as {@link app.morphe.extension.facebook.media.AudioDelay#clean} keeps
     * it. Blank for none. It isn't a switch.
     */
    public static final StringSetting AUDIO_DELAY_MS =
            new StringSetting("hushfacebook_audio_delay_ms", "");

    /**
     * The hour quiet hours start while {@link #NOTIFICATION_QUIET_HOURS} is on, 10 PM until someone
     * picks another. It isn't a switch.
     */
    public static final EnumSetting<QuietHour> QUIET_HOURS_FROM =
            new EnumSetting<>("hushfacebook_quiet_hours_from", QuietHour.H22);

    /** The hour quiet hours end, 7 AM until someone picks another, the way {@link #QUIET_HOURS_FROM} starts them. */
    public static final EnumSetting<QuietHour> QUIET_HOURS_UNTIL =
            new EnumSetting<>("hushfacebook_quiet_hours_until", QuietHour.H7);

    /**
     * How long Facebook may be away before a return asks for the screen lock while {@link #APP_LOCK}
     * is on. It isn't a switch.
     */
    public static final EnumSetting<AppLock.After> APP_LOCK_AFTER =
            new EnumSetting<>("hushfacebook_app_lock_after", AppLock.After.ONE_MINUTE, Setting.parent(APP_LOCK));

    /** How long {@link #OPENING_PAUSE}'s cover counts down before Open now works. It isn't a switch. */
    public static final EnumSetting<OpeningPause.Length> OPENING_PAUSE_LENGTH =
            new EnumSetting<>("hushfacebook_opening_pause_length", OpeningPause.Length.FIVE_SECONDS,
                    Setting.parent(OPENING_PAUSE));

    /**
     * Your own words at the top of {@link #OPENING_PAUSE}'s cover, in place of "Still want to open
     * Facebook?", which blank keeps ({@link OpeningPause#title}). It stays on this phone, out of
     * settings files. It isn't a switch.
     */
    public static final StringSetting OPENING_PAUSE_TITLE =
            new StringSetting("hushfacebook_opening_pause_title", "", Setting.parent(OPENING_PAUSE));

    /** How long {@link #TAKE_BREAKS} lets browsing go before a break. It isn't a switch. */
    public static final EnumSetting<BreakTimer.Use> BREAK_AFTER =
            new EnumSetting<>("hushfacebook_break_after", BreakTimer.Use.THIRTY_MINUTES,
                    Setting.parent(TAKE_BREAKS));

    /** How long a {@link #TAKE_BREAKS} break lasts. It isn't a switch. */
    public static final EnumSetting<BreakTimer.Length> BREAK_LENGTH =
            new EnumSetting<>("hushfacebook_break_length", BreakTimer.Length.FIVE_MINUTES,
                    Setting.parent(TAKE_BREAKS));

    /** How many different reels start a {@link #BREAK_AFTER_REELS} break. It isn't a switch. */
    public static final EnumSetting<BreakTimer.Reels> BREAK_REELS =
            new EnumSetting<>("hushfacebook_break_reels", BreakTimer.Reels.TWENTY,
                    Setting.parentsAll(TAKE_BREAKS, BREAK_AFTER_REELS));

    /** How many different posts start a {@link #BREAK_AFTER_POSTS} break. It isn't a switch. */
    public static final EnumSetting<BreakTimer.Posts> BREAK_POSTS =
            new EnumSetting<>("hushfacebook_break_posts", BreakTimer.Posts.THIRTY,
                    Setting.parentsAll(TAKE_BREAKS, BREAK_AFTER_POSTS));

    /** How long {@link #BREAK_DAILY} lets browsing go in a day. It isn't a switch. */
    public static final EnumSetting<BreakTimer.Daily> BREAK_DAILY_LIMIT =
            new EnumSetting<>("hushfacebook_break_daily_limit", BreakTimer.Daily.ONE_HOUR,
                    Setting.parentsAll(TAKE_BREAKS, BREAK_DAILY));

    /** The hour {@link #BREAK_NIGHT}'s cover starts. It isn't a switch. */
    public static final EnumSetting<QuietHour> BREAK_NIGHT_FROM =
            new EnumSetting<>("hushfacebook_break_night_from", QuietHour.H23,
                    Setting.parentsAll(TAKE_BREAKS, BREAK_NIGHT));

    /** The hour {@link #BREAK_NIGHT}'s cover ends. It isn't a switch. */
    public static final EnumSetting<QuietHour> BREAK_NIGHT_UNTIL =
            new EnumSetting<>("hushfacebook_break_night_until", QuietHour.H6,
                    Setting.parentsAll(TAKE_BREAKS, BREAK_NIGHT));

    static {
        // The lock guards the phone's owner rather than changing Facebook, so no pause opens it: not
        // the Pause switch, not the marker file someone could leave over USB, and not the safe mode
        // a few quick crashes can turn on. Its own switch, behind the lock, is the only way off.
        // Here, after both fields, since a static block runs in the order it's written.
        Setting.keepWhenPaused(APP_LOCK, APP_LOCK_AFTER);
        // The launcher shortcut, the logo's long press and the Menu row are ways back to the settings
        // screen, where a pause is lifted, so a pause neither brings them back nor takes them away (#146).
        Setting.keepWhenPaused(SETTINGS_SHORTCUT, SETTINGS_LOGO_PRESS, SETTINGS_MENU_ROW);
        // Tiles and the info button change how this screen looks, never Facebook, so a pause leaves them.
        Setting.keepWhenPaused(CATEGORY_GRID, CATEGORY_OWN_PAGE, DESCRIPTIONS_BEHIND_INFO);
        // The home screen icon is how Facebook is found, like the one Morphe drew, which a pause
        // leaves too (#467).
        Setting.keepWhenPaused(APP_ICON);
    }

    /**
     * How large Facebook's text is, as a share of the phone's font size ({@link TextSize}). It
     * isn't a switch: 100% is Facebook as it ships, which is also what a paused Facebook reads.
     * The settings entry carries it, so every build has it. Its row says to restart, so a change
     * brings up the restart row.
     */
    public static final EnumSetting<TextSize.Scale> TEXT_SIZE =
            new EnumSetting<>("hushfacebook_text_size", TextSize.Scale.P100, true);

    /**
     * Text size on the Reels tab ({@link ReelsTextSize}, #649): the Reels tab's own share of the
     * phone's font size, or Text size's. It isn't a switch: Same as Text size leaves Facebook's
     * resources alone, and it's what a paused Facebook reads. It's read as the Reels tab first
     * asks for its resources, so its row says to restart and a change brings up the restart row.
     */
    public static final EnumSetting<ReelsTextSize.Size> REELS_TEXT_SIZE =
            new EnumSetting<>("hushfacebook_reels_text_size", ReelsTextSize.Size.SAME, true);

    /**
     * Refresh rate ({@link RefreshRate}, #480): the display mode Facebook's windows ask for, the
     * screen's highest or a fixed rate it offers. It isn't a switch: Facebook's is what it ships
     * with, and what a paused Facebook reads. The settings entry carries it, so every build has it,
     * and a change shows as the next Facebook screen comes back.
     */
    public static final EnumSetting<RefreshRate.Rate> REFRESH_RATE =
            new EnumSetting<>("hushfacebook_refresh_rate", RefreshRate.Rate.FACEBOOK);

    /**
     * Mark new settings ({@link NewRowDots}, #16): how long the dot beside a setting an update added
     * stays, from none to 7 days after its page was first opened. Until that page is left by
     * default, as the dot always worked. The settings entry carries it, so every build has it.
     */
    public static final EnumSetting<NewRowMark> NEW_ROW_MARK =
            new EnumSetting<>("hushfacebook_new_row_mark", NewRowMark.ONE_VISIT);

    /**
     * The colour that stands in for Facebook's blue on links, buttons, switches and the selected
     * tab ({@link AccentColor}), with the Accent color patch in the build. Facebook blue is Facebook
     * as it ships, which is also what a paused Facebook reads. Not a switch. Screens pick their
     * colours as they build, so a change brings up the restart row.
     */
    public static final EnumSetting<AccentColor.Preset> ACCENT_COLOR =
            new EnumSetting<>("hushfacebook_accent_color", AccentColor.Preset.FACEBOOK, true);

    /**
     * The color the Accent color row's Custom choice uses (#355), as {@code #RRGGBB}. Blank means none
     * picked yet, and Custom then keeps Facebook's blue. A settings file carries it. Screens pick
     * their colours as they build, so a change brings up the restart row. Not a switch.
     */
    public static final StringSetting ACCENT_CUSTOM =
            new StringSetting("hushfacebook_accent_custom", "", true);

    /**
     * With an accent picked in {@link #ACCENT_COLOR}, the verified mark beside a name takes it too,
     * where FDS draws the mark from its verified badge tokens ({@link AccentColor}, #721). Off by
     * default: the mark stays Facebook's blue. Screens pick their colours as they build, so a change
     * brings up the restart row.
     */
    public static final BooleanSetting ACCENT_VERIFIED_BADGE =
            new BooleanSetting("hushfacebook_accent_verified_badge", FALSE, true);

    /**
     * An emoji, or a few characters, drawn after the Facebook logo at the top of Home in their own
     * colors (#360), with the Home header text patch in the build ({@link
     * app.morphe.extension.facebook.misc.HeaderText}). Blank is off, and so is a paused Facebook.
     * Facebook builds the header once, so a change brings up the restart row. A settings file carries
     * it. Not a switch.
     */
    public static final StringSetting LOGO_EMOJI =
            new StringSetting("hushfacebook_logo_emoji", "", true);

    /**
     * The colour the count badges on the tabs take ({@link app.morphe.extension.facebook.theme.MarkColors}),
     * as {@code #RRGGBB}, issue #263. Blank keeps Facebook's red, and so does a paused Facebook. Screens
     * pick their colours as they build, so a change brings up the restart row. Not a switch.
     */
    public static final StringSetting BADGE_COLOR = new StringSetting("hushfacebook_badge_color", "", true);

    /** The colour the Facebook logo at the top of Home takes, the same way. Blank keeps Facebook's blue. */
    public static final StringSetting LOGO_COLOR = new StringSetting("hushfacebook_logo_color", "", true);

    /** The colour of the selected tab's icon and the line over it, the same way (#297). Blank keeps Facebook's own. */
    public static final StringSetting TAB_COLOR = new StringSetting("hushfacebook_tab_color", "", true);

    /**
     * Messenger badge color (#721): a color code for the count badge on the Messenger button at the
     * top of Home, over Badge color's. Blank keeps the badge the tabs' color.
     */
    public static final StringSetting MESSENGER_BADGE_COLOR = new StringSetting("hushfacebook_messenger_badge_color", "", true);

    /**
     * Text and splash colors (#721): the colour of a feed post's text
     * ({@link app.morphe.extension.facebook.theme.TextColors}), as {@code #RRGGBB}. Blank keeps
     * Facebook's own, and so does a paused Facebook. Posts take it as they're built, so a change
     * brings up the restart row. Not a switch.
     */
    public static final StringSetting POST_TEXT_COLOR = new StringSetting("hushfacebook_post_text_color", "", true);

    /** The colour of the name at the top of a feed post, the same way. Blank keeps Facebook's own. */
    public static final StringSetting NAME_COLOR = new StringSetting("hushfacebook_name_color", "", true);

    /** The colour of the names under the stories row, the same way. Blank keeps Facebook's own. */
    public static final StringSetting STORY_NAME_COLOR = new StringSetting("hushfacebook_story_name_color", "", true);

    /** The colour of the Like, Comment and Share labels under a post, the same way. Blank keeps Facebook's own. */
    public static final StringSetting BUTTON_COLOR = new StringSetting("hushfacebook_button_color", "", true);

    /** The colour of a post's reaction, comment and share counts, the same way. Blank keeps Facebook's own. */
    public static final StringSetting COUNT_COLOR = new StringSetting("hushfacebook_count_color", "", true);

    /** The colour of the logo Facebook draws while it starts, the same way. Blank keeps Facebook's blue. */
    public static final StringSetting SPLASH_LOGO_COLOR = new StringSetting("hushfacebook_splash_logo_color", "", true);

    /**
     * Where {@link #USE_SYSTEM_FONT} takes its font from: empty for the phone's own, or the name of
     * the font file picked in the settings, whose copy sits in Facebook's files
     * ({@link app.morphe.extension.facebook.font.FontFile}). Only the settings screen writes it,
     * after the copy has passed its checks. It isn't a switch, and a settings file leaves it out:
     * the font can't travel in one, and the name alone would point at nothing on another phone.
     */
    public static final StringSetting FONT_SOURCE =
            new StringSetting("hushfacebook_font_source", "");

    /**
     * The name of the emoji font file {@link #USE_SYSTEM_EMOJI} draws in, or empty for the phone's
     * own emoji. Its copy sits in Facebook's files, and like {@link #FONT_SOURCE} only the settings
     * screen writes it and a settings file leaves it out.
     */
    public static final StringSetting EMOJI_FONT_SOURCE =
            new StringSetting("hushfacebook_emoji_font_source", "");
}
