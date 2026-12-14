/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import app.morphe.extension.facebook.download.PhotoMenuItem.Album;
import app.morphe.extension.facebook.download.PhotoMenuItem.Photo;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;

/**
 * The photos of a big album post that Facebook didn't send with the post, fetched the way its own
 * photo viewer fetches them when the album is opened on its last listed photo and swiped (#702).
 *
 * <p>The feed sends only an album's first photos, 12 of the NASA post's 24 on the S22. Facebook's
 * viewer opens such an album through the attachment's {@code media_reference_token}: its kept
 * {@code MediaFetcherConstructionRuleHelper} answers a rule naming the kept
 * {@code SetTokenMediaQuery} and a {@code MediaTypeQueryParam} for the token, the gallery sets the
 * photo it opens on as the param's {@code find_and_after}, and the query, built for the signed-in
 * session the screen's kept {@code getFbUserSession()} answers, asks Facebook's GraphQL client for
 * one page of the set at a time. Each request is built by the query's own builder and run by
 * Facebook's own client through {@link #runQuery}, which the patch fills (AlbumPagesAnchors.kt), so
 * the request is the one a person opening the album makes, to the same host. It starts only after
 * a tap on Save all photos or Download, pages one album at a time, at most {@link #MAX_PAGES}
 * pages, and stops when Facebook leaves the screen. A build where any part isn't found saves the
 * photos the post sent and says the rest are in the album, as before.
 *
 * <p>The Debug log names each page's count and whether a cursor came with it, never the cursor,
 * an id or an address.
 */
final class AlbumPages {

    private AlbumPages() {}

    /** The source every event carries in the diagnostic report. */
    static final String SOURCE = "AlbumPages";

    /** How many photos each page asks for. */
    static final int PAGE_SIZE = 12;

    /** The most pages one tap asks for. */
    static final int MAX_PAGES = 10;

    /** How long one page may take before the paging stops. */
    static final long PAGE_SECONDS = 20;

    // Classes and members Redex keeps: Facebook names the query classes in its viewer's intents.
    static final String RULE_HELPER = "com.facebook.photos.mediafetcher.query.MediaFetcherConstructionRuleHelper";
    static final String SET_TOKEN_QUERY = "com.facebook.photos.mediafetcher.query.SetTokenMediaQuery";
    static final String MEDIA_TYPE_PARAM = "com.facebook.photos.mediafetcher.query.param.MediaTypeQueryParam";
    static final String QUERY_PARAM = "com.facebook.photos.mediafetcher.interfaces.QueryParam";
    static final String PAGE_RESULT = "com.facebook.photos.mediafetcher.query.PageResult";
    static final String GRAPHQL_RESULT = "com.facebook.graphql.executor.GraphQLResult";
    static final String CALLER_CONTEXT = "com.facebook.common.callercontext.CallerContext";
    static final String SESSION = "getFbUserSession";

    /** A page's page info: the cursor the next page starts after, and whether there is one. */
    static final int END_CURSOR = "end_cursor".hashCode();
    static final int HAS_NEXT_PAGE = "has_next_page".hashCode();

    /** Set while an album is being paged: one album at a time. */
    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    /** A test's stand-in for the whole pager. Never set on a phone. */
    static volatile Function<Album, Pager> pagerForTests;

    /** A test's answer to "has Facebook left the screen". Never set on a phone. */
    static volatile BooleanSupplier backgroundedForTests;

    /** A test's stand-in for Facebook's client, the filled {@link #runQuery}. Never set on a phone. */
    static volatile BiFunction<Object, Object, Object> runnerForTests;

    /** A test's stand-in for the filled {@link #filled}. Never set on a phone. */
    static volatile boolean filledForTests;

    /** One page: the photos it held, how many media it held in all, and where the next one starts. */
    static final class Page {
        final List<Photo> photos;
        final int media;
        final String cursor;
        final boolean more;

