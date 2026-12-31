/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/hushfeed (GPL-3.0).
 */
package app.morphe.extension.facebook.settings;

import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.breakAfterRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.breakDailyRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.breakLengthRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.breakNightRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.breakPostsRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.breakReelsRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.category;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.commentOrderRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.commentsHeightRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.feedsSubtabRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.foldCommentsRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.foldPostsRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.groupOrderRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.holdReactionRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.homeFeedRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.postAgeRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.info;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.pauseLengthRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.pauseTitleRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.reactionCeilingRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.seenKeepRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.startTabRow;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.subheading;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.toggle;
import static app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment.translateToRow;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;
import android.text.TextUtils;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import app.morphe.extension.facebook.comments.CommentSheetOptions;
import app.morphe.extension.facebook.feed.FeedTypeNames;
import app.morphe.extension.facebook.feed.HiddenTally;
import app.morphe.extension.facebook.feed.PostDates;
import app.morphe.extension.facebook.feed.ReactionsLeftOut;
import app.morphe.extension.facebook.feed.SeenPosts;
import app.morphe.extension.facebook.feed.TranslateLanguages;
import app.morphe.extension.facebook.misc.BreakTimer;
import app.morphe.extension.facebook.misc.PostMenuItems;
import app.morphe.extension.facebook.navigation.MarketplaceOnly;
import app.morphe.extension.facebook.profile.LocalProfileCounts;
import app.morphe.extension.facebook.profile.OldPostsCleanup;
import app.morphe.extension.facebook.settings.SettingsRows.Row;
import app.morphe.extension.facebook.stories.StoryPriorities;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * The category pages for the feed: Opening Facebook, News feed, Stories, and Comments and writing. Each method adds its section to the page
 * {@link HushfacebookPreferenceFragment#initialize} builds, and leaves it out when the build has none of
 * its patches, but for the sections every build has.
 */
@SuppressWarnings("deprecation")
final class FeedPages {
    /** The key of the line that says until when a break is locked. */
    static final String LOCKED_LINE = "note_breaks_locked";

    private FeedPages() {
    }

    /**
     * Opening Facebook: the opening pause, breaks, Marketplace only, the tab Facebook opens on, and
     * the feed Home loads. Every build has the section, since the pause and breaks are the settings
     * entry's own.
     */
    static void opening(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        // First: it's what happens before anything the other rows change comes on screen.
        PreferenceCategory opening = category(screen, L10n.t("Opening Facebook"));
        // The length and the title follow the switch and are greyed out until it's on, as the seen posts time is.
        SwitchPreference pause = toggle(context, Settings.OPENING_PAUSE,
                L10n.t("Opening Facebook from its icon shows a short countdown first, so you can change your mind. "
                        + "Links, notifications and shares open it straight away, and so does coming back within a minute."));
        Preference pauseLength = pauseLengthRow(context);
        Preference pauseTitle = pauseTitleRow(context);
        pauseLength.setEnabled(Settings.OPENING_PAUSE.savedValue());
        pauseTitle.setEnabled(Settings.OPENING_PAUSE.savedValue());
        pause.setOnPreferenceChangeListener((preference, value) -> {
            pauseLength.setEnabled(Boolean.TRUE.equals(value));
            pauseTitle.setEnabled(Boolean.TRUE.equals(value));
            return true;
        });
        opening.addPreference(pause);
        opening.addPreference(pauseLength);
        opening.addPreference(pauseTitle);
        // Take breaks (#248), the settings entry's own too, with its two lists following its switch.
        SwitchPreference breaks = toggle(context, Settings.TAKE_BREAKS,
                L10n.t("After the time you pick on Home, Feeds, Video and Reels, they're covered for a break. "
                        + "Chats, your profile and the Menu still work, and time away as long as a break counts as one."));
        Preference breakAfter = breakAfterRow(context);
        Preference breakLength = breakLengthRow(context);
        // A locked break greys the rows that start and shape a break until it ends (Lock breaks), and says when.
        String lockedUntil = BreakTimer.lockedUntil(context);
        if (lockedUntil != null) {
            Row locked = new Row(context);
            locked.setKey(LOCKED_LINE);
            locked.setTitle(L10n.f("Your break is locked until %1$s.", lockedUntil));
            locked.setSummary(L10n.t("Take breaks and the greyed-out rows under it unlock then, and so do Pause Hushfacebook and "
                    + "Import settings."));
            locked.setSelectable(false);
            opening.addPreference(locked);
            breaks.setEnabled(false);
        }
        boolean breaksOn = Settings.TAKE_BREAKS.savedValue() && lockedUntil == null;
        breakAfter.setEnabled(breaksOn);
        breakLength.setEnabled(breaksOn);
        breaks.setOnPreferenceChangeListener((preference, value) -> {
            breakAfter.setEnabled(Boolean.TRUE.equals(value));
            breakLength.setEnabled(Boolean.TRUE.equals(value));
            // The screen under the settings stays resumed, so nothing else would start or end the count.
            BreakTimer.switched();
            return true;
        });
        opening.addPreference(breaks);
        opening.addPreference(breakAfter);
        opening.addPreference(breakLength);
        opening.addPreference(toggle(context, Settings.BREAK_SNOOZE,
                L10n.t("Adds a 5 more minutes button to the break screen. It works once per break, and the break "
                        + "then comes back at full length."))
                .needs(Settings.TAKE_BREAKS));
        Preference lock = toggle(context, Settings.BREAK_LOCK,
                L10n.t("Once a break from your time, your reels or your posts starts, it can't be cut short. "
                        + "The break screen loses 5 more minutes and Break settings, and these rows, Pause Hushfacebook and Import settings wait "
                        + "until it ends. Daily total and Night hours aren't locked."))
                .needs(Settings.TAKE_BREAKS);
        lock.setOnPreferenceChangeListener((preference, value) -> {
            // The screen under the settings stays resumed, so a break under way locks at once.
            BreakTimer.switched();
            return true;
        });
        opening.addPreference(lock);
        Preference fade = toggle(context, Settings.BREAK_FADE,
                L10n.t("Over the last 5 minutes before a break, Home, Feeds, Video and Reels turn gray a step at a time "
                        + "and scrolling slows, so the break doesn't come all at once. The break still comes on time."))
                .needs(Settings.TAKE_BREAKS);
        fade.setOnPreferenceChangeListener((preference, value) -> {
            // The screen under the settings stays resumed, so the fade goes at once when this goes off.
            BreakTimer.switched();
            return true;
        });
        opening.addPreference(fade);
        // A day's total and night hours put up the same cover, each with its lists after its switch,
        // greyed out by the shared page while either switch above them is off.
        opening.addPreference(toggle(context, Settings.BREAK_DAILY,
                L10n.t("Once you've browsed Home, Feeds, Video and Reels for the time you pick in a day, they're covered "
                        + "until midnight. The day's count stays on this phone, even when Facebook or the phone restarts."))
                .needs(Settings.TAKE_BREAKS));
        opening.addPreference(breakDailyRow(context));
        Preference today = toggle(context, Settings.BREAK_TODAY_READOUT,
                L10n.t("A small line on Home, Feeds, Video and Reels shows how long you've browsed them today. "
                        + "It's the count Daily total uses, and it starts over at midnight."))
                .needs(Settings.TAKE_BREAKS);
        today.setOnPreferenceChangeListener((preference, value) -> {
            // The screen under the settings stays resumed, so the line comes and goes at once.
            BreakTimer.switched();
            return true;
        });
        opening.addPreference(today);
        opening.addPreference(toggle(context, Settings.BREAK_NIGHT,
                L10n.t("Home, Feeds, Video and Reels are covered between the two hours you pick, by your phone's clock."))
                .needs(Settings.TAKE_BREAKS));
        opening.addPreference(breakNightRow(context, true));
        opening.addPreference(breakNightRow(context, false));
        if (build.contains(PatchFamily.RESUME_LONG_VIDEOS)) {
            // Reels are counted from that family's player hook.
            opening.addPreference(toggle(context, Settings.BREAK_AFTER_REELS,
                    L10n.t("A break also starts once you've watched the number of reels you pick, if that comes first. "
                            + "A reel counts once it's played for 3 seconds, and ads and live videos don't count."))
                    .needs(Settings.TAKE_BREAKS));
            // Greyed out by the shared page while either switch above is off.
            opening.addPreference(breakReelsRow(context));
            opening.addPreference(toggle(context, Settings.BREAK_REELS_LONGER,
                    L10n.t("Each break the reels start lasts one more break length than the last, up to an hour. "
                            + "Closing Facebook all the way starts it over."))
                    .needs(Settings.TAKE_BREAKS, Settings.BREAK_AFTER_REELS));
        }
        if (build.contains(PatchFamily.SEEN_POSTS)) {
            // Posts are counted from that family's viewport hook, whatever Hide seen posts says.
            opening.addPreference(toggle(context, Settings.BREAK_AFTER_POSTS,
                    L10n.t("A break also starts once you've scrolled past the number of posts you pick on Home or Feeds, "
                            + "if that comes first. Each post counts once, and reels and stories don't count."))
                    .needs(Settings.TAKE_BREAKS));
            opening.addPreference(breakPostsRow(context));
        }
        if (build.contains(PatchFamily.MARKETPLACE_ONLY)) {
            // Facebook builds the tab bar once, and the hook is asked then and not again.
            opening.addPreference(toggle(context, Settings.MARKETPLACE_ONLY, ""));
            opening.addPreference(toggle(context, Settings.MARKETPLACE_QUIET_NOTIFICATIONS,
                    L10n.t("While Marketplace only is on, silences video suggestions, memories, birthdays and friend "
                            + "suggestions. Messages and trading updates still arrive.")));
            opening.addPreference(toggle(context, Settings.MARKETPLACE_SKIP_FEED_PREFETCH,
                    L10n.t("While Marketplace only is on, loads less of the feed in the background. Some loading still happens "
                            + "at startup.")));
            // After Marketplace only's own two rows, so they sit under the switch they follow.
            opening.addPreference(toggle(context, Settings.EVENTS_ONLY, ""));
            Row regular = new Row(context);
            regular.actsAtOnce = true;
            regular.setKey("action_regular_facebook");
            regular.setTitle(L10n.t("Return to regular Facebook"));
            regular.setSummary(L10n.t("Restore the normal tabs at the next restart. Your other settings stay saved."));
            regular.setOnPreferenceClickListener(ignored -> {
                if (Settings.MARKETPLACE_ONLY.save(false) && Settings.EVENTS_ONLY.save(false)) {
                    page.refreshSwitches();
                    Utils.showToastLong(MarketplaceOnly.state() == MarketplaceOnly.State.RESTART_NEEDED
                            ? L10n.t("Marketplace and Events only are off. Restart Facebook.")
                            : L10n.t("Marketplace only and Events only are off."));
                } else {
                    Utils.showToastLong(L10n.t("Couldn't save the change. Try again."));
                }
                return true;
            });
            opening.addPreference(regular);
        }
        if (build.contains(PatchFamily.START_TAB)) {
            opening.addPreference(toggle(context, Settings.OPEN_ON_CHOSEN_TAB,
                    L10n.t("Choose where Facebook opens from its icon. Notifications and links still open their destination.")));
            opening.addPreference(startTabRow(context));
            opening.addPreference(feedsSubtabRow(context));
        }
        if (build.contains(PatchFamily.FOLLOWING_HOME)) {
            // Home asks for its feed each time it loads one, so no restart is needed.
            SwitchPreference following = toggle(context, Settings.FOLLOWING_FEED_HOME,
                    L10n.t("Home shows the newest posts from friends, groups and Pages you follow, like All in the Feeds tab, "
                            + "or the filter you pick below. The Feeds tab's filters don't change. "
                            + "Facebook may leave the Reels row out of this feed."));
            // The feed choice follows the switch and is greyed out until it's on, as the seen posts time is.
            Preference homeFeed = homeFeedRow(context);
            homeFeed.setEnabled(Settings.FOLLOWING_FEED_HOME.savedValue());
            following.setOnPreferenceChangeListener((preference, value) -> {
                homeFeed.setEnabled(Boolean.TRUE.equals(value));
                return true;
            });
            opening.addPreference(following);
            opening.addPreference(homeFeed);
        }
    }

    /**
     * Each time [page] comes up, and again when the locked break it shows should be over: the line
     * saying until when goes then, and the rows it greyed work again.
     */
    static void unlockWhenOver(HushfacebookPreferenceFragment page) {
        Preference line = page.isAdded() ? page.findPreference(LOCKED_LINE) : null;
        if (line == null) return;
        long left = BreakTimer.lockedForMs(line.getContext());
        if (left > 0) {
            WeakReference<HushfacebookPreferenceFragment> open = new WeakReference<>(page);
            Utils.runOnMainThreadDelayed(() -> {
                HushfacebookPreferenceFragment shown = open.get();
                if (shown != null) unlockWhenOver(shown);
            }, left);
            return;
        }
        PreferenceGroup group = line.getParent();
        if (group != null) group.removePreference(line);
        page.refreshSwitches();
    }

    /** News feed: the ads, suggestions, prompts and words the feed can leave out. */
    static void newsFeed(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        if (build.contains(PatchFamily.SPONSORED_POSTS) || build.contains(PatchFamily.SUGGESTED_POSTS)
                || build.contains(PatchFamily.STORIES_TRAY) || build.contains(PatchFamily.FEED_REELS)
                || build.contains(PatchFamily.RETURN_REFRESH)
                || build.contains(PatchFamily.AI_DETECTED_POSTS)
                || build.contains(PatchFamily.SPONSORED_PROFILE_POSTS)
                || build.contains(PatchFamily.PROFILE_NOTES)
                || build.contains(PatchFamily.LOCAL_PROFILE_COUNTS)
                || build.contains(PatchFamily.FRIEND_LIST)
                || build.contains(PatchFamily.DELETE_OWN_POSTS)
                || build.contains(PatchFamily.POST_ACTION_BUTTONS)
                || build.contains(PatchFamily.AFFILIATE_LINKS)
                || build.contains(PatchFamily.POST_WORDS)
                || build.contains(PatchFamily.POST_PROMPTS)
                || build.contains(PatchFamily.PROFILE_PICTURES)
                || build.contains(PatchFamily.SEEN_POSTS)
                || build.contains(PatchFamily.META_AI_QUESTIONS)
                || build.contains(PatchFamily.POST_DATES)
                || build.contains(PatchFamily.AUTO_TRANSLATION)
                || build.contains(PatchFamily.ASK_BEFORE_LIKE)
                || build.contains(PatchFamily.FEEDS_HEADER)
                || build.contains(PatchFamily.FULL_POST_TEXT)
                || build.contains(PatchFamily.FOLD_LONG_TEXT)
                || build.contains(PatchFamily.TRANSLATE_POSTS)
                || build.contains(PatchFamily.REEL_GESTURES)
                || build.contains(PatchFamily.WHO_SHARED)
                || build.contains(PatchFamily.PHOTO_CAROUSEL)
                || build.contains(PatchFamily.SENSITIVE_COVERS)
                || build.contains(PatchFamily.POST_MENU_ITEMS)
                || build.contains(PatchFamily.DEFAULT_GROUP_ORDER)) {
            PreferenceCategory feed = category(screen, L10n.t("News feed"));
            // The families whose rules run in the feed guard, which keeps the tally.
            if (build.contains(PatchFamily.SPONSORED_POSTS) || build.contains(PatchFamily.SUGGESTED_POSTS)
                    || build.contains(PatchFamily.STORIES_TRAY) || build.contains(PatchFamily.FEED_REELS)
                    || build.contains(PatchFamily.AI_DETECTED_POSTS) || build.contains(PatchFamily.POST_WORDS)
                    || build.contains(PatchFamily.SEEN_POSTS)) {
                // Read as the page is built, so leaving settings and coming back shows the count now.
                // With nothing to list, its one line says so with no heading over it.
                feed.addPreference(info(context, HiddenTally.anything() ? L10n.t("Hidden since Facebook started") : null,
                        HiddenTally.summary()));
            }
            subheading(feed, L10n.t("Ads and suggestions"));
            if (build.contains(PatchFamily.SPONSORED_POSTS)) {
                feed.addPreference(toggle(context, Settings.HIDE_SPONSORED_POSTS,
                        L10n.t("Hides paid ads in the feed. They're removed before they appear, so no gap is left.")));
                feed.addPreference(toggle(context, Settings.HIDE_PROMOTED_POSTS,
                        L10n.t("Hides posts Facebook labels as promotions rather than ads.")));
            }
            // Profiles have no section of their own; their ads sit with the feed's.
            if (build.contains(PatchFamily.SPONSORED_PROFILE_POSTS)) {
                feed.addPreference(toggle(context, Settings.HIDE_SPONSORED_PROFILE_POSTS,
                        L10n.t("Hides ads between posts on someone's profile or a Page. Their own posts stay.")));
            }
            // One switch covers the cards on reels and in the comment sheet too.
            if (build.contains(PatchFamily.AFFILIATE_LINKS)) {
                feed.addPreference(toggle(context, Settings.HIDE_AFFILIATE_LINKS,
                        L10n.t("Hides product cards from shopping links that creators add to posts, reels and comments.")));
                feed.addPreference(toggle(context, Settings.HIDE_COMMISSION_LABEL,
                        L10n.t("Hides the \"Commission eligible\" label under the creator's name on reels.")));
            }
            if (build.contains(PatchFamily.SUGGESTED_POSTS)) {
                feed.addPreference(toggle(context, Settings.HIDE_SUGGESTED_POSTS,
                        L10n.t("Hides \"Pages you may like\" cards, cards promoting Facebook's own features, and surveys in the "
                                + "feed.")));
                feed.addPreference(toggle(context, Settings.HIDE_SUGGESTED_FOR_YOU,
                        L10n.t("Hides posts Facebook adds from people and Pages you don't follow and groups you haven't joined.")));
                // The Stories tray's cards are filtered by Hide suggested stories' hook, so the
                // switch reaches them only when that patch is in too.
                feed.addPreference(toggle(context, Settings.HIDE_PEOPLE_YOU_MAY_KNOW,
                        build.contains(PatchFamily.SUGGESTED_STORIES)
                                ? L10n.t("Hides friend suggestions between posts, on your own profile, and as cards with an Add button in the "
                                        + "Stories tray.")
                                : L10n.t("Hides friend suggestions between posts and on your own profile.")));
                // Off until picked: the Friends tab is where people go to find friends (#600).
                feed.addPreference(toggle(context, Settings.HIDE_FRIENDS_TAB_PEOPLE_YOU_MAY_KNOW,
                        L10n.t("Hides the People you may know list in the Friends tab. Your friend requests stay.")));
                // The groups card between reels goes through the Reels mid-card hook, which only
                // Clean up Reels and Hide reel interest prompts put in.
                feed.addPreference(toggle(context, Settings.HIDE_SUGGESTED_GROUPS,
                        build.contains(PatchFamily.REEL_DECLUTTER) || build.contains(PatchFamily.REEL_PROMPTS)
                                ? L10n.t("Hides the row of groups to join between posts and the groups card between reels. "
                                        + "Posts from groups you're in stay.")
                                : L10n.t("Hides the row of groups to join between posts. Posts from groups you're in stay.")));
                feed.addPreference(toggle(context, Settings.HIDE_GROUPS_DISCOVER,
                        L10n.t("Leaves the Groups tab's Discover page empty, so there's no suggested group to tap by mistake.")));
                feed.addPreference(toggle(context, Settings.HIDE_GROUPS_DISCOVER_BUTTON,
                        L10n.t("Takes Discover out of the buttons at the top of the Groups tab. If the tab opened on Discover, "
                                + "it opens on the first button left.")));
                feed.addPreference(toggle(context, Settings.HIDE_GROUP_POSTS_NOT_JOINED,
                        L10n.t("Hides posts from groups you haven't joined, like a friend's post in a public group, and a "
                                + "group post a friend commented on or shared. Posts from your groups stay.")));
                feed.addPreference(toggle(context, Settings.HIDE_GROUP_POSTS,
                        L10n.t("Hides every post from a group in your feed, your own groups' too, and a group post a friend "
                                + "commented on or shared. The Groups tab keeps its feed.")));
                feed.addPreference(toggle(context, Settings.HIDE_STORIES_YOU_MIGHT_LIKE,
                        L10n.t("Hides the row of Stories from people you aren't connected to, between posts. Your friends' Stories "
                                + "and the Stories tray stay.")));
                feed.addPreference(toggle(context, Settings.HIDE_FEED_MEMORIES,
                        L10n.t("Hides Memories between posts, like \"On this day\" and friendship anniversaries. Your Memories page "
                                + "stays.")));
                feed.addPreference(toggle(context, Settings.HIDE_FEED_FRIEND_REQUESTS,
                        L10n.t("Hides friend requests shown between posts. Your requests stay under Friends.")));
                feed.addPreference(toggle(context, Settings.HIDE_FRIENDS_LOCATIONS,
                        L10n.t("Hides the card between posts that shows where your friends are.")));
                // Asked as a post loads, so a change shows from the next post you open.
                feed.addPreference(toggle(context, Settings.HIDE_NOTIFICATION_POST_FOOTER,
                        L10n.t("A post you open from a notification ends without the \"More from your friends\" list "
                                + "Facebook adds under it, which can carry ads.")));
                // Asked as each post is drawn, so a change shows on the next post that scrolls in.
                feed.addPreference(toggle(context, Settings.HIDE_RELATED_POSTS,
                        L10n.t("Hides the \"Related posts\" list Facebook adds under some posts, with its titles written "
                                + "by Meta AI. The post and its comments stay.")));
                // The end of the feed is built as the feed runs out, so a change shows the next time it does.
                feed.addPreference(toggle(context, Settings.HIDE_FIND_FRIENDS_CARD,
                        L10n.t("Hides the \"Want to see more posts from friends?\" card with its Find friends button where "
                                + "your friends' posts run out.")));
            }
            if (build.contains(PatchFamily.DEFAULT_GROUP_ORDER)) {
                // Facebook asks for a group's order each time it opens one, so a change shows on the next group.
                feed.addPreference(toggle(context, Settings.DEFAULT_GROUP_ORDER,
                        L10n.t("Groups open in the order below. A group where you've picked another order keeps yours.")));
                feed.addPreference(groupOrderRow(context));
            }
            subheading(feed, L10n.t("Feed layout"));
            if (build.contains(PatchFamily.STORIES_TRAY)) {
                // Facebook builds the feed's adapters once, when the feed is set up, and the tray is
                // one of them. The hook is asked then and not again, so a change waits for a restart.
                feed.addPreference(toggle(context, Settings.HIDE_TOP_STORIES_TRAY,
                        L10n.t("Hides the row of stories at the top of the feed, including Create story.") + " "
                                + L10n.t("A change shows the next time you pull down to refresh.")));
                feed.addPreference(toggle(context, Settings.HIDE_STORIES_BETWEEN_POSTS,
                        L10n.t("Hides Stories shown between posts, from the next time the feed loads. The Stories tray at the top "
                                + "has its own switch.")));
                feed.addPreference(toggle(context, Settings.HIDE_HOME_COMPOSER,
                        L10n.t("Hides the \"What's on your mind?\" row at the top of Home. The create button in the top bar still "
                                + "starts a post.") + " "
                                + L10n.t("A change shows the next time you pull down to refresh.")));
            }
            if (build.contains(PatchFamily.FEED_REELS)) {
                feed.addPreference(toggle(context, Settings.HIDE_FEED_REELS,
                        L10n.t("Hides rows of reels between posts, and the reels Facebook adds where your feed ends.")));
                feed.addPreference(toggle(context, Settings.HIDE_REELS_ROW_TITLE,
                        L10n.t("Takes the word Reels and its icon off the top of a row of reels in your feed. The three-dot "
                                + "menu stays. Hide the Reels title covers the Reels tab. A change shows on the rows drawn after it.")));
            }
            if (build.contains(PatchFamily.POST_PROMPTS)) {
                feed.addPreference(toggle(context, Settings.HIDE_POST_PROMPTS,
                        L10n.t("Hides the strip on some posts, like \"Are you interested in this post?\" or who recently commented, "
                                + "plus follow and chat suggestions there. The post stays.")));
                feed.addPreference(toggle(context, Settings.HIDE_POST_FOLLOW_LINK,
                        L10n.t("Hides the \"Follow\" link next to the name on posts and comments from Pages and people you "
                                + "don't follow. Tapping the name still opens the profile. A change shows on the posts and "
                                + "comments drawn after it.")));
                feed.addPreference(toggle(context, Settings.HIDE_POST_SUBSCRIBE_LINK,
                        L10n.t("Hides the \"Subscribe\" link next to a creator's name on posts and videos. "
                                + "Tapping the name still opens the profile. A change shows on the posts drawn after it.")));
                feed.addPreference(toggle(context, Settings.HIDE_POST_JOIN_BUTTON,
                        L10n.t("Hides the Join button next to the group's name on posts from groups you haven't joined, "
                                + "and the Join group bar under their videos. On a group's reel, the Join or Joined button "
                                + "next to its name goes too. A change shows on the posts drawn after it.")));
                feed.addPreference(toggle(context, Settings.HIDE_POST_X,
                        L10n.t("Takes the X off the top corner of posts in your feed. The three-dot menu next to it stays. "
                                + "A change shows on the posts drawn after it.")));
                feed.addPreference(toggle(context, Settings.HIDE_POST_COUNTS,
                        L10n.t("Takes the numbers off the Like, Comment and Share buttons under posts, so each shows "
                                + "just its word. The buttons stay where they are. A change shows on the posts drawn after it.")));
                // Asked as each button's count is written, so a change shows on the next posts drawn (#721).
                feed.addPreference(toggle(context, Settings.SHORT_POST_COUNTS,
                        L10n.t("Writes big numbers on the Like, Comment and Share buttons under posts short: 43.8K "
                                + "for 43,878 and 1.2M for 1,234,567. Hide counts on posts overrules it. A change shows "
                                + "on the posts drawn after it.")));
                feed.addPreference(toggle(context, Settings.SHORT_POST_COUNTS_WHOLE,
                        L10n.t("With Short counts on posts on, leaves out the decimal: 43K for 43,878. A change shows "
                                + "on the posts drawn after it."))
                        .needs(Settings.SHORT_POST_COUNTS));
                feed.addPreference(toggle(context, Settings.SHOW_POST_COMMENT_BUTTON,
                        L10n.t("Keeps the Comment button on posts whose author turned comments off or limited who can "
                                + "comment, so you can still read the ones already there. A change shows on the posts "
                                + "drawn after it.")));
                feed.addPreference(toggle(context, Settings.HIDE_POST_REACTIONS,
                        L10n.t("Hides the stacked reaction icons and the reactions count under posts. The space stays, "
                                + "so a tap where they were still opens the list of reactions. Posts in search results lose "
                                + "their reaction count too. To take the number off the Like button too, turn on Hide counts "
                                + "on posts.") + " "
                                + L10n.t("Full-screen videos and reels lose the count under their Like icon too.")));
                feed.addPreference(toggle(context, Settings.KEEP_REACTION_COUNT,
                        L10n.t("With Hide the reaction preview on posts on, the number of reactions stays beside the "
                                + "Like button, on it and under the post. Only the reaction icons and names are hidden. "
                                + "A change shows on the posts drawn after it."))
                        .needs(Settings.HIDE_POST_REACTIONS));
                feed.addPreference(leftOutReactionsRow(page, context));
                feed.addPreference(HushfacebookPreferenceFragment.reactionFaceSizeRow(context));
                feed.addPreference(toggle(context, Settings.REACTIONS_ON_LIKE_BUTTON,
                        L10n.t("Moves a post's reaction faces from the end of its button row onto the Like button, "
                                + "right before the count. The Like button likes and reacts as before. A video showing "
                                + "its views there gets one Like face, or your own reaction once you react. Hide the "
                                + "reaction preview on posts overrules it. A change shows on the posts drawn after it.")));
                feed.addPreference(toggle(context, Settings.LIKE_FACE_WITHOUT_COUNT,
                        L10n.t("With Show reactions on the Like button on, a post nobody reacted to, or one whose count "
                                + "is hidden, gets the blue Like face on its button like the posts with a count, instead "
                                + "of Facebook's plain thumb. Your own reaction shows there once you react. A change "
                                + "shows on the posts drawn after it.")));
                feed.addPreference(toggle(context, Settings.HIDE_REACTION_BUBBLES,
                        L10n.t("Takes away the friend's picture with a reaction on it that Facebook puts on a photo or "
                                + "video when a friend reacted. A change shows on the posts drawn after it.")));
                feed.addPreference(toggle(context, Settings.HIDE_REACTOR_NAMES,
                        L10n.t("Takes away the line under a post that names who reacted, like \"Name and others "
                                + "reacted\". A change shows on the posts drawn after it.")));
            }
            if (build.contains(PatchFamily.PROFILE_PICTURES)) {
                // Read as each post's header is built, so a change shows on the posts drawn after it.
                feed.addPreference(toggle(context, Settings.HIDE_FEED_PROFILE_PICTURES,
                        L10n.t("Takes the profile picture off the top of posts, so the name starts where the picture "
                                + "was. A change shows on the posts drawn after it.")));
                feed.addPreference(HushfacebookPreferenceFragment.postPictureSizeRow(context));
                feed.addPreference(toggle(context, Settings.SQUARE_PROFILE_PICTURES,
                        L10n.t("Draws the profile pictures on posts, comments and the friends list as rounded squares, "
                                + "the shape Facebook gives a Page's picture. A change shows on the pictures drawn after it.")));
            }
            if (build.contains(PatchFamily.META_AI_QUESTIONS)) {
                feed.addPreference(toggle(context, Settings.HIDE_META_AI_QUESTIONS,
                        L10n.t("Hides the row of Meta AI questions under some posts. The post, its link card and its buttons stay.")));
            }
            // Each post's row reads them as it's built, so a change shows on the posts drawn after it.
            if (build.contains(PatchFamily.POST_ACTION_BUTTONS)) {
                feed.addPreference(toggle(context, Settings.POST_SAVE_BUTTON,
                        L10n.t("Adds Facebook's own Save button next to Like, Comment and Share under posts. A saved post "
                                + "shows its bookmark filled in.")));
                feed.addPreference(toggle(context, Settings.POST_SAVE_COUNT,
                        L10n.t("Shows how many saved a post on its Save button, as Like, Comment and Share show their "
                                + "counts, when Facebook sends the number. Hide counts on posts and Short counts on posts "
                                + "apply to it too. A change shows on the posts drawn after it.")));
                if (build.contains(PatchFamily.VIDEO_DOWNLOAD) || build.contains(PatchFamily.PHOTO_DOWNLOAD)) {
                    feed.addPreference(toggle(context, Settings.POST_DOWNLOAD_BUTTON,
                            L10n.t("Adds a Download button under posts with a video or photos. It saves the video, the "
                                    + "photo, or every photo of an album, using the Downloads settings.")));
                }
                String hides = L10n.t("Takes this button out of the row under posts in the feed. The other buttons stay, and "
                        + "a post with all of its buttons hidden shows no row.");
                feed.addPreference(toggle(context, Settings.HIDE_POST_LIKE_BUTTON, hides));
                feed.addPreference(toggle(context, Settings.HIDE_POST_COMMENT_BUTTON, hides));
                feed.addPreference(toggle(context, Settings.HIDE_POST_REPOST_BUTTON, hides));
                feed.addPreference(toggle(context, Settings.HIDE_POST_SHARE_BUTTON, hides));
                feed.addPreference(toggle(context, Settings.HIDE_POST_SEND_BUTTON, hides));
                feed.addPreference(toggle(context, Settings.HIDE_POST_STARS_BUTTON, hides));
                feed.addPreference(toggle(context, Settings.HIDE_POST_SAVE_BUTTON, hides));
                // Read as each post's buttons are picked, so a change shows on the posts drawn after it (#609).
                feed.addPreference(toggle(context, Settings.HIDE_POST_SEND_MESSAGE,
                        L10n.t("The Messenger Send message bar some posts get after a moment, under the post and over "
                                + "its reactions, goes away. Like, Comment, Share and Send stay.")));
                feed.addPreference(toggle(context, Settings.IGNORE_POST_ROW_TAPS,
                        L10n.t("A tap on the empty part of the row under a post, between the buttons and the reaction "
                                + "icons, does nothing instead of opening the comments or who reacted. The buttons work as before.")));
                feed.addPreference(toggle(context, Settings.POST_BUTTON_ICONS,
                        L10n.t("When the buttons under a post have no room for their icons and words together, they keep "
                                + "their icons instead of their words. A change shows on the posts drawn after it.")));
                feed.addPreference(toggle(context, Settings.POST_BUTTON_ICONS_ONLY,
                        L10n.t("The buttons under a post show icons without words, even when both would fit. Counts stay. "
                                + "A change shows on the posts drawn after it.")));
            }
            if (build.contains(PatchFamily.ASK_BEFORE_LIKE)) {
                // Read on each tap, so a change shows on the next one.
                feed.addPreference(toggle(context, Settings.ASK_BEFORE_LIKING_POSTS,
                        L10n.t("A tap on Like under a post asks first, and only Continue likes or unlikes it.")));
                feed.addPreference(toggle(context, Settings.ASK_BEFORE_FOLLOWING_POSTS,
                        L10n.t("A tap on Follow in a post, beside the poster's name or on its Follow button, asks first, "
                                + "and only Continue follows or unfollows.")));
                feed.addPreference(toggle(context, Settings.ASK_BEFORE_FOLLOWING_PROFILES,
                        L10n.t("A tap on Add friend, Follow or Like at the top of a profile or Page asks first, "
                                + "and only Continue goes ahead.")));
            }
            if (build.contains(PatchFamily.POST_DATES)) {
                feed.addPreference(toggle(context, Settings.KEEP_POST_DATES,
                        L10n.t("Shows the post's date under the poster's name instead of Facebook's rotating details, which can go "
                                + "blank on some phones.")));
                // Both read as each header's line is made, so a change shows on the posts drawn after it (#533).
                if (songsInBuild()) {
                    feed.addPreference(toggle(context, Settings.HIDE_POST_SONGS,
                            L10n.t("The line under the poster's name leaves out the song a post plays, with no gap where it was.")));
                }
                if (timesInBuild()) {
                    feed.addPreference(toggle(context, Settings.BOLD_POST_TIMES,
                            L10n.t("The time or date under the poster's name is bold, like the name.")));
                }
            }
            if (build.contains(PatchFamily.FULL_POST_TEXT)) {
                feed.addPreference(toggle(context, Settings.SHOW_FULL_POST_TEXT,
                        L10n.t("Posts in the feed show all of their text, so there's no See more to tap. Tap the text to fold "
                                + "it back. Reel captions have their own switch under Reels and Watch.")));
            }
            if (build.contains(PatchFamily.FOLD_LONG_TEXT)) {
                // Read as each post's text is cut, so a change shows on the posts drawn after it. Right under
                // Show full post text, which its summary says comes first (#497).
                feed.addPreference(foldPostsRow(context));
            }
            if (build.contains(PatchFamily.FULL_POST_TEXT)) {
                // Read as each post's text is built, so a change shows on the posts drawn after it. After
                // Fold long posts, which stays right under Show full post text (#639).
                feed.addPreference(toggle(context, Settings.PLAIN_POST_TEXT,
                        L10n.t("Posts show their text in the regular font and size, without the bold, the bigger "
                                + "headings and the code font some posts use. Italics stay.")));
            }
            // Read as each header's name is laid out (#533).
            if (build.contains(PatchFamily.FULL_POST_TEXT) && VideoPages.fullNamesInBuild()) {
                feed.addPreference(toggle(context, Settings.SHOW_FULL_NAMES,
                        L10n.t("A long name at the top of a post wraps onto the next line instead of ending in \"...\". "
                                + "A name that fits still takes one line.")));
            }
            if (build.contains(PatchFamily.TRANSLATE_POSTS)) {
                feed.addPreference(toggle(context, Settings.TRANSLATE_POST_LINK,
                        L10n.t("Posts in another language get a Translate link under their text. A tap sends that post's "
                                + "text to Google Translate.")));
                feed.addPreference(toggle(context, Settings.TRANSLATE_POSTS_BY_THEMSELVES,
                        L10n.t("Posts in another language show translated, with See original under them. Each post's "
                                + "text goes to Google Translate as it's drawn.")));
                feed.addPreference(translateToRow(context));
                feed.addPreference(leaveAloneRow(page, context));
            }
            if (build.contains(PatchFamily.REEL_GESTURES)) {
                // Read on each long press, so a change shows on the next one.
                feed.addPreference(toggle(context, Settings.SELECT_POST_TEXT,
                        L10n.t("Holding a post's text opens it in a box where you can select just the part you want "
                                + "and copy that, or copy all of it. The hold itself copies nothing.")));
                feed.addPreference(toggle(context, Settings.HOLD_PHOTO_TO_REACT,
                        L10n.t("Holding a post's photo opens its reactions, as holding Like does. It comes before "
                                + "Long press opens comments.")));
                feed.addPreference(toggle(context, Settings.HOLD_VIDEO_TO_REACT,
                        L10n.t("Holding a post's video opens its reactions too. It comes before Long press opens "
                                + "comments. With Hold a feed video for 2x on, that one wins and the video plays fast.")));
                feed.addPreference(holdReactionRow(context));
                // Read on each hold, so a change shows on the next one.
                feed.addPreference(toggle(context, Settings.SELECT_HELD_TEXT,
                        L10n.t("Holding text that Facebook does nothing with, like a profile's intro, opens it in a box "
                                + "where you can select and copy part of it, the way Select part of a post's text does. "
                                + "A hold Facebook uses for something stays Facebook's. Off by default, since it hasn't "
                                + "been tried on a real phone yet.")));
            }
            if (build.contains(PatchFamily.WHO_SHARED)) {
                feed.addPreference(toggle(context, Settings.SEE_WHO_SHARED,
                        L10n.t("Adds See who shared to a post's menu. It opens Facebook's list of the people who shared it.")));
            }
            if (build.contains(PatchFamily.PHOTO_CAROUSEL)) {
                // Asked as each post is drawn, so a change shows on the posts drawn after it.
                feed.addPreference(toggle(context, Settings.PHOTO_CAROUSEL,
                        L10n.t("A post with several photos or videos shows them in a row you swipe through, one at a "
                                + "time, instead of a grid.")));
                // Read as each post's media frame draws, so a change shows on the posts drawn after it.
                feed.addPreference(toggle(context, Settings.ROUNDED_FEED_MEDIA,
                        L10n.t("Gives the photos and videos in posts rounded corners. A change shows on the posts "
                                + "drawn after it.")));
            }
            if (build.contains(PatchFamily.SENSITIVE_COVERS)) {
                // Asked as each post is drawn, so a change shows on the posts drawn after it (#768).
                feed.addPreference(toggle(context, Settings.SKIP_SENSITIVE_COVERS,
                        L10n.t("Photos and videos Facebook hides behind a content warning show right away, with "
                                + "nothing to tap first. Videos can start playing by themselves. Posts with an age "
                                + "limit or a fact check stay covered.")));
            }
            if (build.contains(PatchFamily.AUTO_TRANSLATION)) {
                // Each post, comment and reel reads the answer as it's drawn, so a change shows on the next ones.
                feed.addPreference(toggle(context, Settings.TURN_OFF_AUTO_TRANSLATION,
                        L10n.t("Posts, comments and reel captions stay in the language they were written in. "
                                + "Facebook's See translation link stays under them.")));
                // Read as each post or comment is drawn, the same way, so a change shows on the next ones.
                feed.addPreference(toggle(context, Settings.HIDE_SEE_TRANSLATION,
                        L10n.t("Takes Facebook's See translation link off posts and comments in another language, "
                                + "so it's not there to tap by mistake. With Turn off auto-translation on too, every "
                                + "post shows as written with no link. Translate every comment still translates "
                                + "comments as they load.")));
            }
            if (build.contains(PatchFamily.FEEDS_HEADER)) {
                // Facebook settles the Feeds tab's header as the tab is built, so a change waits for a restart.
                feed.addPreference(toggle(context, Settings.HIDE_FEEDS_HEADER,
                        L10n.t("Shows the Feeds tab straight on its posts, without the title row or the filters. Restart Facebook "
                                + "to see the change.")));
            }
            // Read each time Facebook lays a profile out, so a change shows on the next profile opened.
            if (build.contains(PatchFamily.PROFILE_NOTES)) {
                feed.addPreference(toggle(context, Settings.HIDE_PROFILE_NOTES,
                        L10n.t("Hides the note bubble that sits on profile pictures. Applies the next time you open a "
                                + "profile.")));
                feed.addPreference(toggle(context, Settings.HIDE_PROFILE_GIFTS,
                        L10n.t("Takes the Send a gift button off other people's profiles. Applies the next time you "
                                + "open a profile.")));
                feed.addPreference(toggle(context, Settings.HIDE_PROFILE_MESSAGE,
                        L10n.t("Takes the Message button off the top of profiles and Pages, Send a message included. "
                                + "Applies the next time you open a profile.")));
                feed.addPreference(toggle(context, Settings.HIDE_PROFILE_ADD_FRIEND,
                        L10n.t("Takes Add friend off the top of profiles of people you can send a request to, and off "
                                + "those people in search results. Friends, Requested and Respond stay. Applies the next "
                                + "time you open a profile or search.")));
                feed.addPreference(toggle(context, Settings.HIDE_PROFILE_FOLLOW,
                        L10n.t("Takes the Follow button off the top of profiles and Pages and off people in search "
                                + "results, Following included. A Page's Like stays. Applies the next time you open a "
                                + "profile or search.")));
                feed.addPreference(toggle(context, Settings.HIDE_PROFILE_MENU_VERIFIED,
                        L10n.t("Takes Show your profile is verified, Meta Verified's offer, out of the menu behind the "
                                + "three dots on your own profile.")));
                feed.addPreference(toggle(context, Settings.HIDE_PROFILE_MENU_PROFESSIONAL,
                        L10n.t("Takes Turn on professional mode out of the menu behind the three dots on your own "
                                + "profile. Turn off professional mode stays.")));
            }
            // Read each time Facebook lays a profile out, so a change shows on the next profile opened.
            if (build.contains(PatchFamily.LOCAL_PROFILE_COUNTS)) {
                feed.addPreference(toggle(context, Settings.LOCAL_PROFILE_COUNTS,
                        L10n.t("Shows the friends, followers and following numbers you type below on your own profile, "
                                + "on this phone only. Other profiles and Facebook's real numbers aren't touched. "
                                + "Applies the next time you open your profile.")));
                feed.addPreference(HushfacebookPreferenceFragment.countRow(context, LocalProfileCounts.Count.FRIENDS));
                feed.addPreference(HushfacebookPreferenceFragment.countRow(context, LocalProfileCounts.Count.FOLLOWERS));
                feed.addPreference(HushfacebookPreferenceFragment.countRow(context, LocalProfileCounts.Count.FOLLOWING));
                feed.addPreference(toggle(context, Settings.LOCAL_PROFILE_BADGE,
                        L10n.t("Shows a blue check beside your name the next time you open your profile. "
                                + "Only you see it on this phone. It doesn't verify your account.")));
            }
            // Read each time your All friends list is scrolled to its end (#597). The list stays usable
            // with the switch off, since what's on it was found before.
            if (build.contains(PatchFamily.FRIEND_LIST)) {
                feed.addPreference(toggle(context, Settings.FRIEND_LIST_WATCH,
                        L10n.t("Each time you scroll your own Profile > Friends > All friends list to its end, keeps a copy on "
                                + "this phone and tells you who's no longer on it since the time before. Someone who unfriended "
                                + "you, someone you unfriended and a closed account all show the same way. Nothing leaves your phone.")));
                feed.addPreference(FriendsGoneScreen.row(page, context));
            }
            // Your own posts, kept as your profile shows them, deleted only from the list you read (#635).
            if (build.contains(PatchFamily.DELETE_OWN_POSTS)) {
                feed.addPreference(toggle(context, Settings.DELETE_OWN_POSTS,
                        L10n.t("Keeps a list of the posts of yours that your own profile shows while you scroll it, so you can "
                                + "pick some and delete them or change who can see them. Nothing happens until you tap a button under the list.")));
                feed.addPreference(HushfacebookPreferenceFragment.deletesADayRow(context));
                feed.addPreference(DeleteOwnPostsScreen.row(page, context));
                // Off by default. The first turn-on says what happens; off ends a run and forgets the list.
                SwitchPreference schedule = toggle(context, Settings.DELETE_OLD_POSTS,
                        L10n.t("Once a day when Facebook opens, deletes your posts and shares older than the days below, "
                                + "from the ones your own profile showed while this was on. It keeps the list's pace and "
                                + "daily limit. Comments stay, since Facebook asks about each one. Turn this off to stop."))
                        .needs(Settings.DELETE_OWN_POSTS);
                Preference olderThan = HushfacebookPreferenceFragment.olderThanRow(context);
                olderThan.setEnabled(Settings.DELETE_OWN_POSTS.savedValue() && Settings.DELETE_OLD_POSTS.savedValue());
                schedule.setOnPreferenceChangeListener((preference, value) -> {
                    boolean now = Boolean.TRUE.equals(value);
                    olderThan.setEnabled(now && Settings.DELETE_OWN_POSTS.savedValue());
                    OldPostsCleanup.switched(now);
                    return true;
                });
                feed.addPreference(schedule);
                feed.addPreference(olderThan);
            }
            if (build.contains(PatchFamily.RETURN_REFRESH)) {
                feed.addPreference(toggle(context, Settings.BLOCK_RETURN_REFRESH,
                        L10n.t("Returning to Facebook within ten minutes, or switching back to Home, keeps your place. "
                                + "Pull to refresh still works.")));
                feed.addPreference(toggle(context, Settings.RETURN_REFRESH_NO_LIMIT,
                        L10n.t("With the switch above on, your place stays however long you're away. Pull to refresh and a fresh start still load new posts."))
                        .needs(Settings.BLOCK_RETURN_REFRESH));
                feed.addPreference(toggle(context, Settings.BACK_KEEPS_HOME,
                        L10n.t("Pressing Back on a scrolled Home no longer jumps to the top and reloads the feed. "
                                + "Press Back again within two seconds to do that.")));
                feed.addPreference(toggle(context, Settings.HIDE_BACK_REMINDER,
                        L10n.t("Back keeps your place without saying \"Press Back again to go to the top\"."))
                        .needs(Settings.BACK_KEEPS_HOME));
                feed.addPreference(toggle(context, Settings.BACK_LEAVES_FACEBOOK,
                        L10n.t("Pressing Back on Home sends Facebook to the background, like the Home button, so the "
                                + "feed doesn't jump to the top or reload. It's where you left it when you come back.")));
            }
            subheading(feed, L10n.t("Content filters"));
            if (build.contains(PatchFamily.SEEN_POSTS)) {
                seenPosts(feed, context, build.contains(PatchFamily.REEL_DECLUTTER));
            }
            if (build.contains(PatchFamily.AI_DETECTED_POSTS)) {
                feed.addPreference(toggle(context, Settings.HIDE_AI_DETECTED_POSTS,
                        L10n.t("Hides posts that Facebook's own detection marks as made with AI. Posts only their creator labeled "
                                + "stay. Off by default, since it hasn't been tried on a real feed yet.")));
                feed.addPreference(toggle(context, Settings.HIDE_AI_LABELLED_POSTS,
                        L10n.t("Also hides posts marked as AI by Facebook or their creator. It also hides posts from Pages "
                                + "Facebook labels as AI-generated, including shares. Off by default.")));
                feed.addPreference(PostPlaces.AI.row(page, context));
                feed.addPreference(toggle(context, Settings.HIDE_META_AI_FEED_UNITS,
                        L10n.t("Hides Meta AI cards between posts and cards promoting the Vibes app. People's posts stay, whatever "
                                + "they say about AI.")));
                feed.addPreference(toggle(context, Settings.HIDE_AI_CHARACTER_POSTS,
                        L10n.t("Hides posts featuring Meta's AI characters, the chatbots people make with Meta AI "
                                + "Studio. Off by default, since it hasn't been tried on a real feed yet.")));
            }
            if (build.contains(PatchFamily.POST_WORDS)) {
                feed.addPreference(toggle(context, Settings.HIDE_POSTS_WITH_WORDS,
                        L10n.t("Hides posts containing a word or phrase from your list below. Words that keep a post win over it. "
                                + "Your words stay on this phone unless you export them. Posts on profiles, Pages and in groups go too, "
                                + "and Reels tab reels go by their captions.")));
                feed.addPreference(page.wordsRow(context, Settings.HIDDEN_WORDS, true));
                feed.addPreference(page.wordsRow(context, Settings.KEPT_WORDS, false));
                feed.addPreference(toggle(context, Settings.POST_WORDS_WHOLE_WORDS,
                        L10n.t("Matches whole words only, in both lists. For example, \"hat\" matches \"hat!\" but not \"what\" or \"hats\".")));
                feed.addPreference(toggle(context, Settings.POST_WORDS_IN_PICTURES,
                        L10n.t("Also checks your words against writing inside photos, as Facebook's own photo descriptions "
                                + "spell it out, so a picture ad's text counts too. It reads only what Facebook already sent, "
                                + "and nothing leaves the phone. Off by default, since it hasn't been tried on a real feed yet."))
                        .needs(Settings.HIDE_POSTS_WITH_WORDS));
                feed.addPreference(PostPlaces.WORDS.row(page, context));
                feed.addPreference(toggle(context, Settings.HIDE_POSTS_FROM_SOURCES,
                        L10n.t("Hides posts by people or Pages on your list below, posted in a group on it, or linking to sites "
                                + "on it, including shares. Your list stays on this phone unless you export it.")));
                feed.addPreference(page.sourcesRow(context));
                feed.addPreference(toggle(context, Settings.SOURCES_IN_GROUPS,
                        L10n.t("Also hides posts in a group's feed and on the Groups tab by people, Pages or sites on your "
                                + "list, including shares. A group on the list leaves the Groups tab but still shows its "
                                + "own posts when you open it."))
                        .needs(Settings.HIDE_POSTS_FROM_SOURCES));
                feed.addPreference(toggle(context, Settings.HIDE_PHOTO_POSTS,
                        L10n.t("Hides posts with a photo or album, including shares.")));
                feed.addPreference(toggle(context, Settings.HIDE_VIDEO_POSTS,
                        L10n.t("Hides posts with a video, including shares. Reels in the feed have their own switch.")));
                feed.addPreference(toggle(context, Settings.HIDE_LINK_POSTS,
                        L10n.t("Hides posts that share a link to a website, with its preview card. On profiles, Pages, groups and "
                                + "the Reels tab, a post or reel whose words name a website goes too.")));
                feed.addPreference(PostPlaces.LINKS.row(page, context));
                feed.addPreference(toggle(context, Settings.HIDE_BACKGROUND_POSTS,
                        L10n.t("Hides short posts shown as big text on a colored background.")));
                feed.addPreference(toggle(context, Settings.HIDE_REPOSTS,
                        L10n.t("Hides posts that share another post, with or without a caption. Original posts stay. Off "
                                + "by default, since it hasn't been tried on a real feed yet.")));
                feed.addPreference(toggle(context, Settings.HIDE_PAGE_POSTS,
                        L10n.t("Hides posts written by Pages, the ones you follow too. Posts from friends and groups "
                                + "stay, and so does a friend's share of a Page's post.")));
                feed.addPreference(toggle(context, Settings.HIDE_UNFOLLOWED_PAGE_SHARES_IN_GROUPS,
                        L10n.t("In a group's feed and on the Groups tab, hides a post that shares a Page's post when you "
                                + "don't follow that Page. Shares of Pages you follow stay, and so does one whose Page it "
                                + "can't tell. Off by default, since it hasn't been tried on a real feed yet.")));
                feed.addPreference(toggle(context, Settings.ONLY_FRIENDS_POSTS,
                        L10n.f("Shows only posts your friends wrote and hides Pages, groups, ads, suggested posts and "
                                + "feed reels. A post whose author it can't tell stays. Turn on %1$s too for the newest "
                                + "posts first.", L10n.isolate(SwitchLabels.title(Settings.FOLLOWING_FEED_HOME)))));
                feed.addPreference(toggle(context, Settings.HIDE_OTHER_LANGUAGES,
                        L10n.t("Hides posts and Reels tab reels in a language you don't keep, going by the phone's own "
                                + "guess at each post's words or reel's caption. Ones it isn't sure about stay, and nothing "
                                + "leaves the phone.")));
                feed.addPreference(keptLanguagesRow(page, context));
                feed.addPreference(reactionCeilingRow(context));
                feed.addPreference(postAgeRow(context));
                // For people who read Debug reports, where the type names come from, so it shows
                // with Debug logging on, and from then on while anything's picked.
                if (BaseSettings.DEBUG.savedValue() || !FeedTypeNames.hidden().isEmpty()) {
                    feed.addPreference(feedTypesRow(page, context));
                }
            }
            if (build.contains(PatchFamily.POST_MENU_ITEMS)) {
                feed.addPreference(postMenuItemsRow(page, context));
                feed.addPreference(toggle(context, Settings.FULL_POST_MENU,
                        L10n.t("A post's 3-dot menu shows all its rows on the first tap, with no extra step to "
                                + "reach the rest.")));
                // Asked as each sheet opens, so a change shows on the next one (#641).
                feed.addPreference(toggle(context, Settings.FROSTED_POST_MENU,
                        L10n.t("A post's 3-dot menu turns to frosted glass, with the feed behind it blurred, in dark "
                                + "mode and light. It uses the same Bar opacity and Blur strength as See-through bars.")));
                // Each menu reads the order as it opens, so a change shows on the next one (#705).
                feed.addPreference(MenuOrderRow.row(page, context, false));
                feed.addPreference(MenuOrderRow.row(page, context, true));
            }
        }
    }

    /** The row's key, for the settings search. No setting is behind it. */
    static final String FEED_TYPES_ROW = "action_feed_types";

    /** The row's key, for the settings search. No setting is behind it. */
    static final String POST_MENU_ITEMS_ROW = "action_post_menu_items";

    /** Post menu items' row: the rows it keeps out of a post's 3-dot menu, picked from a list of checkboxes. */
    static Preference postMenuItemsRow(HushfacebookPreferenceFragment page, Context context) {
        Row row = new Row(context);
        row.setKey(POST_MENU_ITEMS_ROW);
        row.setTitle(L10n.t("3-dot menu items to hide"));
        row.setPersistent(false);
        row.setSummary(postMenuItemsSummary(PostMenuItems.hidden()));
        row.setOnPreferenceClickListener(p -> {
            showPostMenuItems(page, context, row);
            return true;
        });
        return row;
    }

    /** The row's summary: the rows kept out, by the names the list gives them, or none. */
    static String postMenuItemsSummary(Set<String> hidden) {
        if (hidden.isEmpty()) return L10n.t("None picked yet.");
        List<String> names = new ArrayList<>();
        for (String kind : hidden) names.add(PostMenuItems.label(kind));
        return L10n.f("Hidden: %s", L10n.join(names));
    }

    /**
     * The list: every kind of row it knows, ticked when it's kept out. Save keeps the ticks, or, when
     * they need more room than the setting has or the phone doesn't keep the write, keeps the list
     * open with its ticks, so Save can be tried again.
     */
    private static void showPostMenuItems(HushfacebookPreferenceFragment page, Context context, Preference row) {
        List<String> kinds = PostMenuItems.choices();
        Set<String> hidden = PostMenuItems.hidden();
        String[] names = new String[kinds.size()];
        boolean[] ticked = new boolean[kinds.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = PostMenuItems.label(kinds.get(i));
            ticked[i] = hidden.contains(kinds.get(i));
        }
        AlertDialog list = page.show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Hide from the 3-dot menus of posts, reels and stories"))
                .setMultiChoiceItems(names, ticked, (shown, which, isTicked) -> ticked[which] = isTicked)
                .setPositiveButton(L10n.t("Save"), null)
                .setNegativeButton(L10n.t("Cancel"), null));
        if (list == null) return;
        list.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
            List<String> picked = new ArrayList<>();
            for (int i = 0; i < ticked.length; i++) {
                if (ticked[i]) picked.add(kinds.get(i));
            }
            PostMenuItems.Hidden saved = PostMenuItems.hide(picked);
            if (saved == PostMenuItems.Hidden.NO_ROOM) {
                Utils.showToastLong(L10n.t("This list is too long. Shorten it, then save again."));
                return;
            }
            if (saved == PostMenuItems.Hidden.NOT_STORED) {
                Utils.showToastLong(L10n.t("Couldn't save the change. Try again."));
                return;
            }
            row.setSummary(postMenuItemsSummary(PostMenuItems.hidden()));
            list.dismiss();
        });
    }

    /** The row's key, for the settings search. The setting it writes is a list of codes. */
    static final String LEFT_OUT_REACTIONS_ROW = "action_preview_left_out_reactions";

    /** The reactions left out of the reaction previews, picked from a list of checkboxes (#721). */
    static Preference leftOutReactionsRow(HushfacebookPreferenceFragment page, Context context) {
        Row row = new Row(context);
        row.setKey(LEFT_OUT_REACTIONS_ROW);
        row.setTitle(L10n.t("Reactions to leave out of previews"));
        row.setPersistent(false);
        row.setSummary(leftOutReactionsSummary(Settings.PREVIEW_LEFT_OUT_REACTIONS.get()));
        row.setOnPreferenceClickListener(p -> {
            showLeftOutReactions(page, context, row);
            return true;
        });
        return row;
    }

    /** The row's summary: the reactions [stored] leaves out, by their names, or none. */
    static String leftOutReactionsSummary(String stored) {
        List<String> codes = ReactionsLeftOut.codes(stored);
        if (codes.isEmpty()) return L10n.t("None picked. Every reaction shows in the previews.");
        List<String> names = new ArrayList<>();
        for (String code : codes) names.add(ReactionsLeftOut.label(code));
        return L10n.f("Left out: %s", L10n.join(names));
    }

    /** The list: every reaction, ticked when it's left out. Save keeps the ticks. */
    private static void showLeftOutReactions(HushfacebookPreferenceFragment page, Context context, Preference row) {
        List<String> codes = ReactionsLeftOut.choices();
        List<String> picked = ReactionsLeftOut.codes(Settings.PREVIEW_LEFT_OUT_REACTIONS.get());
        CharSequence[] names = new CharSequence[codes.size()];
        boolean[] ticked = new boolean[codes.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = ReactionsLeftOut.label(codes.get(i));
            ticked[i] = picked.contains(codes.get(i));
        }
        AlertDialog list = page.show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Reactions to leave out of previews"))
                .setMultiChoiceItems(names, ticked, (shown, which, isTicked) -> ticked[which] = isTicked)
                .setPositiveButton(L10n.t("Save"), null)
                .setNegativeButton(L10n.t("Cancel"), null));
        if (list == null) return;
        list.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
            List<String> left = new ArrayList<>();
            for (int i = 0; i < ticked.length; i++) {
                if (ticked[i]) left.add(codes.get(i));
            }
            Settings.PREVIEW_LEFT_OUT_REACTIONS.save(TextUtils.join(",", left));
            row.setSummary(leftOutReactionsSummary(Settings.PREVIEW_LEFT_OUT_REACTIONS.get()));
            list.dismiss();
        });
    }

    /** The row's key, for the settings search. The setting it writes is a list of codes. */
    static final String LEAVE_ALONE_ROW = "action_translate_leave_alone";

    /** Feed types to hide: units hidden by the type name Debug logging records, picked from a list. */
    /** The languages Translate posts leaves as they are, picked from a list. */
    static Preference leaveAloneRow(HushfacebookPreferenceFragment page, Context context) {
        Row row = new Row(context);
        row.setKey(LEAVE_ALONE_ROW);
        row.setTitle(L10n.t("Languages to leave alone"));
        row.setPersistent(false);
        row.setSummary(leaveAloneSummary());
        row.setOnPreferenceClickListener(p -> {
            showLanguages(page, context, Settings.TRANSLATE_LEAVE_ALONE, L10n.t("Languages to leave alone"),
                    () -> row.setSummary(leaveAloneSummary()));
            return true;
        });
        return row;
    }

    /** A list of every language Translate posts knows, ticked as [setting] holds them, that saves the ticks to it. */
    private static void showLanguages(HushfacebookPreferenceFragment page, Context context, StringSetting setting,
            String title, Runnable saved) {
        List<String> codes = TranslateLanguages.codes();
        List<String> picked = Arrays.asList(setting.get().split(","));
        CharSequence[] names = new CharSequence[codes.size()];
        boolean[] ticked = new boolean[codes.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = TranslateLanguages.name(codes.get(i));
            ticked[i] = picked.contains(codes.get(i));
        }
        AlertDialog list = page.show(new AlertDialog.Builder(context)
                .setTitle(title)
                .setMultiChoiceItems(names, ticked, (shown, which, isTicked) -> ticked[which] = isTicked)
                .setPositiveButton(L10n.t("Save"), null)
                .setNegativeButton(L10n.t("Cancel"), null));
        if (list == null) return;
        list.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
            List<String> kept = new ArrayList<>();
            for (int i = 0; i < ticked.length; i++) {
                if (ticked[i]) kept.add(codes.get(i));
            }
            setting.save(TextUtils.join(",", kept));
            saved.run();
            list.dismiss();
        });
    }

    private static List<String> languageNames(StringSetting setting) {
        List<String> names = new ArrayList<>();
        for (String code : setting.get().split(",")) {
            if (!code.isEmpty()) names.add(TranslateLanguages.name(code));
        }
        return names;
    }

    private static String leaveAloneSummary() {
        List<String> names = languageNames(Settings.TRANSLATE_LEAVE_ALONE);
        if (names.isEmpty()) return L10n.t("None picked. Posts in every language can be translated.");
        return L10n.f("Left alone: %s", L10n.join(names));
    }

    /** The row's key, for the settings search. The setting it writes is a list of codes. */
    static final String KEPT_LANGUAGES_ROW = "action_kept_languages";

    /** The languages Hide posts in other languages keeps, picked from the same list. */
    static Preference keptLanguagesRow(HushfacebookPreferenceFragment page, Context context) {
        Row row = new Row(context);
        row.setKey(KEPT_LANGUAGES_ROW);
        row.setTitle(L10n.t("Languages to keep"));
        row.setPersistent(false);
        row.setSummary(keptLanguagesSummary());
        row.setOnPreferenceClickListener(p -> {
            showLanguages(page, context, Settings.KEPT_LANGUAGES, L10n.t("Languages to keep"),
                    () -> row.setSummary(keptLanguagesSummary()));
            return true;
        });
        return row;
    }

    private static String keptLanguagesSummary() {
        List<String> names = languageNames(Settings.KEPT_LANGUAGES);
        if (names.isEmpty()) {
            return L10n.f("None picked, so posts in %s stay.", TranslateLanguages.name(TranslateLanguages.phone()));
        }
        return L10n.f("Kept: %s", L10n.join(names));
    }

    static Preference feedTypesRow(HushfacebookPreferenceFragment page, Context context) {
        Row row = new Row(context);
        row.setKey(FEED_TYPES_ROW);
        row.setTitle(L10n.t("Feed types to hide"));
        row.setPersistent(false);
        row.setSummary(feedTypesSummary(FeedTypeNames.hidden()));
        row.setOnPreferenceClickListener(p -> {
            showFeedTypes(page, context, row);
            return true;
        });
        return row;
    }

    /** The row's summary: the types picked, or none, and that a type Home needs is the picker's risk. */
    static String feedTypesSummary(Set<String> hidden) {
        String warning = L10n.t("Picking a type Home needs can leave it empty.");
        if (hidden.isEmpty()) {
            return L10n.t("None picked. Hides posts and cards by Facebook's own type name, as Debug logging records it.") + " " + warning;
        }
        return L10n.f("Hidden: %s", L10n.join(new ArrayList<>(hidden))) + " " + warning;
    }

    /**
     * The list: every type seen since Facebook started and every one picked, ticked when it's
     * hidden. Save keeps the ticks or, when they don't fit or the phone doesn't keep the write,
     * keeps the list open with its ticks.
     */
    private static void showFeedTypes(HushfacebookPreferenceFragment page, Context context, Preference row) {
        List<String> types = FeedTypeNames.choices();
        if (types.isEmpty()) {
            page.show(new AlertDialog.Builder(context)
                    .setTitle(L10n.t("Feed types to hide"))
                    .setMessage(L10n.t("No types seen yet. Scroll Home and come back."))
                    .setPositiveButton(L10n.t("OK"), null));
            return;
        }
        Set<String> hidden = FeedTypeNames.hidden();
        String[] names = types.toArray(new String[0]);
        boolean[] ticked = new boolean[names.length];
        for (int i = 0; i < names.length; i++) ticked[i] = hidden.contains(names[i]);
        AlertDialog list = page.show(new AlertDialog.Builder(context)
                .setTitle(L10n.t("Feed types to hide"))
                .setMultiChoiceItems(names, ticked, (shown, which, isTicked) -> ticked[which] = isTicked)
                .setPositiveButton(L10n.t("Save"), null)
                .setNegativeButton(L10n.t("Cancel"), null));
        if (list == null) return;
        list.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(button -> {
            List<String> picked = new ArrayList<>();
            for (int i = 0; i < ticked.length; i++) {
                if (ticked[i]) picked.add(names[i]);
            }
            FeedTypeNames.Hidden saved = FeedTypeNames.hide(picked);
            if (saved == FeedTypeNames.Hidden.NO_ROOM) {
                Utils.showToastLong(L10n.t("This list is too long. Shorten it, then save again."));
                return;
            }
            if (saved == FeedTypeNames.Hidden.NOT_STORED) {
                Utils.showToastLong(L10n.t("Couldn't save the change. Try again."));
                return;
            }
            row.setSummary(feedTypesSummary(FeedTypeNames.hidden()));
            list.dismiss();
        });
    }

    /**
     * Hide posts you've already seen, with the switch that lets each post back once, how long they
     * stay hidden and a row that forgets them. The two under the switch are greyed out while it's
     * off, Forget seen posts never is, and turning the switch off forgets the list.
     */
    /** [reels]: the build has Clean up Reels, whose Reels pages can drop the reels you played (#783). */
    private static void seenPosts(PreferenceCategory feed, Context context, boolean reels) {
        SwitchPreference seen = toggle(context, Settings.HIDE_SEEN_POSTS,
                L10n.t("Posts you've scrolled past or reacted to stay out of the feed when it loads again. The list stays on this phone. "
                        + "Turning this off empties it."));
        // #186: a post only flicked past isn't lost for good. It shows once more, and the next
        // scroll past it hides it.
        SwitchPreference onceMore = toggle(context, Settings.SEEN_POSTS_COME_BACK_ONCE,
                L10n.t("A post you scrolled past shows up one more time, and scrolling past it again hides it. "
                        + "Fewer posts go missing after a quick scroll."))
                .needs(Settings.HIDE_SEEN_POSTS);
        SwitchPreference inReels = !reels ? null : toggle(context, Settings.SEEN_POSTS_IN_REELS,
                L10n.t("Reels you've played for a few seconds stay out of the reels that load next, on the Reels tab "
                        + "and after one you open from Home. The reel you opened and the one playing are kept."))
                .needs(Settings.HIDE_SEEN_POSTS);
        // Greyed out by the shared page while Hide reels you've already watched is off.
        SwitchPreference swiped = !reels ? null : toggle(context, Settings.SEEN_POSTS_SWIPED_REELS,
                L10n.t("A reel that plays on your screen for about a second counts as watched too, so one you swipe "
                        + "past after a look stays out as well."))
                .needs(Settings.HIDE_SEEN_POSTS, Settings.SEEN_POSTS_IN_REELS);
        Preference keep = seenKeepRow(context);
        Row forget = new Row(context);
        forget.setTitle(L10n.t("Forget seen posts"));
        forget.setSummary(L10n.t("Empties the list of posts you've seen, so they can show up again."));
        forget.setPersistent(false);
        forget.actsAtOnce = true;
        forget.setOnPreferenceClickListener(p -> {
            SeenPosts.clear();
            Utils.showToastShort(SeenPosts.clearedMessage());
            return true;
        });
        // Home's end note names this switch; this row lets the seen posts back for one visit
        // without turning it off, which would empty the list.
        Row visit = new Row(context);
        visit.setTitle(L10n.t("Show seen posts until Facebook restarts"));
        visit.setSummary(showingSummary());
        visit.setPersistent(false);
        visit.actsAtOnce = true;
        visit.setOnPreferenceClickListener(p -> {
            boolean showing = SeenPosts.toggleShowingThisVisit();
            visit.setSummary(showingSummary());
            Utils.showToastShort(showing ? showingSummary() : L10n.t("Seen posts are hidden again."));
            return true;
        });
        // The keep time follows the switch and is greyed out until it's on. Forget seen posts
        // works either way, so a list is never out of reach.
        onceMore.setEnabled(Settings.HIDE_SEEN_POSTS.savedValue());
        if (inReels != null) inReels.setEnabled(Settings.HIDE_SEEN_POSTS.savedValue());
        if (swiped != null) {
            swiped.setEnabled(Settings.HIDE_SEEN_POSTS.savedValue() && Settings.SEEN_POSTS_IN_REELS.savedValue());
        }
        keep.setEnabled(Settings.HIDE_SEEN_POSTS.savedValue());
        visit.setEnabled(Settings.HIDE_SEEN_POSTS.savedValue());
        seen.setOnPreferenceChangeListener((preference, value) -> {
            boolean now = Boolean.TRUE.equals(value);
            onceMore.setEnabled(now);
            if (inReels != null) inReels.setEnabled(now);
            if (swiped != null) swiped.setEnabled(now && Settings.SEEN_POSTS_IN_REELS.savedValue());
            keep.setEnabled(now);
            visit.setEnabled(now);
            // Off forgets every account's list. The files go on a background thread.
            if (!now) SeenPosts.switchedOff();
            return true;
        });
        feed.addPreference(seen);
        feed.addPreference(onceMore);
        if (inReels != null) feed.addPreference(inReels);
        if (swiped != null) feed.addPreference(swiped);
        feed.addPreference(keep);
        feed.addPreference(visit);
        feed.addPreference(forget);
    }

    /** What Show seen posts until Facebook restarts says it does, on or off. */
    private static String showingSummary() {
        return SeenPosts.showingThisVisit()
                ? L10n.t("Seen posts show on Home until Facebook restarts. Pull Home down to load them.")
                : L10n.t("Lets the posts you've seen back on Home for now. The switch and the list stay as they are.");
    }

    /** Whether this build can leave a post's song out of its subtitle (#533), counted in with Keep post dates by a test. */
    static boolean songsInBuild() {
        Set<PatchFamily> forced = PatchFamily.inBuildForTests;
        return forced != null ? forced.contains(PatchFamily.POST_DATES) : PostDates.songsInBuild();
    }

    /** Whether this build can show a post's time in bold (#533), counted in with Keep post dates by a test. */
    static boolean timesInBuild() {
        Set<PatchFamily> forced = PatchFamily.inBuildForTests;
        return forced != null ? forced.contains(PatchFamily.POST_DATES) : PostDates.timesInBuild();
    }

    private static Preference storyPrioritiesRow(HushfacebookPreferenceFragment page, Context context) {
        Row row = new Row(context);
        row.setKey("action_story_priorities");
        row.setPersistent(false);
        row.setTitle(L10n.t("Story priorities"));
        row.setSummary(L10n.t("Pick people or Pages from your Stories tray. Lower numbers come first the next time it loads."));
        row.setOnPreferenceClickListener(ignored -> {
            showStoryPriorities(page, context);
            return true;
        });
        return row;
    }

    private static void showStoryPriorities(HushfacebookPreferenceFragment page, Context context) {
        List<StoryPriorities.Choice> choices = StoryPriorities.choices();
        AlertDialog.Builder list = new AlertDialog.Builder(context)
                .setTitle(L10n.t("Story priorities"))
                .setNegativeButton(L10n.t("Done"), null);
        if (choices.isEmpty()) {
            page.show(list.setMessage(L10n.t("Open Home to load some stories, then come back here.")));
            return;
        }
        String[] labels = new String[choices.size()];
        for (int i = 0; i < labels.length; i++) {
            StoryPriorities.Choice choice = choices.get(i);
            labels[i] = choice.ranked() ? choice.number + "   " + choice.label : choice.label;
        }
        page.show(list.setItems(labels, (dialog, index) -> {
            StoryPriorities.Choice choice = choices.get(index);
            String[] numbers = new String[11];
            numbers[0] = L10n.t("No priority");
            for (int i = 1; i <= 10; i++) numbers[i] = String.valueOf(i);
            page.show(new AlertDialog.Builder(context)
                    .setTitle(choice.label)
                    .setSingleChoiceItems(numbers, choice.ranked() ? choice.number : 5, null)
                    .setPositiveButton(L10n.t("Save"), (shown, button) -> {
                        choice.save(((AlertDialog) shown).getListView().getCheckedItemPosition());
                        showStoryPriorities(page, context);
                    })
                    .setNegativeButton(L10n.t("Cancel"), (shown, button) -> showStoryPriorities(page, context)));
        }));
    }

    /** Whether [build] boxes story names: Show full post text with its story-name hook in (#490). */
    private static boolean storyNamesBoxed(Set<PatchFamily> build) {
        return build.contains(PatchFamily.FULL_POST_TEXT) && VideoPages.storyNamesInBuild();
    }

    /** Stories. */
    static void stories(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        if (build.contains(PatchFamily.SPONSORED_STORIES) || build.contains(PatchFamily.SUGGESTED_STORIES)
                || build.contains(PatchFamily.STORY_AUTO_ADVANCE) || build.contains(PatchFamily.STORY_SEEN)
                || build.contains(PatchFamily.STORY_DOWNLOAD) || build.contains(PatchFamily.STORY_UPLOAD_HD)
                || build.contains(PatchFamily.PHOTO_UPLOAD_HD)
                || build.contains(PatchFamily.STORY_MUSIC_LENGTH) || build.contains(PatchFamily.STORIES_TRAY_CIRCLES)
                || build.contains(PatchFamily.STORY_TAPS) || build.contains(PatchFamily.STORY_VIEWER_CLEANUP)
                || build.contains(PatchFamily.STORY_RINGS) || build.contains(PatchFamily.PINCH_TO_ZOOM)
                || build.contains(PatchFamily.ASK_BEFORE_LIKE) || build.contains(PatchFamily.REEL_HOLD)
                || storyNamesBoxed(build)) {
            PreferenceCategory stories = category(screen, L10n.t("Stories"));
            if (build.contains(PatchFamily.SPONSORED_STORIES)) {
                stories.addPreference(toggle(context, Settings.HIDE_SPONSORED_STORIES,
                        L10n.t("Hides ad cards between people's stories.")));
            }
            if (build.contains(PatchFamily.SUGGESTED_STORIES)) {
                // The tray's buckets are filtered as each answer of its fetch comes in, so a change
                // shows when Facebook next loads the tray, not on the tray already drawn.
                stories.addPreference(toggle(context, Settings.HIDE_SUGGESTED_STORIES,
                        L10n.t("Shows only friends and followed Pages in the Stories tray. Applies when Facebook next loads the "
                                + "tray.")));
                stories.addPreference(toggle(context, Settings.HIDE_CONTACT_IMPORT_CARD,
                        L10n.t("Hides the Stories tray card that asks to upload your contacts. Applies when Facebook next loads the "
                                + "tray.")));
                stories.addPreference(toggle(context, Settings.HIDE_STORY_PROMPTS,
                        L10n.t("Hides cards beside Create story that suggest a story to make, like Share music you love. Applies "
                                + "when Facebook next loads the tray.")));
                stories.addPreference(toggle(context, Settings.HIDE_CREATE_STORY,
                        L10n.t("Takes the Create story tile off the start of the Stories tray. The stories stay. "
                                + "Applies when Facebook next loads the tray.")));
                stories.addPreference(toggle(context, Settings.HIDE_PAGE_STORIES,
                        L10n.t("Shows only people's stories in the Stories tray, without the Pages you follow. Applies when "
                                + "Facebook next loads the tray.")));
                // The other way round, for a tray of the Pages you follow (#616).
                stories.addPreference(toggle(context, Settings.HIDE_PEOPLE_STORIES,
                        L10n.t("Shows only the stories of Pages you follow in the Stories tray, without people's stories. "
                                + "Your own story stays. Applies when Facebook next loads the tray.")));
                stories.addPreference(toggle(context, Settings.HIDE_SEEN_STORIES,
                        L10n.t("Stories you've already watched leave the Stories tray until there's a new one. Applies when "
                                + "Facebook next loads the tray.")));
                stories.addPreference(storyPrioritiesRow(page, context));
                stories.addPreference(toggle(context, Settings.KEEP_STORY_ORDER,
                        L10n.t("New stories go to the end until you pull to refresh Home or restart Facebook, and the row "
                                + "stays where you left it. Your story priorities still apply.")));
                // Facebook goes back to the row's start on its own when a story closes (#764).
                stories.addPreference(toggle(context, Settings.KEEP_STORIES_PLACE,
                        L10n.t("The stories row on Home stays where you left it when you close a story. Tapping Home or "
                                + "pulling down to refresh still takes you back to the start.")));
                // Kept, but after the ones you haven't watched (#489).
                stories.addPreference(toggle(context, Settings.SEEN_STORIES_LAST,
                        L10n.t("Stories you've already watched move to the end of the Stories tray, after the ones you "
                                + "haven't. Hide seen stories goes first while it's on. Applies when Facebook next loads the tray.")));
                // The other way round, so the tray flips between the two with one switch (#340).
                stories.addPreference(toggle(context, Settings.SHOW_ONLY_WATCHED_STORIES,
                        L10n.t("The Stories tray keeps only the stories you've already watched, so you can find one again. "
                                + "Turn it off to see the new ones. Hide seen stories waits while this is on. Applies when "
                                + "Facebook next loads the tray.")));
                // Stories that showed in Home's tray count as seen, watched or not (#463).
                stories.addPreference(toggle(context, Settings.HIDE_PASSED_STORIES,
                        L10n.t("A story you scrolled past in the Stories tray leaves it the next time you open Facebook, "
                                + "even if you didn't watch it. A new story brings that person back.")));
                // The tray filter knows what you watched, Round stories tray's tile hook draws it (#666).
                if (build.contains(PatchFamily.STORIES_TRAY_CIRCLES)) {
                    stories.addPreference(toggle(context, Settings.GRAY_WATCHED_STORIES,
                            L10n.t("Stories you've already watched show faded and gray in the stories row on Home, so "
                                    + "the new ones stand out. Works with View stories anonymously too, and then the "
                                    + "ring on a profile picture or in search also turns gray once you've watched all "
                                    + "of that person's or Page's stories. The stories row changes the next time Home "
                                    + "loads its stories.")));
                }
            }
            if (build.contains(PatchFamily.STORY_AUTO_ADVANCE)) {
                stories.addPreference(toggle(context, Settings.BLOCK_STORY_AUTO_ADVANCE,
                        L10n.t("A finished story stays on screen until you tap or swipe. Turn this off for Facebook's timing.")));
                stories.addPreference(toggle(context, Settings.LOOP_STORIES,
                        L10n.t("With Stop Story auto-advance on, a finished story plays again from the start "
                                + "instead of waiting on its last frame. Tap or swipe to move on."))
                        .needs(Settings.BLOCK_STORY_AUTO_ADVANCE));
            }
            if (build.contains(PatchFamily.STORY_SEEN)) {
                stories.addPreference(toggle(context, Settings.VIEW_STORIES_ANONYMOUSLY,
                        L10n.t("Facebook isn't told which stories you watch, so you stay off their viewer lists. "
                                + "Replying or reacting still shows you. Stories you watch to the end show as watched "
                                + "on this phone only, until that person posts a new one.")));
                stories.addPreference(toggle(context, Settings.MARK_STORIES_SEEN,
                        L10n.t("Adds an eye button to the top of each story while you view anonymously. Tap it to "
                                + "show up on that story's viewer list. The other stories stay hidden.")));
            }
            if (build.contains(PatchFamily.STORY_DOWNLOAD)) {
                stories.addPreference(toggle(context, Settings.DOWNLOAD_STORIES,
                        L10n.t("Add Save to every story menu, using your download quality. Off or paused, Facebook only saves your own stories.")));
                // Read as each story's menu opens, so a change shows on the next menu.
                stories.addPreference(toggle(context, Settings.SAVE_STORY_PHOTOS,
                        L10n.t("Adds Save photo to any story that carries a picture beside its video, like a photo "
                                + "story with music that Facebook didn't mark as one. On a video story it saves the "
                                + "cover picture. Off by default, since it hasn't been tried on a real account yet.")));
            }
            if (build.contains(PatchFamily.STORY_UPLOAD_HD)) {
                // Read as each Story's upload is set up, so a change applies to the next one you post.
                stories.addPreference(toggle(context, Settings.UPLOAD_STORIES_IN_HD,
                        L10n.t("Videos you post to your Story ask Facebook for its high upload quality instead of "
                                + "standard. Applies to the next Story you post.")));
                // Read as each Story photo is saved for its upload, so a change applies to the next one (#659).
                stories.addPreference(toggle(context, Settings.UPLOAD_STORY_PHOTOS_IN_HD,
                        L10n.t("Photos you post to your Story are saved at full JPEG quality, 100 instead of "
                                + "Facebook's 90, before they go up. Facebook still compresses them again on its "
                                + "servers. Applies to the next Story you post.")));
            }
            if (build.contains(PatchFamily.PHOTO_UPLOAD_HD)) {
                // Read as each photo's upload is set up, so a change applies to the next one you post.
                stories.addPreference(toggle(context, Settings.UPLOAD_PHOTOS_IN_HD,
                        L10n.t("Photos you post to your feed go up through Facebook's own HD upload, up to 6144 "
                                + "pixels on the long side instead of 2048. Applies to the next photo you post.")));
            }
            if (build.contains(PatchFamily.STORY_MUSIC_LENGTH)) {
                // Read each time a song is picked, so a change applies from the next one.
                stories.addPreference(toggle(context, Settings.LONGER_STORY_MUSIC,
                        L10n.t("A song you add to a photo for your Story plays for up to 30 seconds instead of 15. "
                                + "Applies to the next song you pick.")));
            }
            if (build.contains(PatchFamily.STORIES_TRAY_CIRCLES)) {
                // Read as each tile appears, so a change shows the next time Home loads its stories.
                stories.addPreference(toggle(context, Settings.STORIES_TRAY_CIRCLES,
                        L10n.t("Draws the stories row on Home as round pictures, like Instagram. Applies the next time "
                                + "Home loads its stories.")));
                stories.addPreference(HushfacebookPreferenceFragment.sizeRow(context));
            }
            if (storyNamesBoxed(build)) {
                // Show full post text's story half (#490), asked as each name is built.
                stories.addPreference(toggle(context, Settings.DIM_STORY_NAMES,
                        L10n.t("Names in the stories row and on an open story sit on a dark box, so a bright story "
                                + "doesn't hide them. Box darkness under Reels and Watch sets how dark. A change shows "
                                + "the next time the stories load.")));
            }
            if (build.contains(PatchFamily.STORY_TAPS)) {
                // Read on each tap, so a change shows from the next one.
                stories.addPreference(toggle(context, Settings.STORY_PLAY_BUTTON,
                        L10n.t("A tap in the middle of a story shows a play and pause button, like Reels. Taps on the "
                                + "sides still change stories.")));
                stories.addPreference(toggle(context, Settings.STORY_DOUBLE_TAP,
                        L10n.t("Stories change only on a double tap, the left side for the one before and anywhere else "
                                + "for the next. A single tap pauses or plays the story, or shows the play button when "
                                + "that's on.")));
            }
            if (build.contains(PatchFamily.REEL_HOLD)) {
                // Asked as each finger lands, so a change shows from the next hold.
                stories.addPreference(toggle(context, Settings.HOLD_STORY_FOR_2X,
                        L10n.t("Holding the right side of a video story plays it at double speed until you let go. Pull "
                                + "down before you let go to keep it at 2x, then tap the story to go back. A tap still "
                                + "changes stories, and a hold anywhere else still pauses.")));
            }
            if (build.contains(PatchFamily.ASK_BEFORE_LIKE)) {
                // Read on each tap, so a change shows on the next one.
                stories.addPreference(toggle(context, Settings.ASK_BEFORE_REACTING_TO_STORIES,
                        L10n.t("A tap on a reaction at the bottom of a story asks first, and the story waits. Only "
                                + "Continue sends the reaction.")));
            }
            if (build.contains(PatchFamily.STORY_VIEWER_CLEANUP)) {
                // Read each time the part draws, so a change shows from the next story.
                stories.addPreference(toggle(context, Settings.HIDE_STORY_CREDITS,
                        L10n.t("Takes the song and effect credits off the line under the poster's name on a story. "
                                + "Applies from the next story you open.")));
                stories.addPreference(toggle(context, Settings.HIDE_STORY_REPLY_SUGGESTIONS,
                        L10n.t("Takes the row of suggested replies off the bottom of a story. The reply box stays. "
                                + "Applies from the next story you open.")));
                stories.addPreference(toggle(context, Settings.HIDE_STORY_SUBSCRIBE,
                        L10n.t("Takes the Subscribe button off the top of a story. Applies from the next story you open.")));
                stories.addPreference(toggle(context, Settings.HIDE_STORY_FOLLOW,
                        L10n.t("Takes the Follow button off the top of a story from someone you don't follow. "
                                + "Applies from the next story you open.")));
                stories.addPreference(toggle(context, Settings.HIDE_STORY_REPLY_BAR,
                        L10n.t("Takes the bar off the bottom of other people's stories, with the repost button, the "
                                + "Send message box and the quick reactions. Swiping up doesn't open the reply sheet "
                                + "either. Applies from the next story you open.")));
                stories.addPreference(toggle(context, Settings.HIDE_STORY_UP_NEXT,
                        L10n.t("Starts the next stories right away, without the Up next card that counts down over "
                                + "the first one. Applies the next time you open stories.")));
                stories.addPreference(toggle(context, Settings.HIDE_STORY_INTEREST_PROMPT,
                        L10n.t("Stops the question that pops up over a Page's story asking if you're interested in "
                                + "stories from it, and the story keeps playing. Applies from the next story you open.")));
                stories.addPreference(toggle(context, Settings.HIDE_STORY_CREATE_CARDS,
                        L10n.t("Takes out the cards between stories that ask you to make one, including the full "
                                + "screen card that asks you to continue the story with photos from your gallery. "
                                + "Applies the next time you open stories.")));
                stories.addPreference(toggle(context, Settings.STORY_PROGRESS_BAR,
                        L10n.t("Shows a thin bar along the bottom of a story that fills as it plays, like the one on Reels.")));
                stories.addPreference(toggle(context, Settings.STORY_FLAT_SLIDE,
                        L10n.t("Swiping to the next or previous person's stories slides them across instead of "
                                + "turning them like a cube. Applies from your next swipe.")));
                stories.addPreference(toggle(context, Settings.SHOW_STORY_TIME,
                        L10n.t("Stories that leave out how long ago they were posted, like a Page's, show it next to "
                                + "the name the way a friend's story does. Applies from the next story you open.")));
            }
            if (build.contains(PatchFamily.STORY_RINGS)) {
                // Read each time a picture draws, so a change shows on what's drawn after it.
                stories.addPreference(toggle(context, Settings.HIDE_FEED_STORY_RINGS,
                        L10n.t("Takes the story and LIVE rings off the profile pictures at the top of posts. Tapping "
                                + "the picture opens the profile. Applies to posts drawn after the change.")));
                stories.addPreference(toggle(context, Settings.HIDE_COMMENT_STORY_RINGS,
                        L10n.t("Takes the story ring off the profile pictures next to comments. Applies to comments "
                                + "drawn after the change.")));
                stories.addPreference(toggle(context, Settings.HIDE_PROFILE_STORY_RINGS,
                        L10n.t("Takes the story and LIVE rings off the picture on a profile, and in the lists and "
                                + "search results that show it the same way. Applies the next time the picture draws.")));
            }
            if (build.contains(PatchFamily.TAP_TO_PLAY)) {
                // Read as each story's video draws, so a change shows on the story that's open.
                stories.addPreference(toggle(context, Settings.STORY_SEEK_BAR,
                        L10n.t("Shows a bar along the bottom of a video story that you drag to move through it. The "
                                + "story waits while you drag. Progress bar at the bottom makes way for it on video stories.")));
                stories.addPreference(toggle(context, Settings.STORY_SEEK_BAR_FADE,
                        L10n.t("With Seek bar on stories on, the bar fades a few seconds after the story starts or you "
                                + "last touched it. A touch or a pause brings it back."))
                        .needs(Settings.STORY_SEEK_BAR));
                stories.addPreference(toggle(context, Settings.STORY_SEEK_BAR_TIMES,
                        L10n.t("With Seek bar on stories on, the time so far and the story's length show at the "
                                + "right end of the bar, like 0:03 / 0:15."))
                        .needs(Settings.STORY_SEEK_BAR));
            }
            if (build.contains(PatchFamily.PINCH_TO_ZOOM)) {
                // Asked as each second finger lands, so a change shows from the next pinch.
                stories.addPreference(toggle(context, Settings.PINCH_TO_ZOOM,
                        L10n.t("Pinch a story, a video in your feed, or a photo on someone's profile or in Photo carousel "
                                + "to zoom in. It goes back when you let go.")));
                stories.addPreference(toggle(context, Settings.PINCH_TO_ZOOM_KEEP,
                        L10n.t("With Pinch to zoom on, the photo or story stays zoomed when you let go, and a story "
                                + "stays paused. Drag with one finger or pinch again. Tap or press Back when you're done."))
                        .needs(Settings.PINCH_TO_ZOOM));
                stories.addPreference(toggle(context, Settings.PINCH_TO_ZOOM_DOUBLE_TAP,
                        L10n.t("With Pinch to zoom on, double tap a photo on a profile to zoom in where you tapped, "
                                + "and double tap again to put it back. A single tap still opens the photo, a moment later."))
                        .needs(Settings.PINCH_TO_ZOOM));
                stories.addPreference(toggle(context, Settings.PINCH_TO_ZOOM_DIM,
                        L10n.t("With Pinch to zoom on, the screen around a photo or story darkens as you zoom in. "
                                + "Turn it off to keep the rest of the screen as it is."))
                        .needs(Settings.PINCH_TO_ZOOM));
                stories.addPreference(toggle(context, Settings.PINCH_TO_ZOOM_LIVE,
                        L10n.t("With Pinch to zoom on, a video you zoom keeps playing, stories included. "
                                + "To zoom a story on a still frame, hold it first and then pinch. "
                                + "With Stay zoomed on too, press and hold the zoom to pause the video, and again to play it."))
                        .needs(Settings.PINCH_TO_ZOOM));
                // Asked as each second finger lands on a reel (#707).
                stories.addPreference(toggle(context, Settings.PINCH_TO_ZOOM_REELS,
                        L10n.t("With Pinch to zoom on, pinch a reel on the Reels tab or one open full screen to zoom in "
                                + "while it plays. It goes back when you let go, and anything you do with one finger works "
                                + "as before. With Fill the screen with reels on, this zoom takes over the pinch that shows "
                                + "a reel whole."))
                        .needs(Settings.PINCH_TO_ZOOM));
                // Asked as each zoom on a reel starts (#721).
                stories.addPreference(toggle(context, Settings.PINCH_TO_ZOOM_KEEP_REELS,
                        L10n.t("With Pinch to zoom reels on, a reel stays zoomed when you let go and keeps playing. "
                                + "Drag with one finger or pinch again. Tap or press Back when you're done, then swipe "
                                + "to the next reel."))
                        .needs(Settings.PINCH_TO_ZOOM_REELS));
            }
        }
    }

    /**
     * Comments: the order they open in, Meta AI's summaries of them, what the comment box and the
     * Like button offer, and how far up the sheet opens.
     */
    static void comments(HushfacebookPreferenceFragment page, PreferenceScreen screen, Context context,
            Set<PatchFamily> build) {
        boolean order = build.contains(PatchFamily.DEFAULT_COMMENT_ORDER);
        boolean summaries = build.contains(PatchFamily.META_AI_SUMMARIES);
        boolean options = build.contains(PatchFamily.COMMENT_SHEET_OPTIONS);
        boolean reactions = build.contains(PatchFamily.POST_PROMPTS);
        boolean fullHeight = build.contains(PatchFamily.FULL_HEIGHT_COMMENTS);
        boolean tags = build.contains(PatchFamily.TAG_SUGGESTIONS);
        boolean pictures = build.contains(PatchFamily.PROFILE_PICTURES);
        boolean ask = build.contains(PatchFamily.ASK_BEFORE_LIKE);
        boolean fold = build.contains(PatchFamily.FOLD_LONG_TEXT);
        boolean translate = build.contains(PatchFamily.AUTO_TRANSLATION);
        if (!order && !summaries && !options && !reactions && !fullHeight && !tags && !pictures && !ask && !fold
                && !translate) return;
        PreferenceCategory comments = category(screen, L10n.t("Comments and writing"));
        if (order) {
            comments.addPreference(toggle(context, Settings.DEFAULT_COMMENT_ORDER,
                    L10n.t("Use the order below. A choice made on a post lasts until restart. Links to comments keep Facebook's order.")));
            comments.addPreference(commentOrderRow(context));
            comments.addPreference(toggle(context, Settings.COMMENT_ORDER_IN_POST_MENU,
                    L10n.t("Adds Comment order to a post's three-dot menu, for accounts whose comments show no order to pick. "
                            + "The order you pick there is how that post's comments open until restart.")));
        }
        if (summaries) {
            comments.addPreference(toggle(context, Settings.HIDE_META_AI_SUMMARIES,
                    L10n.t("Hides Meta AI's summary at the top of comments and the comment summary under a post's buttons. The "
                            + "comments themselves stay.")));
        }
        if (reactions) {
            comments.addPreference(toggle(context, Settings.HIDE_COMMENT_REACTIONS,
                    L10n.t("Hides the stacked reaction icons in the corner of a comment. The space stays, so a tap "
                            + "where they were still opens the list of reactions.")));
            comments.addPreference(toggle(context, Settings.HIDE_COMMENT_REACTION_COUNTS,
                    L10n.t("Hides the number next to the reaction icons on a comment. The icons stay, and a tap on them "
                            + "still opens the list of reactions.")));
        }
        if (pictures) {
            // Read as each comment is built, so a change shows on the comments drawn after it.
            comments.addPreference(toggle(context, Settings.HIDE_COMMENT_PROFILE_PICTURES,
                    L10n.t("Takes the profile picture off comments, so the name and text start where the picture "
                            + "was. A change shows on the comments drawn after it.")));
            comments.addPreference(HushfacebookPreferenceFragment.commentPictureSizeRow(context));
        }
        if (translate) {
            // Read as each comment's See translation link is built, so a change shows on the comments drawn after it.
            comments.addPreference(toggle(context, Settings.TRANSLATE_EVERY_COMMENT,
                    L10n.t("Comments in another language show Facebook's translation as they load, as if you'd tapped "
                            + "See translation on each one.")));
        }
        if (fold) {
            // Read as each comment's text is cut, so a change shows on the comments drawn after it.
            comments.addPreference(foldCommentsRow(context));
        }
        if (ask) {
            // Read on each tap, so a change shows on the next one.
            comments.addPreference(toggle(context, Settings.ASK_BEFORE_LIKING_COMMENTS,
                    L10n.t("A tap on Like under a comment, or a reaction picked on a held comment, asks first, and only "
                            + "Continue goes ahead.")));
        }
        if (options) {
            comments.addPreference(toggle(context, Settings.LIKE_ONLY,
                    L10n.t("A long press on Like doesn't open the reactions. A tap still likes.")));
            // Read wherever the switches it stands for are read, so a change shows on the next comments drawn (#694).
            comments.addPreference(toggle(context, Settings.VIEW_ONLY_COMMENTS,
                    L10n.t("Comments are for reading only. Like, Reply and the thumbs-down leave the row under each "
                            + "comment, the comment box goes away, and holding a comment no longer offers reactions or "
                            + "Reply. Copy stays.")));
            if (build.contains(PatchFamily.REEL_GESTURES)) {
                // Read at each finger-down, which only Reel gestures' touch hook sees, so a change
                // shows on the next hold (#657).
                comments.addPreference(toggle(context, Settings.SKIP_HOLD_THAT_STOPS_SCROLL,
                        L10n.t("A finger that stops the feed mid-scroll, or drags it, and then stays down doesn't open "
                                + "the reactions, on Like or with Hold a feed photo to react. Holding on a still feed "
                                + "works as before.")));
            }
            comments.addPreference(toggle(context, Settings.HIDE_COMMENT_GIF_STICKER_BUTTONS,
                    L10n.t("The comment box loses its GIF and sticker buttons. Typing, photos and posting work as before.")));
            // Read as the comment box's drawer makes its stickers' page, so a change shows on the next one opened (#624).
            comments.addPreference(toggle(context, Settings.PLAIN_COMMENT_EMOJI,
                    L10n.t("The sticker button in the comment box opens plain emoji in place of Facebook's stickers. A tap "
                            + "types the emoji into your comment, and nothing is sent until you tap Send.")));
            comments.addPreference(toggle(context, Settings.HIDE_COMMENT_STICKERS,
                    L10n.t("The comment box loses its sticker and avatar buttons, and the panel its GIF button opens has "
                            + "no stickers in it, so a stray tap can't post one. With Plain emoji in comments on, the "
                            + "sticker button stays and opens the emoji.")));
            comments.addPreference(toggle(context, Settings.HIDE_COMMENT_EMOJI_ROW,
                    L10n.t("The row of emoji over the comment box goes away. You can still type emoji from your keyboard.")));
            // Read as each held comment is built, so a change shows on the next one held (#607).
            comments.addPreference(toggle(context, Settings.HIDE_HELD_COMMENT_REACTIONS,
                    L10n.t("Holding a comment no longer shows the row of reactions above it. Like under the comment still works.")));
            comments.addPreference(toggle(context, Settings.HIDE_HELD_COMMENT_REPLY,
                    L10n.t("Holding a comment no longer offers Reply. The Reply under the comment stays.")));
            comments.addPreference(toggle(context, Settings.HIDE_HELD_COMMENT_COPY,
                    L10n.t("Holding a comment no longer offers Copy.")));
            comments.addPreference(toggle(context, Settings.HIDE_HELD_COMMENT_REPORT,
                    L10n.t("Holding a comment no longer offers Report comment or Report to group admins.")));
            comments.addPreference(toggle(context, Settings.HIDE_HELD_COMMENT_HIDE,
                    L10n.t("Holding a comment no longer offers Hide comment. A held comment left with nothing to offer does nothing at all.")));
            comments.addPreference(toggle(context, Settings.HIDE_HELD_COMMENT_SHARE,
                    L10n.t("Holding a comment no longer offers Share comment, or sharing it to a group.")));
            comments.addPreference(toggle(context, Settings.HIDE_HELD_COMMENT_EDIT_HISTORY,
                    L10n.t("Holding a comment that was edited no longer offers View edit history.")));
            comments.addPreference(toggle(context, Settings.KEEP_COMMENT_KEYBOARD_CLOSED,
                    L10n.t("Comments open without the keyboard popping up, even on a post with no comments yet. Tap the comment box when you want to write.")));
            comments.addPreference(toggle(context, Settings.KEEP_COMMENTS_CLOSED_ON_TEXT_TAP,
                    L10n.t("A tap on a post's text no longer opens its comments. The Comment button still does.")));
            comments.addPreference(toggle(context, Settings.HIDE_COMMENT_BOX_LINE,
                    L10n.t("The thin line along the top of the comment box goes away.")));
            comments.addPreference(toggle(context, Settings.HIDE_COMMENT_BOX,
                    L10n.t("The Write a comment box under a post's comments goes away. You can still read every comment.")));
            comments.addPreference(toggle(context, Settings.HIDE_VIDEO_COMMENT_COMPOSER,
                    L10n.t("The Add a comment box under a full-screen video goes away. Comment boxes on posts stay.")));
            comments.addPreference(toggle(context, Settings.HIDE_LIVE_COMMENT_BAR,
                    L10n.t("The comment box and the row of reactions along the bottom of a live video go away, so a stray tap can't send one. The live comments stay.")));
            comments.addPreference(toggle(context, Settings.OPEN_REPLY_THREADS,
                    L10n.t("Comments show their replies right away, so there's no View replies to tap.")));
            comments.addPreference(toggle(context, Settings.LOAD_WHOLE_REPLY_THREADS,
                    L10n.t("An open reply thread keeps loading as you scroll, so there's no View more replies to tap.")));
            comments.addPreference(toggle(context, Settings.MISSING_REPLIES_ON_WEB,
                    L10n.t("When you tap View replies and Facebook sends none back, the comment opens on Facebook's website, "
                            + "right in the app. You're signed out there, so it works for public posts.")));
            comments.addPreference(toggle(context, Settings.SHOW_HIDDEN_COMMENTS,
                    L10n.t("Comments Facebook tucks away behind View hidden comments load by themselves when you scroll to "
                            + "that row, the same as tapping it. Hidden replies too.")));
            comments.addPreference(toggle(context, Settings.HIDE_REPLIES_BUTTON,
                    L10n.t("An open reply thread gets a Hide replies button, so you can close it again after reading.")));
            comments.addPreference(toggle(context, Settings.TAP_ANYWHERE_ON_VIEW_MORE_REPLIES,
                    L10n.t("The whole View more replies row opens the replies, not just its words.")));
            comments.addPreference(toggle(context, Settings.HIDE_POST_COMMENT_PREVIEWS,
                    L10n.t("Feed posts stop showing a few comments under their buttons. Tap Comment to read them all.")));
            comments.addPreference(toggle(context, Settings.HIDE_COMMENT_DOWNVOTE_BUTTON,
                    L10n.t("Takes the thumbs-down off comments. Like and Reply stay.")));
            comments.addPreference(toggle(context, Settings.HIDE_COMMENT_LIKE_BUTTON,
                    L10n.t("Takes Like off the row under comments. Reply and the reaction count stay.")));
            comments.addPreference(toggle(context, Settings.HIDE_COMMENT_REPLY_BUTTON,
                    L10n.t("Takes Reply off the row under comments. View replies, Like and the reaction count stay.")));
            comments.addPreference(toggle(context, Settings.HIDE_COMMENTER_BADGES,
                    L10n.t("Takes Top fan, Subscriber and the other badges off commenters' names. The name and the comment stay.")));
            comments.addPreference(toggle(context, Settings.COMMENT_BLOCK_BUTTON,
                    L10n.t("The thumbs-down on a comment becomes Block. One tap opens Facebook's own block screen for that person.")));
            comments.addPreference(toggle(context, Settings.REACTOR_BLOCK_BUTTON,
                    L10n.t("In the list of people who reacted to a post, the button on each row, like Add friend or Message, becomes Block. One tap opens Facebook's own block screen.")));
            comments.addPreference(toggle(context, Settings.HOLD_REACTOR_PICTURE,
                    L10n.t("In the list of people who reacted to a post, hold a person's picture to see it big. Previous and Next go through everyone's pictures in the list's order. A tap or Back closes it, and a plain tap still opens their profile. The list loads bigger pictures while this is on.")));
            comments.addPreference(toggle(context, Settings.TAP_REACTOR_PICTURE,
                    L10n.t("With Hold a profile picture to see it bigger on, a single tap on a person's picture opens it big too. A tap on their name or anywhere else on the row still opens their profile."))
                    .needs(Settings.HOLD_REACTOR_PICTURE));
            comments.addPreference(toggle(context, Settings.POST_MENU_BLOCK,
                    L10n.t("A post's menu gets Block and the name of the person who posted it. One tap opens Facebook's own block screen for that person.")));
            comments.addPreference(toggle(context, Settings.HIDE_RELATED_GROUPS_UNDER_COMMENTS,
                    L10n.t("A group post's comments end without the Related groups list and its Join buttons.")));
            comments.addPreference(toggle(context, Settings.HIDE_SHOP_LINK_COMMENTS,
                    L10n.t("Hides comments that link to a shop like Shopee, Lazada or Amazon, along with their replies.")));
            // The words are the feed's own lists, edited on the Feed page, so the switch shows
            // only in a build that has them.
            if (build.contains(PatchFamily.POST_WORDS)) {
                comments.addPreference(toggle(context, Settings.HIDE_COMMENTS_WITH_WORDS,
                        L10n.t("Hides comments containing a word from your Words to hide list in News feed, along with their "
                                + "replies. Words that keep a post keep a comment too.")));
            }
            comments.addPreference(toggle(context, Settings.HIDE_INCOMING_COMMENT_TYPING,
                    L10n.t("Takes away the line that says someone is typing a comment. Your own typing is a separate switch under Privacy.")));
            comments.addPreference(toggle(context, Settings.HIDE_NEW_COMMENTS_PILL,
                    L10n.t("The \"new comments\" bubble no longer pops up while you read comments. New comments still show in the list.")));
            // Read as each comment's row is built, so a change shows on the comments drawn after it.
            comments.addPreference(toggle(context, Settings.SHOW_EVERY_COMMENT_REACTION,
                    L10n.t("Where Facebook shows only a comment's top reaction next to its count, keeps Like, Reply and every "
                            + "reaction instead. A change shows on the comments drawn after it.")));
            comments.addPreference(reactionCountsRow(context));
        }
        if (fullHeight) {
            comments.addPreference(commentsHeightRow(context));
            // The pause goes through Tap to play's player bridge (#266).
            if (build.contains(PatchFamily.TAP_TO_PLAY)) {
                comments.addPreference(toggle(context, Settings.PAUSE_REELS_UNDER_COMMENTS,
                        L10n.t("A reel stops while you read its comments and plays on from the same spot when you close "
                                + "them.")));
            }
            // Facebook's own tap on the reel does the playing and pausing, or on the Reels tab Tap to play's bridge (#315).
            comments.addPreference(toggle(context, Settings.TAP_REELS_ABOVE_COMMENTS,
                    L10n.t("Tapping the reel above its comments plays or pauses it, and the comments stay open. "
                            + "Works while comments open part way up, not at full height.")));
            comments.addPreference(toggle(context, Settings.SEARCH_COMMENTS,
                    L10n.t("A magnifier at the top of the comments opens a search box that finds the comments with "
                            + "your words.")));
            // The comments leave the list through Comment sheet options' hooks on the comment and the list.
            if (options) {
                comments.addPreference(toggle(context, Settings.FILTER_COMMENT_SEARCH,
                        L10n.t("While the search box holds words, comments without them are hidden. Clearing the "
                                + "box brings them back.")));
            }
        }
        // Writing had a section of its own for this one switch.
        if (tags) {
            subheading(comments, L10n.t("Writing"));
            comments.addPreference(toggle(context, Settings.TAG_SUGGESTIONS_ONLY_AFTER_AT,
                    L10n.t("Type @ before Facebook suggests someone to tag in posts or comments. Your text stays unchanged.")));
        }
    }

    /**
     * Opens Facebook's own settings, where Preferences has Reaction preferences and its switches
     * for hiding reaction counts. Facebook keeps those on its servers, so Hushfacebook doesn't
     * rebuild them.
     */
    static Preference reactionCountsRow(Context context) {
        Preference row = new Row(context);
        row.setTitle(L10n.t("Hide reaction counts"));
        row.setSummary(L10n.t("Facebook has its own setting for this. Open Facebook's settings, then Preferences "
                + "and Reaction preferences."));
        row.setPersistent(false);
        row.setOnPreferenceClickListener(p -> {
            if (!CommentSheetOptions.openReactionSettings(p.getContext())) {
                Utils.showToastLong(L10n.t("Didn't open. See Preferences in Facebook's settings."));
            }
            return true;
        });
        // No icon: it shares a card with switches, which have none, and an icon would push its text in.
        return row;
    }
}
