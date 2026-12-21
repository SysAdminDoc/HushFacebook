/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.feed.GenAiReelFilter;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * Minimum counts on the Reels tab (#693), checked as each page or section arrives. A missing
 * count can't disqualify a reel. The other minimums still apply. A blank likes row uses 100 when
 * the likes switch is on. A blank view or comment row disables that filter.
 */
public final class ReelLikes {
    /** The route each reel read is counted on, while the switch is on. */
    static final String ROUTE = "Hide reels with few likes";

    /** What a read found, for the report. */
    static final String FEW = "fewer likes than set";
    static final String ENOUGH = "enough likes";
    static final String NO_COUNT = "no like count";

    /** The Fewest likes row left blank. */
    public static final int DEFAULT_FLOOR = 100;

    /** The most the row takes, six digits. */
    public static final int MAX_FLOOR = 999_999;

    /** How many likes a reel's story has, or a negative number when it doesn't say. */
    interface Likes {
        long of(Object story);
    }

    private static final int FEEDBACK = "feedback".hashCode();
    private static final int UNIFIED_REACTORS = "unified_reactors".hashCode();
    private static final int COUNT = "count".hashCode();

    /** The story's own reaction count, the path Facebook's reel buttons read. */
    static final Likes PATCHED = story -> PostDetails.count(
            PostDetails.tree(PostDetails.tree(story, FEEDBACK), UNIFIED_REACTORS), COUNT);

    /**
     * A story's comment and play counts, each a negative number when the story doesn't carry it.
     */
    interface Counts {
        long comments(Object story);

        long plays(Object story);
    }

    private static final int TOTAL_COUNT = "total_count".hashCode();
    // The feedback child read by the Reels sidebar on 589 and 590 (03tv.Cwc and 03mq.Czr).
    private static final int COMMENT_CONTEXT = -444159457;
    private static final int COMMENTS = "comments".hashCode();
    private static final int TOP_LEVEL_COMMENTS = "top_level_comments".hashCode();
    private static final int ATTACHMENTS = "attachments".hashCode();
    private static final int MEDIA = "media".hashCode();
    private static final int PLAY_COUNT = "play_count".hashCode();

    /**
     * The story's comment total and the {@code play_count} of its first
     * attachment's media, the field Facebook 589's own reel play count reader takes from a story.
     */
    static final Counts PROBED = new Counts() {
        @Override
        public long comments(Object story) {
            Object feedback = PostDetails.cachedTree(story, FEEDBACK);
            Object context = PostDetails.cachedTree(feedback, COMMENT_CONTEXT);
            long total = PostDetails.cachedCount(PostDetails.cachedTree(context, COMMENTS), TOTAL_COUNT);
            if (total >= 0) return total;
            Object comments = PostDetails.cachedTree(feedback, TOP_LEVEL_COMMENTS);
            total = PostDetails.cachedCount(comments, TOTAL_COUNT);
            return total >= 0 ? total : PostDetails.cachedCount(comments, COUNT);
        }

        @Override
        public long plays(Object story) {
            List<?> attachments = PostDetails.cachedTrees(story, ATTACHMENTS);
            Object first = attachments == null || attachments.isEmpty() ? null : attachments.get(0);
            return first == null ? -1 : PostDetails.cachedCount(PostDetails.cachedTree(first, MEDIA), PLAY_COUNT);
        }
    };

    /** What the probe reads with: {@link #PROBED}, or a test's stand-in. */
    static Counts counts = PROBED;

    /** The stories the probe has logged, so each is logged once however often the tab reads it. */
    private static final Set<Object> PROBED_STORIES =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private final int likes;
    private final int views;
    private final int comments;
    private int fewLikes;
    private int fewViews;
    private int fewComments;

    private ReelLikes(int likes, int views, int comments) {
        this.likes = likes;
        this.views = views;
        this.comments = comments;
    }

    /**
     * With Debug logging on, logs once per story what counts it carries beside [likes]: the
     * numbers, or "none". Nothing else about the story is written. Never throws.
     */
    static void probe(Object story, long likes) {
        try {
            if (!Utils.settingsReady() || !BaseSettings.DEBUG.get() || !PROBED_STORIES.add(story)) return;
            long comments = counts.comments(story);
            long plays = counts.plays(story);
            Logger.printDebug(() -> ROUTE + ": a Reels tab story has likes " + number(likes) + ", comments "
                    + number(comments) + ", plays " + number(plays));
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "reel count probe", failure);
        }
    }

    /** [count] as the probe writes it. */
    static String number(long count) {
        return count < 0 ? "none" : Long.toString(count);
    }

    /** Forgets which stories the probe logged, for tests. */
    static void forgetProbed() {
        PROBED_STORIES.clear();
    }

    /** The enabled minimums for this page, or null when all three are off. */
    @Nullable
    static ReelLikes start() {
        try {
            if (!Utils.settingsReady()) return null;
            int likes = Settings.HIDE_FEW_LIKE_REELS.get() ? floor(Settings.REEL_LIKE_FLOOR.get()) : 0;
            int views = optionalFloor(Settings.REEL_VIEW_FLOOR.get());
            int comments = optionalFloor(Settings.REEL_COMMENT_FLOOR.get());
            return likes == 0 && views == 0 && comments == 0 ? null : new ReelLikes(likes, views, comments);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "reel minimums", failure);
            return null;
        }
    }

    /** The likes switch has its own default for a blank or malformed number. */
    public static int floor(@Nullable String saved) {
        int minimum = optionalFloor(saved);
        return minimum > 0 ? minimum : DEFAULT_FLOOR;
    }

    /** A blank row or anything outside 1 to {@link #MAX_FLOOR} leaves the filter off. */
    public static int optionalFloor(@Nullable String saved) {
        if (saved == null) return 0;
        String digits = saved.trim();
        if (digits.isEmpty() || digits.length() > 6) return 0;
        for (int at = 0; at < digits.length(); at++) {
            if (digits.charAt(at) < '0' || digits.charAt(at) > '9') return 0;
        }
        return Integer.parseInt(digits);
    }

    /** Read the story once. Each removal belongs to the first minimum it missed. */
    boolean drops(@Nullable Object item, String modelClassName, Likes reader, boolean countItems) {
        Object story = null;
        String unavailable = ReelLanguages.NO_STORY;
        try {
            story = GenAiReelFilter.reelStory(item, modelClassName);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "reel story reader", failure);
            unavailable = ReelLanguages.READ_FAILED;
        }
        if (likes > 0 && Metric.LIKES.drops(story, unavailable, reader, likes, countItems)) {
            fewLikes++;
            return true;
        }
        if (views > 0 && Metric.VIEWS.drops(story, unavailable, reader, views, countItems)) {
            fewViews++;
            return true;
        }
        if (comments > 0 && Metric.COMMENTS.drops(story, unavailable, reader, comments, countItems)) {
            fewComments++;
            return true;
        }
        return false;
    }

    int dropped() {
        return fewLikes + fewViews + fewComments;
    }

    void countOn(String route) {
        if (fewLikes > 0) FeedFilterCounters.removed(route, fewLikes, FollowedReels.FEW_LIKES_REASON);
        if (fewViews > 0) FeedFilterCounters.removed(route, fewViews, "few views");
        if (fewComments > 0) FeedFilterCounters.removed(route, fewComments, "few comments");
    }

    private enum Metric {
        LIKES(ROUTE, FEW, ENOUGH, NO_COUNT),
        VIEWS("Fewest views", "fewer views than set", "enough views", "no view count"),
        COMMENTS("Fewest comments", "fewer comments than set", "enough comments", "no comment count");

        final String route;
        final String few;
        final String enough;
        final String missing;

        Metric(String route, String few, String enough, String missing) {
            this.route = route;
            this.few = few;
            this.enough = enough;
            this.missing = missing;
        }

        boolean drops(@Nullable Object story, String unavailable, Likes reader, int floor, boolean countItems) {
            String kind = unavailable;
            if (story != null) {
                try {
                    long value = this == LIKES ? reader.of(story)
                            : this == VIEWS ? counts.plays(story) : counts.comments(story);
                    if (this == LIKES) probe(story, value);
                    kind = value < 0 ? missing : value < floor ? few : enough;
                } catch (Throwable failure) {
                    HookStatus.threw(FamilyNames.REEL_DECLUTTER, route, failure);
                    kind = ReelLanguages.READ_FAILED;
                }
            }
            boolean drop = few.equals(kind);
            if (countItems) {
                FeedFilterCounters.sawList(route, 1);
                FeedFilterCounters.sawKind(route, kind);
                if (drop) FeedFilterCounters.removed(route, 1, kind);
            }
            return drop;
        }
    }
}