        Page(List<Photo> photos, int media, String cursor, boolean more) {
            this.photos = photos;
            this.media = media;
            this.cursor = cursor;
            this.more = more;
        }
    }

    /** Fetches the page after [cursor], the first page for null. Throws when the page didn't come. */
    interface Pager {
        Page page(String cursor) throws Exception;
    }

    /** Why the paging stopped. */
    enum End {
        /** Every photo the album counts is found. */
        COUNT,
        /** A page came back holding nothing. */
        EMPTY,
        /** Facebook said there's no page after the last one. */
        LAST,
        /** {@link #MAX_PAGES} pages were asked for. */
        PAGES,
        /** A page didn't come. */
        FAILED,
        /** Facebook left the screen. */
        BACKGROUNDED,
    }

    /** What the paging found, the post's own photos first, and why it stopped. */
    static final class Result {
        final List<Photo> photos;
        final End end;
        final int pages;

        Result(List<Photo> photos, End end, int pages) {
            this.photos = photos;
            this.end = end;
            this.pages = pages;
        }
    }

    // ---------------------------------------------------------------- stubs the patch fills

    /**
     * Filled in by the patch to answer true once {@link #runQuery} is filled. False until then, so
     * an unpatched build never asks for a page.
     */
    static boolean filled() {
        return filledForTests;
    }

    /**
     * Filled in by the patch: Facebook's own GraphQL client running [query], a request one of its
     * paginated media queries built, for [session], answered as the future Facebook's connection
     * fetches wait on. Null until filled.
     */
    static Object runQuery(Object query, Object session) {
        BiFunction<Object, Object, Object> runner = runnerForTests;
        return runner == null ? null : runner.apply(query, session);
    }

    // ---------------------------------------------------------------- the tap

