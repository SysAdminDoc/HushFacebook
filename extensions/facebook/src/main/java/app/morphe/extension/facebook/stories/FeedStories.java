/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsStatus;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Hide seen stories and Hide stories you scrolled past for the Stories between posts in the feed
 * (#737), which come as feed units rather than through the tray's list.
 *
 * <p>Facebook 590 reads a unit's people as {@code story_buckets}, a connection whose
 * {@code edges} each hold a bucket as their {@code node}
 * ({@code StoriesSingleBucketInlineViewerFeedUnitParser.parseStoryBucket}), and a single bucket can
 * come as {@code story_bucket}. Each bucket is a tree with the same id, expiration_time and
 * is_bucket_seen_by_viewer the tray's buckets carry, so the tray's own rules judge it here: a
 * bucket you watched leaves with Hide seen stories, unless Show only watched stories is on, and one
 * whose tile came into view on an earlier visit leaves with Hide stories you scrolled past. A unit
 * leaves only when every bucket it holds does, since the feed guard takes whole units. A unit that
 * came into view in the feed counts as scrolled past for its buckets, in the tray too, from your
 * next visit. A unit whose buckets can't all be read stays. Never throws.
 */
public final class FeedStories {
    /** What the diagnostic report counts the units read here under. */
    static final String ROUTE = "Stories between posts, seen or scrolled past";
    /** A unit whose buckets couldn't all be read, which stays. */
    static final String NO_BUCKETS = "buckets not read";
    /** A bucket neither switch takes out, which keeps its unit. */
    static final String KEPT = "kept";

    static final int STORY_BUCKETS = "story_buckets".hashCode();
    static final int STORY_BUCKET = "story_bucket".hashCode();
    static final int EDGES = "edges".hashCode();
    static final int NODE = "node".hashCode();
    static final int SEEN_FLAG = SuggestedStories.SEEN_FIELD.hashCode();
    static final int ID = SuggestedStories.ID_FIELD.hashCode();
    static final int EXPIRATION = SuggestedStories.EXPIRATION_FIELD.hashCode();

    /** Whether Hide suggested stories is in this build, when a test says so instead of {@link SettingsStatus}. */
    static volatile Boolean inBuildForTests;

    private FeedStories() {
    }

    /** A feed unit's bucket trees, read the way the tray's stubs read a tray bucket. */
    static final SuggestedStories.Buckets TREES = new SuggestedStories.Buckets() {
        @Override
        public boolean isBucket(Object item) {
            return PostDetails.isLiveTree(item);
        }

        @Nullable
        @Override
        public Object type(Object bucket) {
            return null;
        }

        @Nullable
        @Override
        public Object suggested(Object bucket) {
            return null;
        }

        @Nullable
        @Override
        public Object label(Object bucket) {
            return null;
        }

        @Nullable
        @Override
        public Object copy(List<Object> kept) {
            return null;
        }

        @Nullable
        @Override
        public Object seen(Object bucket) {
            return PostDetails.flag(bucket, SEEN_FLAG);
        }

        @Nullable
        @Override
        public Object id(Object bucket) {
            return PostDetails.string(bucket, ID);
        }

        @Nullable
        @Override
        public Object expires(Object bucket) {
            long seconds = PostDetails.time(bucket, EXPIRATION);
            return seconds > 0 ? seconds : null;
        }
    };

    private static boolean inBuild() {
        Boolean forTests = inBuildForTests;
        return forTests != null ? forTests : SettingsStatus.suggestedStories();
    }

    /**
     * The feed guard's question about a unit of Stories between posts of GraphQL type [type]: why it
     * leaves, the type and {@link SuggestedStories#SEEN} or {@link PassedStories#PASSED}, or null
     * when it stays. Never throws.
     */
    @Nullable
    public static String hideReason(@Nullable Object unit, @Nullable String type) {
        try {
            if (unit == null || !inBuild() || !Utils.settingsReady()) return null;
            boolean seen = Settings.HIDE_SEEN_STORIES.get() && !Settings.SHOW_ONLY_WATCHED_STORIES.get();
            boolean passed = PassedStories.on();
            if (!seen && !passed) return null;
            FeedFilterCounters.sawList(ROUTE, 1);
            List<Object> buckets = buckets(unit);
            if (buckets.isEmpty()) {
                FeedFilterCounters.sawKind(ROUTE, NO_BUCKETS);
                return null;
            }
            HookStatus.bound(FamilyNames.SUGGESTED_STORIES, "stories between posts");
            String why = null;
            boolean stays = false;
            for (Object bucket : buckets) {
                String leaving = seen && SuggestedStories.watched(bucket, TREES) ? SuggestedStories.SEEN
                        : passed && SuggestedStories.passed(bucket, TREES) ? PassedStories.PASSED : null;
                FeedFilterCounters.sawKind(ROUTE, leaving != null ? leaving : KEPT);
                if (leaving == null) {
                    stays = true;
                } else if (why == null) {
                    why = leaving;
                }
            }
            if (stays) return null;
            String reason = type + ":" + why;
            FeedFilterCounters.removed(ROUTE, 1, reason);
            return reason;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "stories between posts", failure);
            return null;
        }
    }

    /**
     * From the feed's seen check: a unit of Stories between posts was on screen long enough to count
     * as seen, so each of its buckets is kept as scrolled past, with the expiration_time the unit
     * carries, while Hide stories you scrolled past is on. Never throws.
     */
    public static void cameIntoView(@Nullable Object unit) {
        try {
            if (unit == null || !inBuild() || !PassedStories.on()) return;
            for (Object bucket : buckets(unit)) {
                Object id = TREES.id(bucket);
                Object expires = TREES.expires(bucket);
                if (id instanceof String && expires instanceof Long) PassedStories.shownInFeed((String) id, (Long) expires);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "stories between posts in view", failure);
        }
    }

    /**
     * The buckets [unit] holds: each edge's node of its {@code story_buckets}, or its one
     * {@code story_bucket}. Empty when it holds none or an edge's bucket can't be read, so the unit
     * is never judged by part of its people.
     */
    static List<Object> buckets(Object unit) {
        Object connection = PostDetails.cachedTree(unit, STORY_BUCKETS);
        List<?> edges = connection == null ? null : PostDetails.cachedTrees(connection, EDGES);
        if (edges != null && !edges.isEmpty()) {
            List<Object> found = new ArrayList<>(edges.size());
            for (Object edge : edges) {
                Object node = edge == null ? null : PostDetails.cachedTree(edge, NODE);
                if (!TREES.isBucket(node)) return Collections.emptyList();
                found.add(node);
            }
            return found;
        }
        Object single = PostDetails.cachedTree(unit, STORY_BUCKET);
        return TREES.isBucket(single) ? Collections.singletonList(single) : Collections.emptyList();
    }
}
