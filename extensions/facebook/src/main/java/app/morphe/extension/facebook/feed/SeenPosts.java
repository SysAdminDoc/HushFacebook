/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Function;
import java.util.function.LongSupplier;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.misc.BreakTimer;
import app.morphe.extension.facebook.misc.ViewerAccount;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsStatus;
import app.morphe.extension.facebook.stories.FeedStories;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Posts you've already scrolled past stay out of the feed on later loads.
 *
 * <p>Facebook's viewport logger decides a post was seen: when a post leaves the screen after being
 * on it long enough to count as a view (250 ms), its dwell runnable would call
 * {@code persistSeenState} with the feed unit, except on the News Feed itself, where Facebook skips
 * that call. The patch hands the same unit to {@link #seen} right after the dwell check, before the
 * News Feed skip, so the dwell is Facebook's own on every surface, and it fires as the post leaves,
 * which means the post on screen is never judged. {@link #seen} remembers each post separately from playback. The feed guard asks {@link #hideReason} for every unit it's about to add, and a
 * remembered one is dropped before Facebook adds it.
 *
 * <p>A post you reacted to counts as seen too (#790): when one the list doesn't hold comes into the
 * feed with its feedback saying you reacted, it's remembered right there and judged like any other.
 * An edge swapped in over one already in the feed is left alone, since that can be the post you
 * just reacted to, mid-update.
 *
 * <p>A post is known by its comment thread where it has one (#790). Facebook can hand the same post
 * out again as another story, with a story id and cache id of its own, but its likes and comments
 * are the same ones, so their id stays.
 *
 * <p>A post on screen for 250 ms counts, so a quick scroll remembers posts nobody read (#186). With
 * Let each post come back once on, a post seen once is let through the first time it comes back
 * and marked as back, and only scrolling past it again hides it from then on. The mark is kept
 * with the post, so a restart doesn't hand out a second return.
 *
 * <p>Only a short hash of each id is kept, in one file in the app's own storage with the time it was
 * seen. It never leaves the phone and isn't part of an exported settings file. At most {@link #CAP}
 * posts are kept, the oldest forgotten first, and a post is forgotten once it's older than the days
 * the setting names: on a lookup, and for every post when the file is read and each time it's
 * written, so nothing sits in it past its days. A time up to a day ahead of the clock, as after a
 * small correction, counts as now, so a post just seen stays hidden. A time more than a day ahead,
 * as after the clock was set far back, counts as past rather than keeping a post hidden longer.
 * Every write is off the main thread, and an empty list leaves no file.
 *
 * <p>Each Facebook account signed in here has a list and a file of its own ({@link ViewerAccount}),
 * read the first time that account's feed asks. Until the account is known nothing is hidden, and a
 * post seen then goes on its list once it is.
 *
 * <p>Turning the switch off forgets every account's list: the settings screen empties them as the
 * switch goes off, and a hook that finds the switch off (after an import or a reset turned it off)
 * empties them once. Forget seen posts empties the list of the account you're on, whatever the
 * switch says.
 *
 * <p>Off, paused, before the settings are ready, or when anything here fails, nothing is hidden and
 * nothing is remembered. A pause keeps the list as it was.
 */
public final class SeenPosts {
    /** How long a seen post stays hidden. */
    public enum Keep {
        ONE_DAY(1, "1_day"),
        THREE_DAYS(3, "3_days"),
        SEVEN_DAYS(7, "7_days"),
        THIRTY_DAYS(30, "30_days"),
        NINETY_DAYS(90, "90_days");

        public final int days;

        /** What a settings file holds for this choice. It never changes once written. */
        public final String fileValue;

        Keep(int days, String fileValue) {
            this.days = days;
            this.fileValue = fileValue;
        }

        /** The choice a settings file names, or null when it names none this build knows. */
        @Nullable
        public static Keep fromFile(@Nullable Object value) {
            if (!(value instanceof String)) return null;
            for (Keep keep : values()) {
                if (keep.fileValue.equals(value)) return keep;
            }
            return null;
        }
    }

    /** The longest choice, which a store read before the settings are ready keeps to, so nothing goes early. */
    static final Keep LONGEST = Keep.values()[Keep.values().length - 1];

    /** Most posts remembered, about 220 a day for 90 days (#317). The oldest go first. */
    static final int CAP = 20_000;

    /** Counted under the patch's name each time a seen post is kept out of the feed. */
    static final String HIDDEN = "Already seen posts hidden";
    /** Counted when a seen post is new to the store. */
    static final String REMEMBERED = "Seen posts remembered";
    /** Counted when a seen post's unit gave no id to remember it by. */
    static final String NO_ID = "Seen posts with no id";
    /** Counted when a post you reacted to is new to the store as it comes back (#790). */
    static final String REACTED = "Seen posts you reacted to";
    /** Counted when a seen post came back as another story and its comment thread gave it away (#790). */
    static final String OTHER_STORY = "Seen posts back as another story";
    /** Counted when a post seen once is let back into the feed under Let each post come back once. */
    static final String LET_BACK = "Seen posts let back once";
    /**
     * The video side, each surface under a name of its own so a report says where a watched reel
     * was dropped or let through (#783), not only that something was: a video that played on and
     * is new to the store, Home's sideways Reels row, the Reels viewer's later pages, a watched reel
     * let back once in either, and a start whose checks never saw it play on.
     */
    static final String WATCHED = "Watched videos remembered";
    static final String ROW_HIDDEN = "Watched reels hidden from Home's Reels row";
    static final String PAGES_HIDDEN = "Watched reels hidden from Reels pages";
    static final String REELS_LET_BACK = "Watched reels let back once";
    static final String NOT_PLAYED_ON = "Video starts not counted as watched";

    /** Counted each time a post's Mark as read row puts a post on the list. */
    static final String MARKED = "Posts marked as read";

    /** The member the report names once a post's menu has been through the hook. */
    static final String MENU_ROW = "post menu Mark as read";

    /**
     * A story's feedback, and the two fields of it that say you reacted: {@code does_viewer_like},
     * and {@code viewer_feedback_reaction_info}, which only a post you reacted to holds. Facebook's
     * own like button code reads both by these hashes (591's dex loads each as a constant).
     */
    static final int FEEDBACK = "feedback".hashCode();
    static final int DOES_VIEWER_LIKE = "does_viewer_like".hashCode();
    static final int VIEWER_REACTION = "viewer_feedback_reaction_info".hashCode();

    /** Scrolled past once. A line in the file with no stage is this one. */
    static final int ONCE = 1;
    /** Seen once and let back into the feed once, not scrolled past since. */
    static final int BACK = 2;
    /** Scrolled past again after coming back, so it's hidden whatever the come-back switch says. */
    static final int AGAIN = 3;

    /** What the guard does with a post: leave it, hide it, or let it back for its one return. */
    static final int SHOW = 0;
    static final int HIDE = 1;
    static final int SHOW_ONCE_MORE = 2;

    /** The reason the feed counts a hidden post under. */
    static final String REASON = "already seen";

    private static final String FAMILY = FamilyNames.SEEN_POSTS;
    private static final String FILE_NAME = "hushfacebook_seen_posts.txt";
    private static final long DAY_MS = 24L * 60 * 60 * 1000;
    /** How far ahead of the clock a time may be and still count as now. */
    static final long CLOCK_SLACK_MS = DAY_MS;
    private static final long WRITE_DELAY_MS = 5_000;
    /**
     * Writes in a row that didn't land, each tried again after {@link #WRITE_DELAY_MS}. Past this
     * many the store stays marked for a write, and the next post remembered tries again. A Forget
     * starts the count over.
     */
    static final int MAX_RETRIES = 5;

    /** A remembered post: when it was last seen, and how far it got ({@link #ONCE}, {@link #BACK}, {@link #AGAIN}). */
    private static final class Seen {
        final long at;
        int stage;

        Seen(long at, int stage) {
            this.at = at;
            this.stage = stage;
        }
    }

    /** One account's list. Guarded by {@link #STORE}. */
    private static final class Kept {
        /** What the account's file name ends in ({@link ViewerAccount#current}). */
        final String account;
        /** Id to when it was seen and its stage, oldest first. */
        final LinkedHashMap<String, Seen> posts = new LinkedHashMap<>();
        boolean loaded;
        boolean dirty;
        /** The file is there and couldn't be read, so it isn't written over until the list is emptied. */
        boolean unread;
        /** Emptying the list gives it a new one, which ends the checks of playback that began before. */
        long generation = ++generations;

        Kept(String account) {
            this.account = account;
        }
    }

    /** Every account's list in this run, by {@link Kept#account}. Guarded by itself, the lists with it. */
    private static final Map<String, Kept> STORE = new HashMap<>();
    /** Held across a write, so two writes land in the order their lists were taken. */
    private static final Object WRITE = new Object();
    private static boolean writeScheduled;
    /** Writes that didn't land since the last one that did. Guarded by STORE. */
    private static int failedWrites;
    /** Set while a write {@link #flush} started hasn't finished, so Facebook isn't closed under it. */
    private static volatile boolean flushing;

    /**
     * Whether the switch going off emptied every list and nothing has been remembered since, so a
     * hook that finds the switch off doesn't empty them again for every post.
     */
    private static volatile boolean forgotten;
    /** The last number given to {@link Kept#generation}. Guarded by STORE. */
    private static long generations;
    /** {@link #videoGeneration} before the account is known. No list has it. */
    private static final long ACCOUNT_UNKNOWN = 0;

    @Nullable static Boolean inBuildForTests;
    @Nullable static File fileForTests;
    @Nullable static Runnable laterForTests;
    /** Runs a write at once instead of on a background thread, for tests. */
    @Nullable static Executor backgroundForTests;
    static LongSupplier clock = System::currentTimeMillis;

    /** The getCacheId() of a unit's class. One object, so a thread never pairs one class with another's reader. */
    private static final class CacheIdReader {
        final Class<?> owner;
        final Method reader;

        CacheIdReader(Class<?> owner, Method reader) {
            this.owner = owner;
            this.reader = reader;
        }
    }

    @Nullable private static volatile CacheIdReader cacheIdReader;
    /** The playback key of the video started last, which {@link #playedReel} leaves alone. */
    @Nullable private static volatile String playingVideo;
    /** When {@link #playingVideo} started, on {@link #clock}. */
    private static volatile long playingSince;
    /**
     * How long the video started last keeps its pass on the Reels pages. Long enough for any reel
     * still playing, so a page can't pull it from under you, but no longer: kept until another
     * started, the last one watched came back at the top of the next visit to Reels (#783).
     */
    static final long PLAYING_KEEP_MS = 10 * 60_000L;
    private static final String REELS_PAGES = "reels pages";

    private SeenPosts() {
    }

    private static boolean inBuild() {
        Boolean forTests = inBuildForTests;
        return forTests != null ? forTests : SettingsStatus.seenPosts();
    }

    /**
     * Injection point, in the viewport logger's dwell runnable right after its seen check: the feed
     * unit Facebook just decided you've seen. Remembers it while the switch is on, and hands a post to
     * Take breaks' post count while that's on ({@link BreakTimer#postSeen}). Never throws, and
     * changes nothing about what Facebook does.
     */
    public static void seen(Object unit) {
        try {
            HookStatus.invoked(FAMILY);
            if (unit == null || !Utils.settingsReady()) return;
            // The row by the short id the feed guard's own line gives it, so a log can tell a row
            // this run's request brought from one Facebook drew without the guard seeing it.
            Logger.printDebug(() -> "Feed row seen: " + FeedFilter.typeName(unit) + " id=" + shortId(unit));
            // Stories between posts you scrolled past leave from your next visit (#737), whatever this switch says.
            if (FeedFilter.storiesRowReason(FeedFilter.typeName(unit)) != null) FeedStories.cameIntoView(unit);
            // Take breaks counts the posts you scrolled past, whatever this switch says.
            if (BreakTimer.countingPosts()) {
                String post = postKey(unit);
                if (post != null) BreakTimer.postSeen(post);
            }
            if (!Settings.HIDE_SEEN_POSTS.savedValue()) {
                forgetWhileOff();
                return;
            }
            if (!Settings.HIDE_SEEN_POSTS.get()) return;
            if (!isPost(unit)) return;
            String cache = idOf(unit);
            String id = dwellKey(unit, cache, Settings.SEEN_POSTS_COME_BACK_ONCE.get() ? videoKey(unit) : null);
            if (id == null) {
                HookStatus.counted(FAMILY, NO_ID);
                return;
            }
            HookStatus.bound(FAMILY, "seen state");
            seenAs(id, storyKey(unit));
            if (remember(id, olderKeys(unit, cache), clock.getAsLong())) HookStatus.counted(FAMILY, REMEMBERED);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "seen state", failure);
        }
    }

    /**
     * Injection point, right after Facebook fills a post's three-dot menu, where Download any video
     * adds its row: Mark as read, for a post that keeps coming back because it went by too fast for
     * Facebook to count it as seen (#790). A tap puts the post on the list as seen for good, so the
     * next load hides it even with Let each post come back once on. Nothing goes to Facebook. Only a
     * post with an id it can be remembered by gets the row, and only with the switch on. There's no
     * Mark as unread: the post is on screen, so Facebook's own seen count would put it back. [icon]
     * is Download any video's, which the shared helper hands every item, and isn't used. Never
     * throws: this runs inside Facebook's menu code.
     */
    public static void addMenuRow(Menu menu, View anchor, Object item, int icon) {
        try {
            if (menu == null || item == null || !inBuild() || !Utils.settingsReady()) return;
            if (!Settings.HIDE_SEEN_POSTS.get()) return;
            HookStatus.bound(FAMILY, MENU_ROW);
            if (!isPost(item)) return;
            String cache = idOf(item);
            String id = dwellKey(item, cache, null);
            if (id == null) return;
            String[] older = olderKeys(item, cache);
            MenuItem entry = menu.add(L10n.t("Mark as read"));
            if (entry == null) return;
            entry.setOnMenuItemClickListener(tapped -> {
                markRead(id, older, clock.getAsLong());
                HookStatus.counted(FAMILY, MARKED);
                Utils.showToastShort(L10n.t("Marked as read. Home won't show it again."));
                return true;
            });
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, MENU_ROW, failure);
        }
    }

    /**
     * Set by Show seen posts until Facebook restarts: Home's seen check hides nothing until the
     * process ends. Posts are still remembered, and the saved switch and the list stay as they are.
     */
    private static volatile boolean showingThisVisit;

    /** Turns Home's seen check off until Facebook restarts, or back on. Answers whether it's off now. */
    public static boolean toggleShowingThisVisit() {
        showingThisVisit = !showingThisVisit;
        return showingThisVisit;
    }

    /** Whether Home's seen check is off until Facebook restarts. */
    public static boolean showingThisVisit() {
        return showingThisVisit;
    }

    /** Puts [id] on the list as seen {@link #AGAIN} at [now], in place of its [older] keys. */
    private static void markRead(String id, String[] older, long now) {
        ViewerAccount.whenKnown(account -> {
            synchronized (STORE) {
                Kept list = listLocked(account);
                loadLocked(list);
                putLocked(list, id, older, new Seen(now, AGAIN));
            }
        });
    }

    /** The list of the account whose file name ends in [account], not read yet when it's new. */
    private static Kept listLocked(String account) {
        Kept list = STORE.get(account);
        if (list == null) {
            list = new Kept(account);
            STORE.put(account, list);
        }
        return list;
    }

    /** Puts [seen] on [list] as its newest post under [id], in place of its [older] keys. */
    private static void putLocked(Kept list, String id, String[] older, Seen seen) {
        list.posts.remove(id);
        for (String key : older) list.posts.remove(key);
        list.posts.put(id, seen);
        trimLocked(list);
        list.dirty = true;
        forgotten = false;
        scheduleWriteLocked();
    }

    /**
     * The feed guard's question about a unit it's about to add: {@link #REASON} when the post was
     * seen within the days the setting names and the switch is on, otherwise null. With Let each
     * post come back once on, a post seen once gets null the first time and is marked as back, and
     * {@link #REASON} only after it's been scrolled past again. Never throws.
     */
    @Nullable
    static String hideReason(@Nullable Object unit) {
        try {
            if (unit == null || !inBuild()) return null;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady()) return null;
            if (!Settings.HIDE_SEEN_POSTS.savedValue()) {
                forgetWhileOff();
                return null;
            }
            if (!Settings.HIDE_SEEN_POSTS.get() || showingThisVisit) return null;
            if (!isPost(unit)) return null;
            boolean once = Settings.SEEN_POSTS_COME_BACK_ONCE.get();
            String cache = idOf(unit);
            String video = videoKey(unit);
            String id = dwellKey(unit, cache, once ? video : null);
            if (id == null && video == null) return null;
            HookStatus.bound(FAMILY, "feed guard");
            long now = clock.getAsLong();
            long keep = Settings.SEEN_POSTS_KEEP.get().days * DAY_MS;
            String[] older = olderKeys(unit, cache);
            int verdict = id == null ? SHOW : judge(id, older, now, keep, once);
            if (video != null && !video.equals(id) && verdict != HIDE) {
                int watched = judge(video, NO_KEYS, now, keep, once);
                if (watched != SHOW) verdict = watched;
            }
            // A post you reacted to was seen, however fast it went by (#790). Only as it comes
            // into the feed, never on a swap over a post already there.
            if (verdict == SHOW && id != null && !FeedFilter.judgingSwap() && reacted(unit)) {
                if (remember(id, older, now)) HookStatus.counted(FAMILY, REACTED);
                verdict = judge(id, older, now, keep, once);
            }
            if (verdict == SHOW_ONCE_MORE) HookStatus.counted(FAMILY, LET_BACK);
            if (verdict != HIDE) return null;
            HookStatus.counted(FAMILY, HIDDEN);
            if (id != null && backAsAnotherStory(id, storyKey(unit))) HookStatus.counted(FAMILY, OTHER_STORY);
            return REASON;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "feed guard", failure);
            return null;
        }
    }

    /**
     * Whether the story's feedback says you reacted to it: {@code does_viewer_like} set, or a
     * {@code viewer_feedback_reaction_info} there at all. A post with no feedback, or whose
     * feedback can't be read, is one you didn't react to.
     */
    static boolean reacted(Object unit) {
        Object feedback = PostDetails.cachedTree(unit, FEEDBACK);
        if (feedback == null) return false;
        if (Boolean.TRUE.equals(PostDetails.cachedFlag(feedback, DOES_VIEWER_LIKE))) return true;
        return PostDetails.cachedTree(feedback, VIEWER_REACTION) != null;
    }

    /** Whether the unit is a post. A unit that isn't a GraphQLStory has no seen state worth keeping. */
    private static boolean isPost(Object unit) {
        PostText.Members found = PostText.members();
        return found.story == null || found.story.isInstance(unit);
    }

    /**
     * What Take breaks counts [unit] by when it goes by: the key Hide seen posts keeps it by, or
     * null for anything that isn't a post, such as a stories or reels row, or when the post type
     * can't be told apart.
     */
    @Nullable
    static String postKey(Object unit) {
        PostText.Members found = PostText.members();
        if (found.story == null || !found.story.isInstance(unit)) return null;
        if (FeedFilter.storiesRowReason(FeedFilter.typeName(unit)) != null) return null;
        return dwellKey(unit, idOf(unit), null);
    }

    /**
     * What a post is kept by: its comment thread, else its story id, else its cache id. The same post
     * can return as another story, and the same story with another cache id. Only the second-look
     * option groups bare video copies.
     */
    @Nullable
    private static String dwellKey(Object unit, @Nullable String cache, @Nullable String secondLookVideo) {
        Object feedback = PostDetails.cachedTree(unit, FEEDBACK);
        String thread = feedback == null ? null : PostDetails.cachedId(feedback);
        if (thread != null && !thread.isEmpty()) return hash("thread:" + thread);
        String post = storyKey(unit);
        if (post != null) return post;
        return secondLookVideo != null ? hash("copies:" + secondLookVideo) : cache;
    }

    /** The key of the unit's story id, or null when it has none. */
    @Nullable
    private static String storyKey(Object unit) {
        String post = PostDetails.cachedId(unit);
        return post == null || post.isEmpty() ? null : hash("post:" + post);
    }

    private static final String[] NO_KEYS = {};

    /**
     * The keys an older release kept [unit] by, or this one before its better id could be read: its
     * story id's and its cache id's, [cache].
     */
    private static String[] olderKeys(Object unit, @Nullable String cache) {
        String post = storyKey(unit);
        if (post == null) return cache == null ? NO_KEYS : new String[]{cache};
        return cache == null ? new String[]{post} : new String[]{post, cache};
    }

    /** The story key each thread was last seen under since Facebook started, for the report's count alone. */
    private static final LinkedHashMap<String, String> SEEN_AS = new LinkedHashMap<String, String>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > 500;
        }
    };

    private static void seenAs(String id, @Nullable String story) {
        if (story == null || story.equals(id)) return;
        synchronized (SEEN_AS) {
            SEEN_AS.put(id, story);
        }
    }

    private static boolean backAsAnotherStory(String id, @Nullable String story) {
        if (story == null) return false;
        synchronized (SEEN_AS) {
            String before = SEEN_AS.get(id);
            return before != null && !before.equals(story);
        }
    }

    /** Playback can hide a video across posts. It never hides an entire album. */
    @Nullable
    private static String videoKey(Object unit) {
        List<?> attachments = PostDetails.cachedTrees(unit, "attachments".hashCode());
        if (attachments != null && attachments.size() == 1) {
            Object media = PostDetails.cachedTree(attachments.get(0), "media".hashCode());
            if ("Video".equals(FeedFilter.typeName(media))) {
                String id = PostDetails.cachedId(media);
                if (id != null && !id.isEmpty()) return playbackKey(id);
            }
        }
        return null;
    }

    private static String playbackKey(String id) {
        return hash("video:" + id);
    }

    /** Filled by Hide seen posts with the video reader Facebook uses when you tap a reel. */
    @Nullable
    private static String reelVideoId(Object card) {
        return null;
    }

    /** Home builds a fresh display list for the sideways row. Leave its source and other cards alone. */
    public static ArrayList<?> reelCards(ArrayList<?> cards) {
        return reelCards(cards, SeenPosts::reelVideoId);
    }

    static ArrayList<?> reelCards(ArrayList<?> cards, Function<Object, String> reader) {
        try {
            if (cards == null || cards.isEmpty() || !inBuild() || !Utils.settingsReady()) return cards;
            if (!Settings.HIDE_SEEN_POSTS.savedValue()) {
                forgetWhileOff();
                return cards;
            }
            if (!Settings.HIDE_SEEN_POSTS.get()) return cards;
            boolean once = Settings.SEEN_POSTS_COME_BACK_ONCE.get();
            long now = clock.getAsLong();
            long keep = Settings.SEEN_POSTS_KEEP.get().days * DAY_MS;
            ArrayList<Object> shown = null;
            for (int index = 0; index < cards.size(); index++) {
                Object card = cards.get(index);
                String id = null;
                try {
                    id = reader.apply(card);
                } catch (RuntimeException | LinkageError failure) {
                    HookStatus.threw(FAMILY, "reel card", failure);
                }
                if (id != null && !id.isEmpty()) {
                    int verdict = judge(playbackKey(id), NO_KEYS, now, keep, once);
                    if (verdict == SHOW_ONCE_MORE) HookStatus.counted(FAMILY, REELS_LET_BACK);
                    if (verdict == HIDE) {
                        if (shown == null) shown = new ArrayList<>(cards.subList(0, index));
                        HookStatus.counted(FAMILY, ROW_HIDDEN);
                        continue;
                    }
                }
                if (shown != null) shown.add(card);
            }
            return shown == null ? cards : shown;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reels row", failure);
            return cards;
        }
    }

    /**
     * Whether the Reels viewer's later pages lose the reels you played: {@link Settings#SEEN_POSTS_IN_REELS}
     * with Hide seen posts on, neither paused (#783). Hide seen posts saved off forgets the list, as
     * the feed guard does. Never throws.
     */
    public static boolean reelsOn() {
        try {
            if (!inBuild() || !Utils.settingsReady()) return false;
            if (!Settings.HIDE_SEEN_POSTS.savedValue()) {
                forgetWhileOff();
                return false;
            }
            return Settings.HIDE_SEEN_POSTS.get() && Settings.SEEN_POSTS_IN_REELS.get();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, REELS_PAGES, failure);
            return false;
        }
    }

    /**
     * Whether a reel that plays on screen about a second goes on the played list too, so one swiped
     * past after a look counts (#783): {@link Settings#SEEN_POSTS_SWIPED_REELS} under {@link #reelsOn}.
     * Never throws.
     */
    public static boolean swipedReelsOn() {
        try {
            return reelsOn() && Settings.SEEN_POSTS_SWIPED_REELS.get();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, REELS_PAGES, failure);
            return false;
        }
    }

    /**
     * Whether the Reels item's [story] holds a video played within the days the list keeps, read
     * as the feed guard reads a post's one video. The video playing now never counts: it is played
     * a few seconds in, and a page bringing it again would pull it from under you. With Let each post
     * come back once on, a reel played once shows once more. Ask after {@link #reelsOn}. Never throws.
     */
    public static boolean playedReel(@Nullable Object story) {
        try {
            if (story == null) return false;
            String video = videoKey(story);
            if (video == null || playingNow(video)) return false;
            HookStatus.bound(FAMILY, REELS_PAGES);
            long keep = Settings.SEEN_POSTS_KEEP.get().days * DAY_MS;
            int verdict = judge(video, NO_KEYS, clock.getAsLong(), keep, Settings.SEEN_POSTS_COME_BACK_ONCE.get());
            if (verdict == SHOW_ONCE_MORE) HookStatus.counted(FAMILY, REELS_LET_BACK);
            if (verdict != HIDE) return false;
            HookStatus.counted(FAMILY, PAGES_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, REELS_PAGES, failure);
            return false;
        }
    }

    /**
     * A player started [videoId] while the list was kept. It stays on the Reels pages until another
     * starts or {@link #PLAYING_KEEP_MS} goes by.
     */
    public static void playing(@Nullable String videoId) {
        try {
            if (videoId == null || videoId.isEmpty()) return;
            playingSince = clock.getAsLong();
            playingVideo = playbackKey(videoId);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "watched video", failure);
        }
    }

    /** Whether [video] is the one started last, within {@link #PLAYING_KEEP_MS}. */
    private static boolean playingNow(String video) {
        return video.equals(playingVideo) && clock.getAsLong() - playingSince < PLAYING_KEEP_MS;
    }

    /**
     * Whether [videoId] is back for its one return under Let each post come back once, so a short
     * look at it counts as the second one, as a feed post's second dwell does (#783). Before the list
     * is read it's false, so a player's start never reads the file. Never throws.
     */
    public static boolean backForItsReturn(@Nullable String videoId) {
        try {
            if (videoId == null || videoId.isEmpty()) return false;
            String key = playbackKey(videoId);
            String account = ViewerAccount.current();
            synchronized (STORE) {
                Kept list = STORE.get(account);
                if (list == null || !list.loaded) return false;
                Seen seen = list.posts.get(key);
                return seen != null && seen.stage == BACK;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "watched video", failure);
            return false;
        }
    }

    /**
     * A playback check must begin and finish with hiding on, with no Forget in between. What it finds
     * goes on the list of the account it began under, even when another is signed in by then.
     */
    public static long videoGeneration() {
        if (!keepingVideos()) return -1;
        String account = ViewerAccount.current();
        if (account == null) return ACCOUNT_UNKNOWN;
        synchronized (STORE) {
            return listLocked(account).generation;
        }
    }

    private static boolean keepingVideos() {
        return inBuild() && Utils.settingsReady() && Settings.HIDE_SEEN_POSTS.get();
    }

    /** The list a check that began under [observedGeneration] is for, or null when it was emptied since. */
    @Nullable
    private static Kept beganUnderLocked(long observedGeneration) {
        for (Kept list : STORE.values()) {
            if (list.generation == observedGeneration) return list;
        }
        return null;
    }

    /** The player has played on. Keep the video hash independently of its Home post. */
    public static void watched(String videoId, long observedGeneration) {
        try {
            if (observedGeneration < 0 || !keepingVideos()) return;
            String id = playbackKey(videoId);
            long now = clock.getAsLong();
            if (observedGeneration == ACCOUNT_UNKNOWN) {
                if (remember(id, now)) HookStatus.counted(FAMILY, WATCHED);
                return;
            }
            synchronized (STORE) {
                Kept list = beganUnderLocked(observedGeneration);
                if (list != null && rememberLocked(list, id, NO_KEYS, now)) HookStatus.counted(FAMILY, WATCHED);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "watched video", failure);
        }
    }

    /**
     * A start that every playback check looked at and never saw play on far enough, so it isn't
     * watched. Counted only while the list is kept, as {@link #watched} would have been. Never throws.
     */
    public static void notWatched(long observedGeneration) {
        try {
            if (observedGeneration < 0 || !keepingVideos()) return;
            synchronized (STORE) {
                if (observedGeneration != ACCOUNT_UNKNOWN && beganUnderLocked(observedGeneration) == null) return;
            }
            HookStatus.counted(FAMILY, NOT_PLAYED_ON);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "watched video", failure);
        }
    }

    /** The unit's cache id through its public {@code getCacheId()}, hashed, or null when it has none. */
    @Nullable
    static String idOf(Object unit) {
        try {
            CacheIdReader known = cacheIdReader;
            if (known == null || known.owner != unit.getClass()) {
                Method reader = unit.getClass().getMethod("getCacheId");
                if (reader.getReturnType() != String.class) return null;
                known = new CacheIdReader(unit.getClass(), reader);
                cacheIdReader = known;
            }
            Object id = known.reader.invoke(unit);
            if (!(id instanceof String) || ((String) id).isEmpty()) return null;
            return hash((String) id);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    /**
     * The first six characters of the unit's hashed cache id, for debug lines that pair a unit the
     * feed guard judged with the row Facebook later counted as seen. Null when it has none.
     */
    @Nullable
    static String shortId(@Nullable Object unit) {
        String id = unit == null ? null : idOf(unit);
        return id == null ? null : id.substring(0, 6);
    }

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /** One digest per thread: the feed guard hashes up to three keys for every post it's about to add. */
    private static final ThreadLocal<MessageDigest> SHA_256 = ThreadLocal.withInitial(() -> {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    });

    /** The first eight bytes of [id]'s SHA-256 as sixteen lowercase hex digits, the form the file has always held. */
    public static String hash(String id) {
        byte[] digest = SHA_256.get().digest(id.getBytes(StandardCharsets.UTF_8));
        char[] hex = new char[16];
        for (int i = 0; i < 8; i++) {
            hex[2 * i] = HEX[(digest[i] >> 4) & 0xf];
            hex[2 * i + 1] = HEX[digest[i] & 0xf];
        }
        return new String(hex);
    }

    /**
     * Remembers [id] as seen at [now]. A post that came back once is now seen again, so it's
     * {@link #AGAIN}; otherwise it keeps its stage, and a new one is {@link #ONCE}. True when it's
     * new to the store.
     */
    static boolean remember(String id, long now) {
        return remember(id, NO_KEYS, now);
    }

    private static boolean remember(String id, String[] older, long now) {
        String account = ViewerAccount.current();
        if (account == null) {
            // Nobody known yet. It waits for the account and counts as new until then.
            ViewerAccount.whenKnown(known -> {
                synchronized (STORE) {
                    rememberLocked(listLocked(known), id, older, now);
                }
            });
            return true;
        }
        synchronized (STORE) {
            return rememberLocked(listLocked(account), id, older, now);
        }
    }

    private static boolean rememberLocked(Kept list, String id, String[] older, long now) {
        long keepMs = (Utils.settingsReady() ? Settings.SEEN_POSTS_KEEP.get() : LONGEST).days * DAY_MS;
        Seen before = livePostLocked(list, id, older, now, keepMs);
        int stage = before == null ? ONCE : before.stage == BACK ? AGAIN : before.stage;
        putLocked(list, id, older, new Seen(now, stage));
        return before == null;
    }

    /** Whether [id] was seen less than [keepMs] before [now]. An older one is dropped, and so is one seen over a day after [now]. */
    static boolean isRemembered(String id, long now, long keepMs) {
        String account = ViewerAccount.current();
        if (account == null) return false;
        synchronized (STORE) {
            return liveLocked(listLocked(account), id, now, keepMs) != null;
        }
    }

    /**
     * What the guard does with [id] at [now]: {@link #SHOW} when it isn't remembered within
     * [keepMs], {@link #HIDE} when it is, unless [comeBackOnce] lets it through. Then a post seen
     * once is {@link #SHOW_ONCE_MORE} and marked {@link #BACK}, one already back stays {@link #SHOW}
     * until it's scrolled past again, and one seen {@link #AGAIN} is {@link #HIDE}. Before the
     * account is known every post is {@link #SHOW}.
     */
    private static int judge(String id, String[] older, long now, long keepMs, boolean comeBackOnce) {
        String account = ViewerAccount.current();
        if (account == null) return SHOW;
        synchronized (STORE) {
            Kept list = listLocked(account);
            Seen seen = livePostLocked(list, id, older, now, keepMs);
            if (seen == null) return SHOW;
            if (!comeBackOnce || seen.stage == AGAIN) return HIDE;
            if (seen.stage != ONCE) return SHOW;
            seen.stage = BACK;
            list.dirty = true;
            scheduleWriteLocked();
            return SHOW_ONCE_MORE;
        }
    }

    /**
     * An older release knew only the story id or the cache id, and a post can be seen before its
     * better id can be read. A refresh can leave several keys live until the next dwell. Keep the
     * furthest stage and the latest view even if the next load changes the cache id. A post known only
     * by one of its [older] keys moves to [id] the first time both are read, as a dwell with both
     * would keep it: the guard hides it, so no dwell comes to move it, and the load after that,
     * under a new cache id, brought it back (#790).
     */
    @Nullable
    private static Seen livePostLocked(Kept list, String id, String[] older, long now, long keepMs) {
        Seen post = liveLocked(list, id, now, keepMs);
        for (String key : older) {
            if (key.equals(id)) continue;
            Seen old = liveLocked(list, key, now, keepMs);
            if (old == null) continue;
            if (post == null) {
                post = new Seen(old.at, old.stage);
                list.posts.remove(key);
            } else if (old.stage > post.stage || old.at > post.at) {
                // A later dwell under an older key also extends the post's retention window.
                post = new Seen(Math.max(post.at, old.at), Math.max(post.stage, old.stage));
            } else {
                continue;
            }
            list.posts.put(id, post);
            list.dirty = true;
            scheduleWriteLocked();
        }
        return post;
    }

    /** [id]'s entry when it was seen less than [keepMs] before [now], else null. An expired one is dropped. */
    @Nullable
    private static Seen liveLocked(Kept list, String id, long now, long keepMs) {
        loadLocked(list);
        Seen seen = list.posts.get(id);
        if (seen == null) return null;
        if (expired(seen.at, now, keepMs)) {
            list.posts.remove(id);
            list.dirty = true;
            scheduleWriteLocked();
            return null;
        }
        return seen;
    }

    /** [id]'s stage, or 0 when it isn't remembered. For tests. */
    static int stageOf(String id) {
        String account = ViewerAccount.current();
        if (account == null) return 0;
        synchronized (STORE) {
            Kept list = listLocked(account);
            loadLocked(list);
            Seen seen = list.posts.get(id);
            return seen == null ? 0 : seen.stage;
        }
    }

    /**
     * Whether a post seen at [at] is past [keepMs] at [now]. A time up to {@link #CLOCK_SLACK_MS}
     * ahead of [now], left by a small clock correction, counts as now, so the post a moment ago
     * isn't brought back. One further ahead, left by a clock set far back, counts as past: it would
     * otherwise keep the post hidden until the clock caught up and then for the whole keep time again.
     */
    static boolean expired(long at, long now, long keepMs) {
        if (at > now + CLOCK_SLACK_MS) return true;
        return now - Math.min(at, now) >= keepMs;
    }

    /** Drops every post past the days the setting names. Marks [list] for a write when it drops one. */
    private static void pruneLocked(Kept list, long now) {
        long keepMs = savedKeepMs();
        for (Iterator<Seen> times = list.posts.values().iterator(); times.hasNext(); ) {
            if (expired(times.next().at, now, keepMs)) {
                times.remove();
                list.dirty = true;
            }
        }
    }

    /**
     * The days the setting holds, as the store is pruned by on a read or a write. Before the
     * settings are ready it's the longest choice, so nothing goes early, and the settings aren't
     * loaded from a thread that got here first.
     */
    private static long savedKeepMs() {
        return (Utils.settingsReady() ? Settings.SEEN_POSTS_KEEP.savedValue() : LONGEST).days * DAY_MS;
    }

    /** How many posts are remembered for the account you're on. */
    static int size() {
        String account = ViewerAccount.current();
        if (account == null) return 0;
        synchronized (STORE) {
            Kept list = listLocked(account);
            loadLocked(list);
            return list.posts.size();
        }
    }

    /**
     * Forget seen posts: empties the list of the account you're on now and deletes its file on a
     * background thread. When the workers are all busy, the delete is tried again after a delay
     * rather than dropped, which left the file to bring the posts back on the next start. It gets
     * every retry even when writes before it used them up. Safe to call on the main thread.
     */
    public static void clear() {
        ViewerAccount.whenKnown(account -> {
            synchronized (STORE) {
                emptyLocked(listLocked(account));
            }
            writeSoon();
        });
    }

    /** The switch went off: empties every account's list as {@link #clear} does the current one. */
    public static void switchedOff() {
        List<String> accounts = ViewerAccount.all();
        synchronized (STORE) {
            for (String account : accounts) emptyLocked(listLocked(account));
            forgotten = true;
        }
        writeSoon();
    }

    private static void emptyLocked(Kept list) {
        list.generation = ++generations;
        list.loaded = true;
        list.unread = false;
        list.posts.clear();
        list.dirty = true;
        failedWrites = 0;
    }

    private static void writeSoon() {
        if (background(SeenPosts::writeNow)) return;
        synchronized (STORE) {
            retryLocked();
        }
    }

    /** Hands [write] to a background thread. False when the shared workers refused it. */
    private static boolean background(Runnable write) {
        Executor forTests = backgroundForTests;
        if (forTests == null) return Utils.runOnBackgroundThread(write);
        forTests.execute(write);
        return true;
    }

    /**
     * A hook found the switch off. The lists left from when it was on, or from before an import or a
     * reset turned it off, are emptied, once until something is remembered again.
     */
    private static void forgetWhileOff() {
        if (forgotten) return;
        switchedOff();
    }

    private static void trimLocked(Kept list) {
        while (list.posts.size() > CAP) {
            Iterator<String> oldest = list.posts.keySet().iterator();
            oldest.next();
            oldest.remove();
        }
    }

    /**
     * Writes every list that changed to its account's file now, on this thread, which is never the
     * main one: posts past their days are dropped first, and an empty list deletes the file. A write
     * the disk doesn't take leaves the last good file as it was and the list marked for another try.
     */
    static void writeNow() {
        try {
            synchronized (WRITE) {
                Map<Kept, List<String>> changed = new LinkedHashMap<>();
                synchronized (STORE) {
                    writeScheduled = false;
                    long now = clock.getAsLong();
                    for (Kept list : STORE.values()) {
                        if (list.loaded) pruneLocked(list, now);
                        if (!list.dirty || list.unread) continue;
                        list.dirty = false;
                        List<String> lines = new ArrayList<>();
                        // A post seen once is the line it always was, so a file from before the stages reads the same.
                        for (Map.Entry<String, Seen> entry : list.posts.entrySet()) {
                            Seen seen = entry.getValue();
                            lines.add(seen.at + " " + entry.getKey() + (seen.stage == ONCE ? "" : " " + seen.stage));
                        }
                        changed.put(list, lines);
                    }
                }
                if (changed.isEmpty()) return;
                List<Kept> refused = new ArrayList<>();
                for (Map.Entry<Kept, List<String>> entry : changed.entrySet()) {
                    if (!store(entry.getKey().account, entry.getValue())) refused.add(entry.getKey());
                }
                synchronized (STORE) {
                    if (refused.isEmpty()) {
                        failedWrites = 0;
                        return;
                    }
                    // What changed since the lines were taken is on the list too, so one more write covers both.
                    for (Kept list : refused) list.dirty = true;
                    retryLocked();
                }
            }
        } finally {
            flushing = false;
        }
    }

    /**
     * Facebook went to the background: a list still waiting for its delayed write goes to disk now,
     * so Android ending the process, a swipe from the recent apps or Close Facebook when you leave it
     * doesn't lose the posts and videos of the last few seconds (#790, #783). With nothing to write
     * nothing happens. Safe to call on the main thread. Never throws.
     */
    public static void flush() {
        try {
            // Posts still waiting for the account go on its list first, when it's known by now.
            ViewerAccount.current();
            synchronized (STORE) {
                if (!dirtyLocked()) return;
                flushing = true;
            }
            if (background(SeenPosts::writeNow)) return;
            synchronized (STORE) {
                flushing = false;
                retryLocked();
            }
        } catch (Throwable failure) {
            flushing = false;
            HookStatus.threw(FAMILY, "leaving Facebook", failure);
        }
    }

    /** Whether a list has changes its file could take. */
    private static boolean dirtyLocked() {
        for (Kept list : STORE.values()) {
            if (list.dirty && !list.unread) return true;
        }
        return false;
    }

    /** Whether a write {@link #flush} started is still running. */
    public static boolean saving() {
        return flushing;
    }

    /** Puts [lines] on disk as [account]'s file, or deletes it when there are none. False when the disk didn't take it. */
    private static boolean store(String account, List<String> lines) {
        File file = file(account);
        if (file == null) return false;
        File temporary = new File(file.getPath() + ".tmp");
        if (lines.isEmpty()) {
            // Nothing to keep, so nothing is left on the phone, a half-written copy included.
            //noinspection ResultOfMethodCallIgnored
            temporary.delete();
            if (file.exists() && !file.delete()) {
                Logger.printDebug(() -> "Seen posts: could not delete the store");
                return false;
            }
            return true;
        }
        try {
            try (Writer out = new OutputStreamWriter(new FileOutputStream(temporary), StandardCharsets.UTF_8)) {
                for (String line : lines) out.write(line + "\n");
            }
            // One step that replaces the old file or leaves it whole: deleting it first and then
            // renaming could lose both copies.
            Files.move(temporary.toPath(), file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException | RuntimeException failure) {
            Logger.printDebug(() -> "Seen posts: could not write the store: " + failure.getClass().getSimpleName());
            //noinspection ResultOfMethodCallIgnored
            temporary.delete();
            return false;
        }
    }

    /** A write didn't land or never started: tries it again after the delay, up to {@link #MAX_RETRIES} in a row. */
    private static void retryLocked() {
        if (!dirtyLocked() || ++failedWrites > MAX_RETRIES) return;
        scheduleWriteLocked();
    }

    private static void scheduleWriteLocked() {
        if (writeScheduled) return;
        writeScheduled = true;
        Runnable later = laterForTests;
        if (later != null) {
            later.run();
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(SeenPosts::startWrite, WRITE_DELAY_MS);
    }

    /**
     * The delayed write's start, on the main thread: hands the write to a worker. When the workers
     * are all busy it schedules another try, where it used to stay marked as scheduled, so no later
     * post wrote anything and the store was lost at the next start.
     */
    static void startWrite() {
        if (background(SeenPosts::writeNow)) return;
        synchronized (STORE) {
            writeScheduled = false;
            retryLocked();
        }
    }

    private static void loadLocked(Kept list) {
        if (list.loaded) return;
        list.loaded = true;
        File file = file(list.account);
        if (file == null || !file.isFile()) return;
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                int space = line.indexOf(' ');
                if (space <= 0) continue;
                try {
                    long at = Long.parseLong(line.substring(0, space));
                    String id = line.substring(space + 1);
                    int stage = ONCE;
                    int second = id.indexOf(' ');
                    if (second >= 0) {
                        stage = Integer.parseInt(id.substring(second + 1));
                        id = id.substring(0, second);
                        if (stage < ONCE || stage > AGAIN || id.isEmpty()) continue;
                    }
                    list.posts.put(id, new Seen(at, stage));
                } catch (NumberFormatException skip) {
                    // A damaged line is dropped; the rest still count.
                }
            }
            trimLocked(list);
        } catch (IOException failure) {
            list.unread = true;
            Logger.printDebug(() -> "Seen posts: could not read the store: " + failure.getClass().getSimpleName());
        }
        // Posts that ran out while Facebook was closed go now, and the file follows.
        pruneLocked(list, clock.getAsLong());
        if (list.dirty) scheduleWriteLocked();
    }

    /** The file of the account whose files end in [account]. The first account's has the name it always had. */
    @Nullable
    private static File file(String account) {
        File forTests = fileForTests;
        if (forTests != null) return new File(forTests.getPath() + account);
        Context context = Utils.getContext();
        return context == null ? null : new File(context.getFilesDir(), FILE_NAME + account);
    }

    /** Forgets what's in memory, so the next use reads the file again. For tests. */
    static void resetForTests() {
        showingThisVisit = false;
        synchronized (STORE) {
            STORE.clear();
            writeScheduled = false;
            failedWrites = 0;
        }
        flushing = false;
        forgotten = false;
        playingVideo = null;
        playingSince = 0;
        inBuildForTests = null;
        fileForTests = null;
        laterForTests = null;
        backgroundForTests = null;
        clock = System::currentTimeMillis;
    }

    /** The diagnostic report's line about the store: how many posts, never which. */
    public static final LogBufferManager.ReportSection REPORT = new LogBufferManager.ReportSection() {
        @Override public String title() {
            return "SEEN POSTS";
        }

        @Override public List<String> lines() {
            List<String> lines = new ArrayList<>();
            if (!inBuild()) return lines;
            lines.add("Remembered: " + size() + " of " + CAP + ", kept for "
                    + (Utils.settingsReady() ? Settings.SEEN_POSTS_KEEP.get().days : Keep.SEVEN_DAYS.days) + " days"
                    + (Utils.settingsReady() && Settings.SEEN_POSTS_COME_BACK_ONCE.get() ? ", each let back once" : ""));
            return lines;
        }
    };

    /** The toast after Forget seen posts. */
    public static String clearedMessage() {
        return L10n.t("Seen posts forgotten.");
    }
}