    /**
     * Saves every photo of [album] after fetching the ones Facebook didn't send, on a thread of its
     * own, and answers that thread. Null when the rest can't be fetched here, another album is
     * being paged, or the thread didn't start: the caller then saves what the post sent, as before.
     * [context] is the tapped screen's. Never throws.
     */
    static Thread saveAll(Context application, Context context, Album album) {
        if (!RUNNING.compareAndSet(false, true)) {
            Logger.diagnosticDebug(DiagnosticCategory.DOWNLOADS, SOURCE,
                () -> "another album's photos are being fetched, so this one saves what the post sent");
            return null;
        }
        boolean started = false;
        try {
            Pager pager = pagerFor(album, context);
            if (pager == null) return null;
            int wanted = Math.min(album.size() + album.notSent, PhotoMenuItem.MAX_PHOTOS);
            Feedback.show(application, L10n.f(application, "Saving %1$d photos...", wanted), false);
            Thread worker = new Thread(() -> fetchAndSave(application, album, pager, wanted), "hushfacebook-album-pages");
            worker.setDaemon(true);
            worker.setPriority(Thread.NORM_PRIORITY - 1);
            worker.start();
            started = true;
            return worker;
        } catch (Throwable t) {
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "could not start fetching an album's photos", t);
            return null;
        } finally {
            if (!started) RUNNING.set(false);
        }
    }

    private static void fetchAndSave(Context application, Album album, Pager pager, int wanted) {
        try {
            Result result = collect(album, wanted, pager, AlbumPages::backgrounded);
            List<Photo> photos = result.photos;
            if (photos.size() < wanted) {
                // The pages stopped short: say where the rest are rather than finish quietly short.
                Feedback.show(application, L10n.f(application,
                    "Saving %1$d photos. Open the album for the other %2$d.",
                    photos.size(), wanted - photos.size()), true);
            }
            List<String> urls = new ArrayList<>();
            List<PostDetails> details = new ArrayList<>();
            for (Photo photo : photos) {
                urls.add(photo.url);
                details.add(photo.details);
            }
            int asked = photos.size();
            Thread saves = MediaDownload.savePhotos(application, urls, details, saved -> savesEnded(application, saved, asked));
            if (saves == null) {
                Feedback.show(application, L10n.t(application, "Couldn't save the photos. Try again in a moment."), true);
            }
        } catch (Throwable t) {
            // Nothing can leave this thread: Facebook reports an uncaught exception as its own crash.
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "fetching an album's photos failed", t);
        } finally {
            RUNNING.set(false);
        }
    }

    /**
     * Says how many of an album's [asked] photos were saved once the last save ends: the count the
     * saves themselves report, so a photo that failed isn't counted. Nothing when none was, since
     * each failed save already said why.
     */
    static void savesEnded(Context application, int saved, int asked) {
        Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE,
            () -> "an album's saves ended: " + saved + " of " + asked + " saved");
        // Worded so one photo reads as well as many.
        if (saved > 0) Feedback.show(application, L10n.f(application, "Photos saved: %1$d.", saved), false);
    }

    /** Whether Facebook is off the screen, where the paging stops. */
    static boolean backgrounded() {
        BooleanSupplier forced = backgroundedForTests;
        if (forced != null) return forced.getAsBoolean();
        try {
            ActivityManager.RunningAppProcessInfo state = new ActivityManager.RunningAppProcessInfo();
            ActivityManager.getMyMemoryState(state);
            return state.importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------------- the paging

    /**
     * Asks [pager] for page after page until [listed] and what the pages add, each photo once,
     * come to [wanted], a page holds nothing, Facebook says it was the last, {@link #MAX_PAGES}
     * pages were asked for, one fails, or [backgrounded] answers true before a page. A photo the
     * post sent, or an earlier page held, is left out by its id or its address.
     */
    static Result collect(List<Photo> listed, int wanted, Pager pager, BooleanSupplier backgrounded) {
        List<Photo> found = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Photo photo : listed) {
            if (firstTime(seen, photo)) found.add(photo);
        }
        String cursor = null;
        int pages = 0;
        End end = End.PAGES;
        while (found.size() < wanted) {
            if (pages >= MAX_PAGES) {
                end = End.PAGES;
                break;
            }
            if (backgrounded.getAsBoolean()) {
                end = End.BACKGROUNDED;
                break;
            }
            Page page;
            try {
                page = pager.page(cursor);
            } catch (Throwable t) {
                Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE,
                    () -> "an album page didn't come", t);
                page = null;
            }
            if (page == null) {
                end = End.FAILED;
                break;
            }
            pages++;
            int added = 0;
            for (Photo photo : page.photos) {
                if (found.size() >= wanted) break;
                if (photo != null && firstTime(seen, photo)) {
                    found.add(photo);
                    added++;
                }
            }
            final int number = pages;
            final int media = page.media;
            final int fresh = added;
            final boolean cursorCame = page.cursor != null;
            final boolean more = page.more;
            Logger.diagnosticDebug(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "album page " + number + ": " + media
                + " media, " + fresh + " new photo(s), cursor " + (cursorCame ? "present" : "absent")
                + (more ? "" : ", the last"));
            if (found.size() >= wanted) break;
            if (page.media == 0) {
                end = End.EMPTY;
                break;
            }
            if (!page.more || page.cursor == null) {
                end = End.LAST;
                break;
            }
            cursor = page.cursor;
        }
        if (found.size() >= wanted) end = End.COUNT;
        final End stopped = end;
        final int count = found.size();
        final int asked = pages;
        Logger.diagnosticDebug(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "album paging stopped (" + stopped + "): "
            + count + " of " + wanted + " photo(s) after " + asked + " page(s)");
        return new Result(found, end, pages);
    }

    /** Notes [photo]'s id and address, and whether neither was seen before. */
    private static boolean firstTime(Set<String> seen, Photo photo) {
        boolean known = (photo.id != null && seen.contains("id " + photo.id)) || seen.contains("url " + photo.url);
        if (photo.id != null) seen.add("id " + photo.id);
        seen.add("url " + photo.url);
        return !known;
    }

    // ---------------------------------------------------------------- Facebook's query

    /**
     * The pager for [album], asking Facebook's own query for the set its viewer would open, or null
     * when it can't be asked here: the stub isn't filled, the album has no attachment to page, the
     * viewer pages it some other way, the screen has no session, or a kept member isn't there. Each
     * reason goes to the Debug log.
     */
    static Pager pagerFor(Album album, Context context) {
        Function<Album, Pager> forTests = pagerForTests;
        if (forTests != null) return forTests.apply(album);
        try {
            if (!filled()) return refuse("Facebook's query client isn't reachable in this build");
            Object attachment = album.pagedFrom;
            if (attachment == null) return refuse("no attachment counts more photos than it sent");
            ClassLoader loader = attachment.getClass().getClassLoader();

            Object rule = viewerRule(loader, attachment);
            if (rule == null) return refuse("Facebook's viewer rule wasn't read");
            Class<?> queryType = null;
            Object param = null;
            for (Object value : instanceValues(rule)) {
                if (value instanceof Class) queryType = (Class<?>) value;
                else if (value != null && isA(value.getClass(), QUERY_PARAM)) param = value;
            }
            if (queryType == null || param == null) return refuse("Facebook's viewer rule holds no query");
            if (!SET_TOKEN_QUERY.equals(queryType.getName())) {
                final String other = queryType.getSimpleName();
                return refuse("Facebook's viewer pages this album with " + other + ", not a media set token");
            }
            if (album.lastListedId != null) startAfter(param, album.lastListedId);

            Object session = sessionOf(context);
            if (session == null) return refuse("the screen has no signed-in session");
            Object query = newQuery(queryType, session, param);
            if (query == null) return refuse("the media set query couldn't be made");
            Method build = single(queryType, String.class, int.class);
            Method parse = parser(queryType);
            if (build == null || parse == null) return refuse("the media set query's builder or reader wasn't found");
            Object story = album.story;
            return cursor -> page(query, session, build, parse, story, cursor);
        } catch (Throwable t) {
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "could not reach an album's pages", t);
            return null;
        }
    }

    private static Pager refuse(String why) {
        Logger.diagnosticDebug(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "the rest of the album isn't fetched: " + why);
        return null;
    }

    /** The page after [cursor], fetched by [query] for [session] through Facebook's client. */
    private static Page page(Object query, Object session, Method build, Method parse, Object story, String cursor)
            throws Exception {
        Object request = build.invoke(query, cursor, PAGE_SIZE);
        Object answer = runQuery(request, session);
        if (!(answer instanceof Future)) throw new IllegalStateException("Facebook's client answered no future");
        Future<?> future = (Future<?>) answer;
        Object result;
        try {
            result = future.get(PAGE_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException | InterruptedException stop) {
            future.cancel(true);
            throw stop;
        }
        if (result == null) throw new IllegalStateException("Facebook's client answered no result");
        Object read = parse.invoke(query, result);
        List<?> media = null;
        Object info = null;
        for (Object value : instanceValues(read)) {
            if (value instanceof List) media = (List<?>) value;
            else if (value != null) info = value;
        }
        List<Photo> photos = new ArrayList<>();
        if (media != null) {
            for (Object item : media) {
                Photo photo = PhotoMenuItem.photoOf(item, story);
                if (photo != null) photos.add(photo);
            }
        }
        String next = info == null ? null : PostDetails.string(info, END_CURSOR);
        boolean more = info != null && Boolean.TRUE.equals(PostDetails.call(info, "getBooleanValue", HAS_NEXT_PAGE));
        return new Page(photos, media == null ? 0 : media.size(), next == null || next.isEmpty() ? null : next, more);
    }

    /** What Facebook's kept rule helper answers for [attachment]'s photos, as its viewer asks it. */
    private static Object viewerRule(ClassLoader loader, Object attachment) throws Exception {
        Class<?> helper = Class.forName(RULE_HELPER, false, loader);
        Method found = null;
        for (Method method : helper.getDeclaredMethods()) {
            Class<?>[] types = method.getParameterTypes();
            if (Modifier.isStatic(method.getModifiers()) && types.length == 2 && types[0].isInstance(attachment)
                && types[1] == boolean.class && method.getReturnType() != void.class) {
                if (found != null) return null;
                found = method;
            }
        }
        if (found == null) return null;
        found.setAccessible(true);
        // False asks for photos only, as the gallery's PHOTO does.
        return found.invoke(null, attachment, false);
    }

    /**
     * Sets [param]'s {@code find_and_after}, the photo the viewer opens on, to [photoId]: its one
     * String field that isn't final.
     */
    private static void startAfter(Object param, String photoId) {
        if (!MEDIA_TYPE_PARAM.equals(param.getClass().getName())) return;
        Field found = null;
        for (Field field : param.getClass().getDeclaredFields()) {
            int modifiers = field.getModifiers();
            if (field.getType() == String.class && !Modifier.isStatic(modifiers) && !Modifier.isFinal(modifiers)) {
                if (found != null) return;
                found = field;
            }
        }
        if (found == null) return;
        try {
            found.setAccessible(true);
            found.set(param, photoId);
        } catch (Throwable t) {
            // The first page then starts at the album's first photo, and the post's own are left out by id.
        }
    }

    /** The signed-in session of the screen [context] belongs to, or of the screen in front. */
    static Object sessionOf(Context context) {
        Activity activity = QualityChooser.activityOf(context);
        if (activity == null) activity = Utils.getActivity();
        if (activity == null) return null;
        try {
            return activity.getClass().getMethod(SESSION).invoke(activity);
        } catch (Throwable t) {
            return null;
        }
    }

    /** [queryType] built as Facebook's viewer builds it: (session, caller context, param). */
    private static Object newQuery(Class<?> queryType, Object session, Object param) throws Exception {
        for (Constructor<?> constructor : queryType.getConstructors()) {
            Class<?>[] types = constructor.getParameterTypes();
            if (types.length == 3 && types[0].isInstance(session) && CALLER_CONTEXT.equals(types[1].getName())
                && types[2].isInstance(param)) {
                // The query never reads its caller context; Facebook's fetch names its own.
                return constructor.newInstance(session, null, param);
            }
        }
        return null;
    }

    /** [type]'s one public method taking [parameters] and answering an object, or null. */
    private static Method single(Class<?> type, Class<?>... parameters) {
        Method found = null;
        for (Method method : type.getMethods()) {
            if (method.getReturnType().isPrimitive() || !sameTypes(method.getParameterTypes(), parameters)) continue;
            if (found != null) return null;
            found = method;
        }
        return found;
    }

    /** [type]'s one public method reading a GraphQL result into a page. */
    private static Method parser(Class<?> type) {
        Method found = null;
        for (Method method : type.getMethods()) {
            Class<?>[] types = method.getParameterTypes();
            if (types.length != 1 || !GRAPHQL_RESULT.equals(types[0].getName())
                || !PAGE_RESULT.equals(method.getReturnType().getName())) {
                continue;
            }
            if (found != null) return null;
            found = method;
        }
        return found;
    }

    private static boolean sameTypes(Class<?>[] types, Class<?>[] wanted) {
        if (types.length != wanted.length) return false;
        for (int i = 0; i < types.length; i++) {
            if (types[i] != wanted[i]) return false;
        }
        return true;
    }

    /** The values of [host]'s own instance fields. */
    private static List<Object> instanceValues(Object host) throws IllegalAccessException {
        List<Object> values = new ArrayList<>();
        if (host == null) return values;
        for (Field field : host.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            values.add(field.get(host));
        }
        return values;
    }

    private static boolean isA(Class<?> type, String name) {
        for (Class<?> at = type; at != null; at = at.getSuperclass()) {
            if (at.getName().equals(name)) return true;
        }
        return false;
    }
}
