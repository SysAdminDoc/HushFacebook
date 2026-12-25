/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Parcel;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.profile.BulkDelete.Item;
import app.morphe.extension.facebook.profile.BulkDelete.Kind;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.stories.StorySeen;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Delete your posts (#635): the posts of yours the list offers, and Facebook's own delete for them.
 *
 * <p>Facebook's Activity log is a React Native screen, so nothing in it reaches the patch. Your own
 * profile's timeline is drawn natively, one post at a time, by the timeline story component Hide
 * sponsored profile posts finds, so while Delete your posts in bulk is on, the patch hands each post
 * that component draws here ({@link #saw}). A post whose first actor is you, the signed-in account,
 * is kept for the list in memory only, with its ids, when it was posted and the start of its words:
 * a post someone else wrote on your timeline is never kept, and nothing is kept once Facebook
 * closes, except that Delete old posts on a schedule keeps its own copy of each one's ids and date
 * ({@link OldPostsCleanup}). A post that carries another post is a share. Scroll your profile to
 * fill the list.
 *
 * <p>A delete goes through the helper Facebook's own post menu Delete runs (the one that names
 * itself DeleteStoryHelper), with the parameters that menu sends: the post's legacy API id, its id,
 * and LOCAL_AND_SERVER. The patch fills {@link #deleteStory} with that helper and {@link #userSession}
 * with one of Facebook's Context-to-session lookups. Comments and archived stories keep their own
 * native confirmations only while the window that offered them is alive.
 */
public final class OwnPosts {
    static final String FAMILY = FamilyNames.DELETE_OWN_POSTS;

    /** The Hook status name of the timeline hook. */
    static final String HOOK = "Profile timeline post";

    /** Counted for each post of yours kept for the list. */
    static final String KEPT = "Your post kept for the list";

    /** The story model's class. */
    static final String STORY_CLASS = "com.facebook.graphql.model.GraphQLStory";

    /** The parameters Facebook's story delete takes, a kept class. */
    static final String PARAMS_CLASS = "com.facebook.api.feed.method.DeleteStoryMethod$Params";

    /** The delete mode Facebook's post menu sends: off the phone and off the server. */
    static final String SERVER_TOO = "LOCAL_AND_SERVER";

    /** The most posts the list keeps; the oldest kept go first. */
    static final int MAX_KEPT = 2_000;

    /** The longest preview kept, in characters. */
    static final int PREVIEW_CHARS = 120;

    /** How long a run waits for Facebook to answer one delete. */
    static final long ANSWER_SECONDS = 30L;

    private static final int ID = "id".hashCode();
    private static final int LEGACY_ID = "legacy_api_story_id".hashCode();
    private static final int ACTORS = "actors".hashCode();
    private static final int ATTACHED_STORY = "attached_story".hashCode();
    private static final int MESSAGE = "message".hashCode();
    private static final int TEXT = "text".hashCode();

    /** Reads one story into an item when it's [viewer]'s own, or null. Tests hand in a stand-in. */
    interface Reader {
        @Nullable
        Item read(Object story, String viewer);
    }

    /** The patch's reader: the story's tree fields. */
    static final Reader PATCHED = OwnPosts::readStory;

    /** Your posts seen so far, by id, in the order they were first seen. */
    private static final Map<String, Item> KEPT_POSTS = new LinkedHashMap<>();

    /** The account whose posts are in the review list. Guarded by OwnPosts.class. */
    @Nullable
    private static String viewer;

    private OwnPosts() {
    }

    // ------------------------------------------------------------------ the hook

    /**
     * Injection point, first thing in the timeline story component's render method, with the unit
     * the row draws. Always false: the row is drawn as it came. Never throws.
     */
    public static boolean saw(@Nullable Object unit) {
        sawWith(unit, PATCHED, null);
        return false;
    }

    /** {@link #saw(Object)} with the reader and the viewer's id handed in, for the tests. */
    static void sawWith(@Nullable Object unit, Reader reader, @Nullable String viewerId) {
        try {
            HookStatus.invoked(FAMILY);
            if (unit == null || !switchedOn() || !isStory(unit)) return;
            HookStatus.bound(FAMILY, HOOK);
            String you = viewerId != null ? viewerId : viewer();
            if (you == null) return;
            selectViewer(you);
            Item item = reader.read(unit, you);
            if (item == null) return;
            boolean fresh;
            synchronized (OwnPosts.class) {
                fresh = you.equals(viewer) && keep(item);
            }
            if (fresh) {
                HookStatus.counted(FAMILY, KEPT);
                // Delete old posts on a schedule keeps its own copy, ids and dates only (#635).
                OldPostsCleanup.remember(item, you);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /** The switch. Off, unreadable, paused or asked before the settings are ready, nothing is kept. */
    static boolean switchedOn() {
        try {
            return Utils.settingsReady() && Settings.DELETE_OWN_POSTS.get();
        } catch (Throwable failure) {
            return false;
        }
    }

    /** Whether [unit] is Facebook's story model or extends it. */
    static boolean isStory(Object unit) {
        for (Class<?> type = unit.getClass(); type != null; type = type.getSuperclass()) {
            if (STORY_CLASS.equals(type.getName())) return true;
        }
        return false;
    }

    /**
     * [story] as an item when its first actor is [viewerId], or null: someone else's post, or one
     * missing its id or its legacy id, which Facebook's delete needs both of.
     */
    @Nullable
    static Item readStory(Object story, String viewerId) {
        List<?> actors = PostDetails.trees(story, ACTORS);
        if (actors == null || actors.isEmpty()) return null;
        Object first = actors.get(0);
        if (first == null || !viewerId.equals(PostDetails.string(first, ID))) return null;
        String id = PostDetails.string(story, ID);
        String legacyId = PostDetails.string(story, LEGACY_ID);
        if (id == null || id.isEmpty() || legacyId == null || legacyId.isEmpty()) return null;
        Kind kind = PostDetails.tree(story, ATTACHED_STORY) != null ? Kind.SHARE : Kind.POST;
        String words = PostDetails.string(PostDetails.tree(story, MESSAGE), TEXT);
        return new Item(id, legacyId, kind, PostDetails.createdSecondsOf(story), preview(words));
    }

    /** The start of [words] on one line, at most {@link #PREVIEW_CHARS} characters, or empty. */
    static String preview(@Nullable String words) {
        if (words == null) return "";
        String line = words.replaceAll("\\s+", " ").trim();
        if (line.length() <= PREVIEW_CHARS) return line;
        int end = PREVIEW_CHARS;
        if (Character.isHighSurrogate(line.charAt(end - 1))) end--;
        return line.substring(0, end).trim() + "...";
    }

    @Nullable
    static String viewer() {
        Context context = Utils.getContext();
        if (context == null || !patched()) return null;
        String id = StorySeen.account(userSession(context));
        return id != null && id.matches("\\d{1,20}") ? id : null;
    }

    private static synchronized void selectViewer(@Nullable String id) {
        if (id == null || !id.equals(viewer)) {
            KEPT_POSTS.clear();
            viewer = id;
        }
    }

    /** The account can change without another timeline row being drawn. */
    public static List<Item> reviewList() {
        try {
            String id = switchedOn() ? viewer() : null;
            synchronized (OwnPosts.class) {
                selectViewer(id);
                List<Item> items = kept();
                OwnComments.appendTo(items, id);
                return items;
            }
        } catch (RuntimeException failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return Collections.emptyList();
        }
    }

    // ------------------------------------------------------------------ the list

    /** Keeps [item], newest version first in place, the oldest dropped past {@link #MAX_KEPT}. True when it's new. */
    static synchronized boolean keep(Item item) {
        boolean fresh = !KEPT_POSTS.containsKey(item.id);
        KEPT_POSTS.put(item.id, item);
        Iterator<String> oldest = KEPT_POSTS.keySet().iterator();
        while (KEPT_POSTS.size() > MAX_KEPT && oldest.hasNext()) {
            oldest.next();
            oldest.remove();
        }
        return fresh;
    }

    /** Your posts kept so far, the latest posted first, undated ones last. */
    public static synchronized List<Item> kept() {
        List<Item> items = new ArrayList<>(KEPT_POSTS.values());
        Collections.sort(items, Comparator.comparingLong((Item item) -> -item.postedSeconds));
        return items;
    }

    /** Takes [id] off the list, once Facebook says it's deleted. */
    static synchronized void forget(String id) {
        KEPT_POSTS.remove(id);
    }

    /** Empties the list and forgets the account, for tests. */
    static synchronized void clear() {
        KEPT_POSTS.clear();
        OwnComments.clear();
        OwnArchivedStories.clear();
        viewer = null;
    }

    // ------------------------------------------------------------------ the delete

    /** Whether this build can delete: the patch filled the stubs. */
    public static boolean canDelete() {
        try {
            return patched();
        } catch (Throwable failure) {
            return false;
        }
    }

    /**
     * Facebook's delete for [item]: started on the main thread, as its post menu starts it, then
     * waited for here up to {@link #ANSWER_SECONDS}. True once Facebook says it's done, and the post
     * leaves the list. Throws when Facebook says no or doesn't answer in time.
     */
    static boolean deleteNow(Item item) throws Exception {
        return deleteNow(item, () -> true);
    }

    private static boolean deleteNow(Item item, BooleanSupplier approved) throws Exception {
        if (item.kind.needsReview() || item.legacyId == null) return false;
        Context context = Utils.getContext();
        if (context == null || !patched()) return false;
        Object future = onMain(() -> {
            if (!approved.getAsBoolean() || !switchedOn()) return null;
            Object session = userSession(context);
            String id = StorySeen.account(session);
            synchronized (OwnPosts.class) {
                if (id == null || !id.equals(viewer) || KEPT_POSTS.get(item.id) != item) return null;
            }
            return deleteStory(params(item.legacyId, item.id), session, null);
        });
        if (!(future instanceof Future)) throw new CancellationException();
        try {
            ((Future<?>) future).get(ANSWER_SECONDS, TimeUnit.SECONDS);
        } catch (CancellationException refused) {
            // Facebook received this one, so it still counts.
            return false;
        }
        String account;
        synchronized (OwnPosts.class) {
            if (KEPT_POSTS.get(item.id) == item) forget(item.id);
            account = viewer;
        }
        OldPostsCleanup.gone(account, item.id);
        return true;
    }

    /** Facebook's session and story delete, as the patch fills them in. Tests hand in a stand-in. */
    interface Facebook {
        /** The signed-in FbUserSession now, or null. */
        @Nullable
        Object session();

        /** Facebook's delete of the post [params] names for [session], answering its future. */
        @Nullable
        Object delete(Object params, Object session) throws Exception;
    }

    /** The patch's session lookup and story delete, or nothing on a build the patch didn't fill. */
    static final Facebook PATCHED_FACEBOOK = new Facebook() {
        @Nullable
        @Override
        public Object session() {
            Context context = Utils.getContext();
            return context == null || !patched() ? null : userSession(context);
        }

        @Nullable
        @Override
        public Object delete(Object params, Object session) {
            return deleteStory(params, session, null);
        }
    };

    /**
     * Delete old posts on a schedule's delete of [item], a post or share of [owner]'s it remembered:
     * Facebook's own story delete, started on the main thread only while [approved] still says yes
     * and the session Facebook would delete with is [owner]'s. Any other account's session sends
     * nothing and ends the run. True once Facebook says it's done, false when it refused; a comment,
     * an archived story or a post with no legacy id is never sent.
     */
    static boolean deleteRemembered(Item item, String owner, BooleanSupplier approved) throws Exception {
        return deleteFor(item, owner, approved, PATCHED_FACEBOOK);
    }

    static boolean deleteFor(Item item, String owner, BooleanSupplier approved, Facebook facebook) throws Exception {
        if ((item.kind != Kind.POST && item.kind != Kind.SHARE) || item.legacyId == null || owner == null) return false;
        Object future = onMain(() -> {
            if (!approved.getAsBoolean()) return null;
            Object session = facebook.session();
            if (!owner.equals(StorySeen.account(session))) return null;
            return facebook.delete(params(item.legacyId, item.id), session);
        });
        if (!(future instanceof Future)) throw new CancellationException();
        try {
            ((Future<?>) future).get(ANSWER_SECONDS, TimeUnit.SECONDS);
        } catch (CancellationException refused) {
            return false;
        }
        synchronized (OwnPosts.class) {
            forget(item.id);
        }
        return true;
    }

    /** Facebook's own delete parameters for a post, built the way they come back out of a Parcel. */
    static Object params(String legacyId, String id) throws ReflectiveOperationException {
        Parcel parcel = Parcel.obtain();
        try {
            parcel.writeString(legacyId);
            parcel.writeString(id);
            parcel.writeString(SERVER_TOO);
            parcel.setDataPosition(0);
            return Class.forName(PARAMS_CLASS).getConstructor(Parcel.class).newInstance(parcel);
        } finally {
            parcel.recycle();
        }
    }

    /** What runs on the main thread and answers. */
    interface MainCall {
        @Nullable
        Object call() throws Exception;
    }

    /** Runs [call] on the main thread and waits up to ten seconds for its answer. */
    @Nullable
    static Object onMain(MainCall call) throws Exception {
        if (Utils.isCurrentlyOnMainThread()) return call.call();
        FutureTask<Object> task = new FutureTask<>(call::call);
        Utils.runOnMainThread(task);
        try {
            return task.get(10, TimeUnit.SECONDS);
        } finally {
            // A stalled UI must not send a queued delete after its worker timed out.
            task.cancel(false);
        }
    }

    /** The Deleter a run uses: Facebook's delete, its failures logged without the post's id or words. */
    public static BulkDelete.Deleter deleter(BooleanSupplier approved, @Nullable Activity host) {
        return item -> {
            try {
                if (item.kind.needsReview()) {
                    Object opened = onMain(() -> approved.getAsBoolean() && (item.kind == Kind.ARCHIVE
                            ? OwnArchivedStories.review(item, viewer(), host) : OwnComments.review(item, viewer(), host)));
                    if (!Boolean.TRUE.equals(opened)) throw new CancellationException();
                    return true;
                }
                return deleteNow(item, approved);
            } catch (CancellationException stopped) {
                throw stopped;
            } catch (Exception failure) {
                Logger.printInfo(() -> FAMILY + ": Facebook didn't delete a post: " + failure.getClass().getSimpleName());
                throw failure;
            }
        };
    }

    /** The next list shares the same worker so it cannot race an earlier request for the last slot. */
    private static class Worker {
        static final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "Hushfacebook delete your posts");
            thread.setDaemon(true);
            return thread;
        });
        static {
            executor.setKeepAliveTime(30L, TimeUnit.SECONDS);
            executor.allowCoreThreadTimeOut(true);
        }
    }

    /** Wait for Facebook off the UI thread. */
    public static BulkDelete.Clock clock() {
        return new BulkDelete.Clock() {
            @Override
            public long now() {
                return System.currentTimeMillis();
            }

            @Override
            public void after(long delayMs, Runnable step) {
                Worker.executor.schedule(step, delayMs, TimeUnit.MILLISECONDS);
            }
        };
    }

    /** The file the day's count of deletes is kept in. */
    static final String FILE = "hushfacebook_delete_posts";

    /** The day's count of deletes, kept on this phone by the phone's calendar day. */
    public static BulkDelete.Tally tally() {
        return new BulkDelete.DayTally(new BulkDelete.DayTally.Store() {
            @Override
            public long day() {
                SharedPreferences store = store();
                return store == null ? 0L : store.getLong("day", 0L);
            }

            @Override
            public int count() {
                SharedPreferences store = store();
                return store == null ? 0 : store.getInt("count", 0);
            }

            @Override
            public void save(long day, int count) {
                SharedPreferences store = store();
                if (store != null) store.edit().putLong("day", day).putInt("count", count).apply();
            }

            @Override
            public long warningDay() {
                SharedPreferences store = store();
                return store == null ? 0L : store.getLong("warning_day", 0L);
            }

            @Override
            public void warn(long today) {
                SharedPreferences store = store();
                if (store != null) store.edit().putLong("warning_day", today).apply();
            }
        }, TimeZone.getDefault());
    }

    @Nullable
    private static SharedPreferences store() {
        Context context = Utils.getContext();
        return context == null ? null : context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Bound to the viewer who opened the list. A signed-out or changed account cannot use it. */
    public static BooleanSupplier reviewOwner() {
        String owner = switchedOn() ? viewer() : null;
        return () -> owner != null && switchedOn() && owner.equals(viewer());
    }

    // ------------------------------------------------------------------ what the patch fills in

    /** Filled in by the patch to answer true once the stubs below are filled. */
    public static boolean patched() {
        return false;
    }

    /** Filled in by the patch: Facebook's lookup of the signed-in FbUserSession for a Context. */
    @Nullable
    public static Object userSession(Context context) {
        return null;
    }

    /**
     * Filled in by the patch: a new DeleteStoryHelper asked to delete the post [params] names for
     * [session], answering its future. Only DeleteStoryMethod$Params and an FbUserSession may be
     * passed. [spare] is where the fill builds the helper, so pass null.
     */
    @Nullable
    public static Object deleteStory(Object params, Object session, @Nullable Object spare) {
        return null;
    }
}
