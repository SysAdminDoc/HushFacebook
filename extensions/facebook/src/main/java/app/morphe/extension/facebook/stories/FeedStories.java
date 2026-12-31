/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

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
 * leaves only when every bucket it holds does, since the feed guard takes whole units. A unit whose
 * buckets can't all be read stays.
 *
 * <p>591 draws a row of several people itself, never through the tray's parser, so the row's own list
 * is filtered as it's drawn ({@link #keptInRow}): the people both switches take out leave, and the
 * others stay. The answer for a row holds until you refresh Home, so no tile leaves a row you're
 * looking at. A story on its own counts as scrolled past from the feed's dwell on it
 * ({@link #cameIntoView}), and in a row each tile tells it came into view ({@link #tileInView}),
 * since the row's other tiles may never have been on screen. Never throws.
 */
public final class FeedStories {
    /** What the diagnostic report counts the units read here under. */
    static final String ROUTE = "Stories between posts, seen or scrolled past";
    /** A unit whose buckets couldn't all be read, which stays. */
    static final String NO_BUCKETS = "buckets not read";
    /** A bucket neither switch takes out, which keeps its unit. */
    static final String KEPT = "kept";
    /**
     * A row of several people that came into view, whose tiles each say so for themselves (#737).
     * The count says whether an account gets such rows at all.
     */
    static final String SEVERAL_PEOPLE = "row of several people in view";
    /** What the report counts the people in rows of several under, once for each row it judged. */
    static final String ROW_ROUTE = "People in rows of stories between posts";
    /** A row whose people would all leave, which is drawn whole. The feed guard takes such a row next time. */
    static final String WHOLE_ROW = "row kept whole";
    /** What Hook status names the row's list and its tiles under. */
    static final String ROW_HOOK = "row of several people";
    static final String TILE_HOOK = "row tile in view";
    /** How many rows keep the answer they were first drawn with. */
    static final int ROWS = 64;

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

    /** The people who left each row, by the row's people and the switches it was judged with, oldest first. */
    private static final LinkedHashMap<String, Set<String>> leftRows = new LinkedHashMap<>();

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
            return SuggestedStories.immutableCopy(kept);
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
            boolean seen = hidesSeen();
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
                String leaving = leaving(bucket, seen, passed);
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

    /** Whether Hide seen stories judges the feed's stories. Show only watched stories outranks it, as in the tray. */
    private static boolean hidesSeen() {
        return Settings.HIDE_SEEN_STORIES.get() && !Settings.SHOW_ONLY_WATCHED_STORIES.get();
    }

    /** Why [bucket] leaves with the switches [seen] and [passed], or null when it stays. */
    @Nullable
    private static String leaving(Object bucket, boolean seen, boolean passed) {
        return seen && SuggestedStories.watched(bucket, TREES) ? SuggestedStories.SEEN
                : passed && SuggestedStories.passedInFeed(bucket, TREES) ? PassedStories.PASSED : null;
    }

    /**
     * Injection point: the items a row of several people is about to draw, one for each person. What
     * comes back takes their place: the same list, or an ImmutableList without the people Hide seen
     * stories or Hide stories you scrolled past takes out. A row that would lose everyone, an item
     * whose bucket can't be read, and everything with both switches off or paused stay as Facebook
     * made them. The row's drawn again whenever it comes back on screen, so its first answer holds
     * until {@link #refreshed}. Never throws.
     */
    @Nullable
    public static Object keptInRow(@Nullable List<?> items) {
        return keptInRow(items, TREES);
    }

    /** {@link #keptInRow(List)}, with [access] building the list handed back. */
    @Nullable
    static Object keptInRow(@Nullable List<?> items, SuggestedStories.Buckets access) {
        try {
            if (items == null || items.isEmpty() || !inBuild() || !Utils.settingsReady()) return items;
            boolean seen = hidesSeen();
            boolean passed = PassedStories.on();
            if (!seen && !passed) return items;
            HookStatus.bound(FamilyNames.SUGGESTED_STORIES, ROW_HOOK);
            List<String> people = new ArrayList<>(items.size());
            StringBuilder row = new StringBuilder().append(seen).append(passed);
            for (Object item : items) {
                Object bucket = itemBucket(item);
                Object id = bucket == null ? null : TREES.id(bucket);
                people.add(id instanceof String ? (String) id : null);
                row.append('\n').append(id);
            }
            Set<String> left = leftRow(row.toString(), items, people, seen, passed);
            if (left.isEmpty()) return items;
            List<Object> kept = new ArrayList<>(items.size());
            for (int i = 0; i < items.size(); i++) {
                if (!left.contains(people.get(i))) kept.add(items.get(i));
            }
            Object copy = kept.isEmpty() ? null : access.copy(kept);
            return copy == null ? items : copy;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, ROW_HOOK, failure);
            return items;
        }
    }

    /** The people who leave the row [row] of [items], as it was first judged. Empty when everyone stays. */
    private static Set<String> leftRow(String row, List<?> items, List<String> people, boolean seen, boolean passed) {
        synchronized (leftRows) {
            Set<String> held = leftRows.get(row);
            if (held != null) return held;
        }
        FeedFilterCounters.sawList(ROW_ROUTE, items.size());
        Set<String> left = new HashSet<>();
        List<String> reasons = new ArrayList<>();
        int stay = 0;
        for (int i = 0; i < items.size(); i++) {
            String id = people.get(i);
            String why = id == null ? null : leaving(itemBucket(items.get(i)), seen, passed);
            if (why == null) {
                stay++;
                FeedFilterCounters.sawKind(ROW_ROUTE, id == null ? NO_BUCKETS : KEPT);
            } else {
                left.add(id);
                reasons.add(why);
            }
        }
        if (stay == 0) {
            FeedFilterCounters.sawKind(ROW_ROUTE, WHOLE_ROW);
            left.clear();
        } else {
            for (String why : reasons) FeedFilterCounters.removed(ROW_ROUTE, 1, why);
        }
        synchronized (leftRows) {
            leftRows.put(row, left);
            while (leftRows.size() > ROWS) leftRows.remove(leftRows.keySet().iterator().next());
        }
        return left;
    }

    /** From {@link SuggestedStories#feedRequested}: Home was refreshed, so each row is judged again. */
    static void refreshed() {
        synchronized (leftRows) {
            leftRows.clear();
        }
    }

    /**
     * Injection point: a tile in a row of several people came into view, its whole width and a
     * quarter of its height, by Facebook's own count. [bucket] is its person's StoryBucket, which
     * Hide stories you scrolled past keeps as it does a tray tile's. Never throws.
     */
    public static void tileInView(@Nullable Object bucket) {
        try {
            if (bucket == null || !inBuild() || !PassedStories.on()) return;
            HookStatus.bound(FamilyNames.SUGGESTED_STORIES, TILE_HOOK);
            noteInView(bucket);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, TILE_HOOK, failure);
        }
    }

    private static void noteInView(Object bucket) {
        if (!TREES.isBucket(bucket)) return;
        Object id = TREES.id(bucket);
        Object expires = TREES.expires(bucket);
        if (id instanceof String && expires instanceof Long) PassedStories.shownInFeed((String) id, (Long) expires);
    }

    /**
     * A feed dwell proves visibility only for a standalone story. In a horizontal row, each tile
     * says for itself that it came into view ({@link #tileInView}).
     */
    public static void cameIntoView(@Nullable Object unit) {
        try {
            if (unit == null || !inBuild() || !PassedStories.on()) return;
            List<Object> people = buckets(unit);
            if (people.size() > 1) FeedFilterCounters.sawKind(ROUTE, SEVERAL_PEOPLE);
            if (people.size() == 1) noteInView(people.get(0));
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
            Object bucket = itemBucket(item);
            if (bucket == null) return Collections.emptyList();
            found.add(bucket);
        }
        return found;
    }

    /** The bucket in the data of a row's [item], or null when it holds none. */
    @Nullable
    private static Object itemBucket(@Nullable Object item) {
        Object data = item == null ? null : PostDetails.cachedTree(item, DATA);
        Object bucket = data == null ? null : PostDetails.cachedTree(data, ITEM_BUCKET);
        return TREES.isBucket(bucket) ? bucket : null;
    }
}
