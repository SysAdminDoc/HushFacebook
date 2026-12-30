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
 * come as {@code story_bucket}. Facebook 591 gives the rows of several people, DiscoverFeedUnit, a
 * model of their own, which holds them in {@code content}'s {@code item_objects}: each item's
 * {@code data} holds its person's bucket, read with {@code getCachedNullableAbstractReinterpret}
 * as a StoryBucket under {@link #ITEM_BUCKET}, whose GraphQL name the app doesn't carry. Each bucket
 * is a tree with the same id, expiration_time and is_bucket_seen_by_viewer the tray's buckets
 * carry, so the tray's own rules judge it here: a
 * bucket you watched leaves with Hide seen stories, unless Show only watched stories is on, and one
 * whose tile came into view on an earlier visit leaves with Hide stories you scrolled past. A unit
 * leaves only when every bucket it holds does, since the feed guard takes whole units. A unit that
 * with one bucket counts as scrolled past from your next visit. A row with several people leaves
 * individual visibility to the tray. A unit whose buckets can't all be read stays. Never throws.
 */
public final class FeedStories {
    /** What the diagnostic report counts the units read here under. */
    static final String ROUTE = "Stories between posts, seen or scrolled past";
    /** A unit whose buckets couldn't all be read, which stays. */
    static final String NO_BUCKETS = "buckets not read";
    /** A bucket neither switch takes out, which keeps its unit. */
    static final String KEPT = "kept";
    /**
     * A row of several people that came into view, which notes nobody as scrolled past (#737). The
     * count says whether an account gets such rows at all.
     */
    static final String SEVERAL_PEOPLE = "row of several people in view, nobody noted";

    static final int STORY_BUCKETS = "story_buckets".hashCode();
    static final int STORY_BUCKET = "story_bucket".hashCode();
    static final int EDGES = "edges".hashCode();
    static final int NODE = "node".hashCode();
    static final int CONTENT = "content".hashCode();
    static final int ITEM_OBJECTS = "item_objects".hashCode();
    static final int DATA = "data".hashCode();
    /** The key 591's item data holds its StoryBucket under, the hash Facebook's own read passes. */
    static final int ITEM_BUCKET = 0xfa79bec6;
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
                        : passed && SuggestedStories.passedInFeed(bucket, TREES) ? PassedStories.PASSED : null;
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
     * A feed dwell proves visibility only for a standalone story. In a horizontal row, the tray's
     * visibility callback knows which tiles actually passed through the viewport.
     */
    public static void cameIntoView(@Nullable Object unit) {
        try {
            if (unit == null || !inBuild() || !PassedStories.on()) return;
            List<Object> people = buckets(unit);
            if (people.size() > 1) FeedFilterCounters.sawKind(ROUTE, SEVERAL_PEOPLE);
            if (people.size() != 1) return;
            Object bucket = people.get(0);
            Object id = TREES.id(bucket);
            Object expires = TREES.expires(bucket);
            if (id instanceof String && expires instanceof Long) PassedStories.shownInFeed((String) id, (Long) expires);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "stories between posts in view", failure);
        }
    }

    /**
     * The buckets [unit] holds: each edge's node of its {@code story_buckets}, its one
     * {@code story_bucket}, or the bucket in each of its items' data (591's DiscoverFeedUnit). Empty
     * when it holds none or one edge's or item's bucket can't be read, so the unit is never judged
     * by part of its people.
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
        if (TREES.isBucket(single)) return Collections.singletonList(single);
        return itemBuckets(unit);
    }

    /** The bucket in each item of [unit]'s content, or none when one item holds none. */
    private static List<Object> itemBuckets(Object unit) {
        Object content = PostDetails.cachedTree(unit, CONTENT);
        List<?> items = content == null ? null : PostDetails.cachedTrees(content, ITEM_OBJECTS);
        if (items == null || items.isEmpty()) return Collections.emptyList();
        List<Object> found = new ArrayList<>(items.size());
        for (Object item : items) {
            Object data = item == null ? null : PostDetails.cachedTree(item, DATA);
            Object bucket = data == null ? null : PostDetails.cachedTree(data, ITEM_BUCKET);
            if (!TREES.isBucket(bucket)) return Collections.emptyList();
            found.add(bucket);
        }
        return found;
    }
}
