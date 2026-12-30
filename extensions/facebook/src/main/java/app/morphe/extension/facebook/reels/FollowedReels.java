/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import app.morphe.extension.facebook.download.PostDetails;
import app.morphe.extension.facebook.feed.GenAiReelFilter;
import app.morphe.extension.facebook.feed.PostLanguages;
import app.morphe.extension.facebook.feed.SeenPosts;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Only reels from accounts you follow on the Reels tab, for Clean up Reels (#349).
 *
 * <p>Facebook answers whether you follow a reel's author with a GraphQL enum whose names it keeps:
 * {@link #FOLLOWED_STATUS}, {@link #CAN_FOLLOW_STATUS} for an author you could follow and don't, and
 * {@link #CANNOT_FOLLOW_STATUS}. The reel's Follow button reads it through one call on the reel's
 * model, whose class and name change every build, so the patch writes that call into
 * {@link #followStatus} and passes the model's class name in with each page.
 *
 * <p>Each page of reels goes through here at the same levels as the sponsored and AI filters, and
 * the reel model is found in each item the way the AI filter finds it
 * ({@link GenAiReelFilter#reelModel}). Only {@link #CAN_FOLLOW_STATUS} comes off. A followed author,
 * one that can't be followed, an item with no reel model (the cards between reels) and anything
 * that can't be read all stay, each counted under its own kind so a report says why.
 *
 * <p>The same filters run Hide posts in other languages ({@link ReelLanguages}, #382), and Hide posts
 * with words you choose and Hide link posts ({@link ReelWords}, #458), on the tab, so the page routes
 * count what each rule took off under its own reason.
 *
 * <p>Hide reels you've already watched ({@link SeenPosts#playedReel}, #783) takes the reels you played
 * off the same pages, read from Hide seen posts' list of played videos. Facebook ranks reels by the
 * watch history it hears, and with that history kept from it, the reels you watched came back among
 * the random ones after a reel opened from Home.
 *
 * <p>Facebook can't show a viewer whose pages keep coming back empty: on an account whose pages held
 * only reels from people it doesn't follow, it fetched page after page, had every one emptied, and
 * ended on "Something went wrong" (the 0.21.0 release walk, 2026-11-05), even with one reel kept. So
 * the controller comes in with each page of sections. The first reel of its first page is kept and
 * remembered, so the viewer opens on something. If {@link #EMPTIED_PAGES_LIMIT} pages lose every
 * reel without one getting through, each within {@link #RUN_GAP_MS} of the one before, the viewer
 * stops being filtered and a toast says so. Only such a burst is Facebook fetching page after page:
 * on 591 the Reels tab is handed one reel per page as you swipe, about three seconds apart (S22
 * 2026-12-22), so counting every emptied page switched every rule off after ten filtered reels in a
 * row, and links and AI reels came back mid-scroll (#769). Pages of photos alone have their own
 * fallback because Search can send a dozen between videos (#267). A new viewer starts filtering
 * again. The run stops the filtering only while a viewer can be on screen: Facebook also fills the
 * feed's own reels on Home, and ten pages of those emptied in a burst raised the toast over the feed
 * with no viewer open (S22 2026-12-29).
 *
 * <p>The same pages fill the full-screen player a video tapped in the feed opens, or a reel opened
 * from a link, a chat or Saved. The reel that player opened on is the first one through after
 * {@link #playerOpening}, and it stays, so the player never loses the video it was opened for (#565).
 * Facebook hands that reel on again in a new item a moment later, so it's known by its model's id
 * (or the model itself) rather than by the item it came in: a reel tapped in search or on a Page
 * came back in a new item, that one came off, and the player opened on another reel or on nothing
 * (S22 2026-11-26).
 *
 * <p>Off, paused, before the settings are ready, or when anything fails, the page goes on as
 * Facebook sent it.
 */
public final class FollowedReels {
    /** The follow status names Facebook keeps. "Subscribe" is its old word for follow. */
    static final String FOLLOWED_STATUS = "IS_SUBSCRIBED";
    static final String CAN_FOLLOW_STATUS = "CAN_SUBSCRIBE";
    static final String CANNOT_FOLLOW_STATUS = "CANNOT_SUBSCRIBE";

    /** The source every event of this filter carries in the diagnostic report. */
    private static final String SOURCE = "FollowedReels";

    /**
     * The diagnostic counter routes: the pages and sections handed in, each counted with what came
     * off it, the listener walk's copy of each insert, and every item read, with what the read found
     * as the kind.
     */
    static final String PAGES_ROUTE = "Followed reels pages";
    static final String SECTIONS_ROUTE = "Followed reels sections";
    static final String ANNOUNCED_ROUTE = "Followed reels announcements";
    static final String ITEMS_ROUTE = "Followed reels status";

    /** What reading one item found. Only {@link #NOT_FOLLOWED} comes off. */
    static final String FOLLOWED = "followed";
    static final String NOT_FOLLOWED = "not followed";
    static final String CANT_FOLLOW = "can't be followed";
    static final String OTHER_STATUS = "follow status ";
    static final String NO_STATUS = "no follow status";
    static final String NO_MODEL = "no reel model";
    static final String NOT_PATCHED = "status reader not patched";
    static final String READ_FAILED = "read failed";

    /** Counted on {@link #SECTIONS_ROUTE} for each viewer's first reel, kept without asking either rule. */
    static final String FIRST_REEL = "first reel of a viewer";
    /** Counted on {@link #SECTIONS_ROUTE} for each viewer that stopped being filtered. */
    static final String SHOWING_ALL = "viewer showing every reel";
    /** Counted on {@link #SECTIONS_ROUTE} for each run that emptied a viewer while none could be on screen. */
    static final String HELD_OFF_SCREEN = "viewer out of reels off screen";

    /** What the page routes count a reel the word lists or the link rule took off under. */
    static final String WORDS_REASON = "your words";
    static final String LINKS_REASON = "website link";
    /** What the page routes count a reel Hide reels with few likes took off under (#693). */
    static final String FEW_LIKES_REASON = "few likes";
    /** What the page routes count a photo post Hide photo posts in Reels took off under (#267). */
    static final String PHOTO_REASON = "photo or text post";
    /** What the page routes count a reel Hide reels you've already watched took off under (#783). */
    static final String PLAYED_REASON = "played before";

    /**
     * Pages in a row a viewer may have emptied of reels before it stops being filtered. Facebook
     * fetched about 180 emptied pages in 30 seconds before it gave up (0.21.0 release walk), and
     * asks for the next page within milliseconds, so ten cost under a second.
     */
    static final int EMPTIED_PAGES_LIMIT = 10;

    /**
     * The longest wait between two emptied pages of one run. Facebook's own fetch after an empty page
     * comes within milliseconds; a page a swipe asked for comes seconds after the last, and starts
     * the run over (#769).
     */
    static final long RUN_GAP_MS = 1_000;

    /** After this many empty pages, admit one page of photos or one video below the minimum. */
    static final int EMPTY_PAGE_LIMIT = 30;

    /** What the filter knows about one Reels viewer. Read and written under {@link #VIEWERS}. */
    private static final class Viewer {
        boolean hadFirstReel;
        int emptiedReelPages;
        /** When the last page that lost a reel to a rule came, or {@link #NONE}. */
        long lastEmptiedAt = NONE;
        int emptyPages;
        boolean showingAll;
    }

    /**
     * How long after a player opens the first reel to come through is taken as the one it opened
     * on. Its page comes within a second or so of the tap (emulator 2026-11-24, #565).
     */
    static final long OPENING_WINDOW_MS = 10_000;
    /** Counted on a page route for the reel a player opened on, kept without asking any rule. */
    static final String OPENING_REEL = "reel a player opened on";

    /** When a reels player last opened and no page has brought its first reel yet, or NONE. */
    private static final AtomicLong OPENED_AT = new AtomicLong(Long.MIN_VALUE);
    private static final long NONE = Long.MIN_VALUE;

    /** How many of the reels players lately opened on are still known, by id and by model. */
    static final int OPENED_REELS_KNOWN = 8;
    /**
     * How long a reel a player opened on stays known by its id and model. Facebook hands it on in a
     * new item moments after its first page (#565, #715). Kept for the whole run, a reel opened once
     * skipped every rule on a later page of any viewer, a watched one included.
     */
    static final long OPENED_KEEP_MS = 30_000;
    /**
     * The ids of the reels players lately opened on, newest last, with when each became known. Read
     * and written under {@link #VIEWERS}.
     */
    private static final LinkedHashMap<String, Long> OPENED_IDS = new LinkedHashMap<>();
    /** The models of those reels, for one whose id can't be read, and when. Weak, and under {@link #VIEWERS}. */
    private static final Map<Object, Long> OPENED_MODELS = new WeakHashMap<>();
    /** The reel model's id field, as Facebook's tree reads it. */
    private static final int ID_FIELD = "id".hashCode();

    /** Stands in for the uptime clock when a test sets it. */
    @Nullable
    static volatile LongSupplier clockForTests;

    /** The Reels controllers seen so far. Weak, so a closed viewer's goes with it. */
    private static final Map<Object, Viewer> VIEWERS = new WeakHashMap<>();
    /** The reels every route keeps: each viewer's first, and every reel of a viewer showing all. */
    private static final Set<Object> KEPT = Collections.newSetFromMap(new WeakHashMap<>());
    /**
     * The items the controller launched a viewer with ({@link #injectedVideo}), the reel a link, a
     * chat or a feed tap opened. Weak, and under {@link #VIEWERS}. The other page rules leave these,
     * Hide sponsored reels included (#710).
     */
    private static final Set<Object> LAUNCHED = Collections.newSetFromMap(new WeakHashMap<>());
    /**
     * Launch-list items whose reel isn't known by its model and id yet. The launch hook has no model
     * class to read them with, so the next pass, which has, records them ({@link #knowLaunched}).
     * Weak, and under {@link #VIEWERS}.
     */
    private static final Set<Object> LAUNCHED_UNKNOWN = Collections.newSetFromMap(new WeakHashMap<>());

    /** What {@link #followStatus} answers until the patch fills it in. */
    static final Object UNPATCHED = new Object();

    /** The follow status of a reel model, read through the stub the patch filled in or a test's stand-in. */
    interface Statuses {
        /** The status, an enum constant or null, or {@link #UNPATCHED}. */
        @Nullable
        Object status(Object model);
    }

    static final Statuses PATCHED = model -> followStatus(model, null, false);

    private FollowedReels() {
    }

    /**
     * Injection point, filled in by the patch: the follow status of a reel's author, as the reel's
     * Follow button reads it. The patch replaces this body with Facebook's call on the instance its
     * class keeps, which goes in [unused], and hands [fresh] on as it came; the Follow button passes
     * false. Only a reel model of the class the patch names may be passed.
     */
    public static Object followStatus(Object model, Object unused, boolean fresh) {
        return UNPATCHED;
    }

    /**
     * Called as a reels player opens: a video or reel tapped in the feed, or one opened from a link,
     * a chat or Saved. The first reel a page brings within {@link #OPENING_WINDOW_MS} is the one it
     * opened on, and it stays whatever the rules say, as a viewer's first reel does. The switch is
     * about the Reels tab, and a player that lost the video it was opened for showed another video
     * in its place, or nothing (#565). Never throws.
     */
    static void playerOpening() {
        try {
            OPENED_AT.set(now());
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "followed reels player opening", failure);
        }
    }

    /**
     * Facebook can refresh the same album video with a new story id after its first item consumed the
     * opening signal (#715). Only the controller's launch list reaches here. Keep the exact item
     * through the insert and announcement, without exempting any later one-item page. Its reel is
     * also known by its model and id from the next pass on, as an opening's is: when another page took
     * the opening first, or none was heard, Facebook handing the tapped reel on again in a new item
     * lost it, and the player showed another video or nothing (#565).
     */
    public static void injectedVideo(@Nullable Collection<?> page) {
        try {
            if (page == null || page.size() != 1 || !Utils.settingsReady()) return;
            Object item = page.iterator().next();
            if (item == null) return;
            synchronized (VIEWERS) {
                KEPT.add(item);
                LAUNCHED.add(item);
                LAUNCHED_UNKNOWN.add(item);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "injected reel", failure);
        }
    }

    /** Records the reel of each launch-list item not known yet by its model and id. */
    private static void knowLaunched(String modelClassName) {
        List<Object> items;
        synchronized (VIEWERS) {
            if (LAUNCHED_UNKNOWN.isEmpty()) return;
            items = new ArrayList<>(LAUNCHED_UNKNOWN);
            LAUNCHED_UNKNOWN.clear();
        }
        for (Object item : items) {
            if (item == null) continue;
            String by = keepIdentity(item, modelClassName);
            Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                    () -> "kept the reel of a viewer's launch list, known by " + by);
        }
    }

    /** Whether a player opened within {@link #OPENING_WINDOW_MS} and no page has brought its reel yet. */
    private static boolean playerOpenedLately() {
        long opened = OPENED_AT.get();
        return opened != NONE && now() - opened <= OPENING_WINDOW_MS;
    }

    /**
     * Keeps [first], the first reel of a page, as the reel a player opened on, once per opening, and
     * counts it on [route]. Nothing without a reel, so a page of cards leaves the opening waiting.
     * The reel is also known by its model's id and its model from then on, so every item Facebook
     * hands it on in stays too.
     */
    private static void keepOpeningReel(@Nullable Object first, String modelClassName, String route) {
        if (first == null) return;
        long opened = OPENED_AT.get();
        if (opened == NONE || now() - opened > OPENING_WINDOW_MS || !OPENED_AT.compareAndSet(opened, NONE)) return;
        String by = keepIdentity(first, modelClassName);
        FeedFilterCounters.sawKind(route, OPENING_REEL);
        Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                () -> "kept the reel a player opened on, known by " + by);
    }

    /** A section and the later item insert can carry the same video in different wrappers (#565). */
    private static String keepIdentity(Object first, String modelClassName) {
        Object model = modelOf(first, modelClassName);
        String id = idOf(model);
        long at = now();
        synchronized (VIEWERS) {
            KEPT.add(first);
            if (model != null) OPENED_MODELS.put(model, at);
            if (id != null) {
                OPENED_IDS.remove(id);
                OPENED_IDS.put(id, at);
                while (OPENED_IDS.size() > OPENED_REELS_KNOWN) OPENED_IDS.remove(OPENED_IDS.keySet().iterator().next());
            }
        }
        return id != null ? "its id" : model != null ? "its model" : "its item alone";
    }

    /**
     * Whether [item] holds a reel a player opened on within {@link #OPENED_KEEP_MS}, whatever item it
     * came in. Never throws.
     */
    private static boolean openedOn(@Nullable Object item, String modelClassName) {
        if (item == null) return false;
        knowLaunched(modelClassName);
        long now = now();
        synchronized (VIEWERS) {
            OPENED_IDS.values().removeIf(at -> now - at > OPENED_KEEP_MS);
            OPENED_MODELS.values().removeIf(at -> now - at > OPENED_KEEP_MS);
            if (OPENED_IDS.isEmpty() && OPENED_MODELS.isEmpty()) return false;
        }
        Object model = modelOf(item, modelClassName);
        if (model == null) return false;
        String id = idOf(model);
        synchronized (VIEWERS) {
            return OPENED_MODELS.containsKey(model) || (id != null && OPENED_IDS.containsKey(id));
        }
    }

    /**
     * For another rule's page of reels (#710): while a player opened lately, keeps [page]'s first
     * reel as the one it opened on, the same record this rule's own pages fill, counted on [route].
     * Whichever rule sees the opening's page first records it, and both spare it through
     * {@link #isOpenedReel}. Never throws.
     */
    public static void noteOpening(@Nullable Collection<?> page, String modelClassName, String route) {
        try {
            if (page != null && !page.isEmpty() && playerOpenedLately()) {
                keepOpeningReel(firstReel(page, openingItems(modelClassName)), modelClassName, route);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "reel a player opened on", failure);
        }
    }

    /** {@link #noteOpening} for a page of sections, with the first reel of any section. Never throws. */
    public static void noteOpeningSections(@Nullable List<?> page, String modelClassName, String route) {
        try {
            if (page != null && !page.isEmpty() && playerOpenedLately()) {
                keepOpeningReel(ReelSections.firstItem(page, openingItems(modelClassName)), modelClassName, route);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "reel a player opened on", failure);
        }
    }

    /**
     * Whether [item] holds a reel a player lately opened on, from a link, a chat, Saved or a feed
     * tap, so a page rule leaves it where Facebook put it. Never throws.
     */
    public static boolean isOpenedReel(@Nullable Object item, String modelClassName) {
        try {
            return isLaunchedItem(item) || openedOn(item, modelClassName);
        } catch (Throwable failure) {
            return false;
        }
    }

    /**
     * Whether [item] is the one the controller launched a viewer with, the reel a link, a chat or a
     * feed tap opened, as the very item it handed over (#710). The opening window can pass before a
     * cold start's first page, and the launch list holds the reel whatever came first. Hide
     * sponsored reels asks this, since it has no reel model class to read a model with: a link to a
     * reel a Page boosts brings it as an ad, and taking it started the viewer on the next reel.
     * Never throws.
     */
    public static boolean isLaunchedItem(@Nullable Object item) {
        if (item == null) return false;
        try {
            synchronized (VIEWERS) {
                return LAUNCHED.contains(item);
            }
        } catch (Throwable failure) {
            return false;
        }
    }

    /** [item]'s reel model, or null when it holds none or can't be read. Never throws. */
    @Nullable
    private static Object modelOf(@Nullable Object item, String modelClassName) {
        try {
            return GenAiReelFilter.reelModel(item, modelClassName);
        } catch (Throwable unreadable) {
            return null;
        }
    }

    /** [model]'s id, when it's one of Facebook's live trees and has one, or null. Never throws. */
    @Nullable
    private static String idOf(@Nullable Object model) {
        try {
            if (model == null || !PostDetails.isLiveTree(model)) return null;
            String id = PostDetails.string(model, ID_FIELD);
            return id == null || id.isEmpty() ? null : id;
        } catch (Throwable unreadable) {
            return null;
        }
    }

    /** Another rule can receive the same opening before the photo filter does. */
    private static ReelSections.Pick openingItems(String modelClassName) {
        boolean photos = ReelPhotos.switchedOn();
        return item -> viewerReel(item, modelClassName, photos, ReelPhotos.PATCHED);
    }

    // In Search several videos can arrive as bare stories before the first reel model,
    // which can be a photo. Count the videos for both opening and empty-page safeguards.
    private static boolean viewerReel(Object item, String modelClassName, boolean photos, ReelPhotos.Media reader) {
        return modelOf(item, modelClassName) != null || photos && ReelPhotos.VIDEO.equals(
                ReelPhotos.kindOf(item, modelClassName, reader));
    }

    @Nullable
    private static Object firstReel(Collection<?> page, ReelSections.Pick isReel) {
        for (Object item : page) {
            if (isReel.picks(item)) return item;
        }
        return null;
    }

    private static long now() {
        LongSupplier clock = clockForTests;
        return clock != null ? clock.getAsLong() : SystemClock.uptimeMillis();
    }

    /**
     * Injection point, before a page of reels enters the item collection: the same items without
     * the reels whose author you could follow and don't, or the very same collection when there were
     * none. The patch also hands it a one-item list from the collection's one-item insert, and skips
     * the insert when the answer comes back empty. Never throws.
     *
     * @param page           the page about to be added to the Reels collection.
     * @param modelClassName binary name of the reel model's class, as the patch resolved it.
     */
    public static Collection<?> followedOnly(Collection<?> page, String modelClassName) {
        return followedOnly(page, modelClassName, PATCHED, PAGES_ROUTE);
    }

    /**
     * Injection point, before the collection's listener walk after an insert: {@link #followedOnly},
     * counted on {@link #ANNOUNCED_ROUTE} so its items aren't counted twice. Never throws.
     */
    public static Collection<?> followedOnlyAnnounced(Collection<?> page, String modelClassName) {
        return followedOnly(page, modelClassName, PATCHED, ANNOUNCED_ROUTE);
    }

    static Collection<?> followedOnly(Collection<?> page, String modelClassName, Statuses statuses, String route) {
        return followedOnly(page, modelClassName, statuses, ReelWords.PATCHED, route);
    }

    static Collection<?> followedOnly(Collection<?> page, String modelClassName, Statuses statuses,
            ReelLanguages.Captions captions, String route) {
        return followedOnly(page, modelClassName, statuses, ReelWords.withLanguages(captions), route);
    }

    static Collection<?> followedOnly(Collection<?> page, String modelClassName, Statuses statuses,
            ReelWords.Readers readers, String route) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            FeedFilterCounters.sawList(route, page == null ? 0 : page.size());
            if (page == null || page.isEmpty()) return page;
            boolean countItems = PAGES_ROUTE.equals(route);
            Pass pass = Pass.start(modelClassName, statuses, readers, countItems);
            if (pass == null) return page;
            if (playerOpenedLately()) keepOpeningReel(firstReel(page, pass::isViewerReel), modelClassName, route);

            ArrayList<Object> kept = new ArrayList<>(page.size());
            for (Object item : page) {
                if (!pass.drops(item)) kept.add(item);
            }
            if (pass.dropped() == 0) return page;

            pass.countOn(route);
            final int droppedItems = pass.dropped();
            final String where = countItems ? "dropped " : "announcement dropped ";
            Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                    () -> where + droppedItems + " of " + page.size());
            return kept;
        } catch (Throwable failure) {
            // Anything thrown here would go on into Facebook's Reels page insert.
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "followed reels page filter", failure);
            Logger.diagnosticError(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                    () -> "could not filter a page", failure);
            return page;
        }
    }

    /**
     * Injection point, before a page of sections reaches the Reels controller: the same page with
     * the reels of authors you don't follow taken out of each section's list, or the very same page
     * when there were none. The first reel of the controller's first page stays, and a controller
     * that runs out of reels gets its pages as Facebook sent them from then on. A run of photo
     * posts alone never switches off filtering. Never throws.
     *
     * @param controller     the Reels controller the page is for, the method's own instance.
     * @param page           the sections about to be added to the Reels list.
     * @param modelClassName binary name of the reel model's class, as the patch resolved it.
     */
    public static List<?> followedSections(Object controller, List<?> page, String modelClassName) {
        return followedSections(controller, page, modelClassName, PATCHED, ReelWords.PATCHED);
    }

    static List<?> followedSections(List<?> page, String modelClassName, Statuses statuses) {
        return followedSections(null, page, modelClassName, statuses, ReelLanguages.PATCHED);
    }

    static List<?> followedSections(List<?> page, String modelClassName, Statuses statuses,
            ReelLanguages.Captions captions) {
        return followedSections(null, page, modelClassName, statuses, captions);
    }

    static List<?> followedSections(@Nullable Object controller, List<?> page, String modelClassName,
            Statuses statuses, ReelLanguages.Captions captions) {
        return followedSections(controller, page, modelClassName, statuses, ReelWords.withLanguages(captions));
    }

    static List<?> followedSections(@Nullable Object controller, List<?> page, String modelClassName,
            Statuses statuses, ReelWords.Readers readers) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            FeedFilterCounters.sawList(SECTIONS_ROUTE, page == null ? 0 : page.size());
            if (page == null || page.isEmpty()) return page;
            Pass pass = Pass.start(modelClassName, statuses, readers, true);
            if (pass == null) return page;
            if (playerOpenedLately()) {
                keepOpeningReel(ReelSections.firstItem(page, pass::isViewerReel), modelClassName, SECTIONS_ROUTE);
            }
            Viewer viewer = viewer(controller);
            if (viewer != null && keepPage(viewer, page, pass)) return page;
            if (viewer != null) keepFirstReel(viewer, page, pass);

            ReelSections.Result result = ReelSections.strip(page, pass::drops, FamilyNames.REEL_DECLUTTER, SOURCE);
            if (viewer != null) countPage(viewer, result, pass);
            if (result.dropped == 0) return page;

            pass.countOn(SECTIONS_ROUTE);
            Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                    () -> "section filter dropped " + result.dropped + " item(s) from " + page.size() + " section(s)");
            return result.page;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "followed reels section filter", failure);
            Logger.diagnosticError(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                    () -> "could not filter a page of sections", failure);
            return page;
        }
    }

    /** What the filter knows about [controller], new the first time it comes. Null without one. */
    @Nullable
    private static Viewer viewer(@Nullable Object controller) {
        if (controller == null) return null;
        synchronized (VIEWERS) {
            Viewer viewer = VIEWERS.get(controller);
            if (viewer == null) {
                viewer = new Viewer();
                VIEWERS.put(controller, viewer);
            }
            return viewer;
        }
    }

    /** Whether [item] holds a reel model of [modelClassName]'s class. Never throws. */
    private static ReelSections.Pick reels(String modelClassName) {
        return item -> {
            try {
                return GenAiReelFilter.reelModel(item, modelClassName) != null;
            } catch (Throwable unreadable) {
                return false;
            }
        };
    }

    /**
     * Remember each item for the later insert and announcement. A viewer out of reels keeps
     * everything. After a long run without a reel, a page of photos can get through once, but
     * a page with any other reel still goes through all the rules.
     */
    private static boolean keepPage(Viewer viewer, List<?> page, Pass pass) {
        boolean showAll;
        synchronized (VIEWERS) {
            showAll = viewer.showingAll;
            if (!showAll) {
                if (viewer.emptyPages < EMPTY_PAGE_LIMIT) return false;
                pass.relaxMinimums = pass.minimums != null;
                if (!pass.photos) return false;
            }
        }
        ReelSections.Pick isReel = reels(pass.modelClassName);
        ArrayList<Object> reels = new ArrayList<>();
        Object other = ReelSections.firstItem(page, item -> {
            if (showAll) {
                if (isReel.picks(item)) reels.add(item);
            } else {
                // The photo rule can read a story even when the item has no reel model.
                String kind = ReelPhotos.kindOf(item, pass.modelClassName, pass.readers.photos);
                if (ReelPhotos.hides(kind)) reels.add(item);
                else if (!ReelLanguages.NO_STORY.equals(kind) || isReel.picks(item)) return true;
            }
            return false;
        });
        if (other != null || reels.isEmpty()) return showAll;
        synchronized (VIEWERS) {
            KEPT.addAll(reels);
            viewer.emptyPages = 0;
        }
        if (!showAll) FeedFilterCounters.sawKind(SECTIONS_ROUTE, "kept a page of photos");
        return true;
    }

    /**
     * Remembers the first reel of [viewer]'s first page holding one, so no rule takes it, once per
     * viewer. A page of cards alone leaves the viewer waiting for its first reel.
     */
    private static void keepFirstReel(Viewer viewer, List<?> page, Pass pass) {
        synchronized (VIEWERS) {
            if (viewer.hadFirstReel) return;
        }
        Object first = ReelSections.firstItem(page, pass::isViewerReel);
        if (first == null) return;
        synchronized (VIEWERS) {
            if (viewer.hadFirstReel) return;
            viewer.hadFirstReel = true;
        }
        keepIdentity(first, pass.modelClassName);
        FeedFilterCounters.sawKind(SECTIONS_ROUTE, FIRST_REEL);
        Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE, () -> "kept a new viewer's first reel");
    }

    /**
     * Cards leave both runs alone. Only a page that lost a reel to a rule other than a minimum spends the ten-page
     * budget, and only while each comes within {@link #RUN_GAP_MS} of the one before. A kept reel ends both runs,
     * even on a page that lost some photos. A run that spends the budget while no viewer can be on screen
     * ({@link FeedVideoAlone#viewerMayShow}) keeps the viewer filtered and says nothing: on Home, the feed's own
     * reels emptied ten pages in a burst and the toast came over the feed (S22 2026-12-29). The run goes on, so the
     * first emptied page of it after a viewer opens stops the filtering.
     */
    private static void countPage(Viewer viewer, ReelSections.Result result, Pass pass) {
        boolean holdsReel = ReelSections.firstItem(result.page, pass::isViewerReel) != null;
        long at = now();
        boolean firstPast;
        synchronized (VIEWERS) {
            if (holdsReel) {
                viewer.emptiedReelPages = 0;
                viewer.lastEmptiedAt = NONE;
                viewer.emptyPages = 0;
                return;
            }
            if (result.dropped == 0 || viewer.showingAll) return;
            viewer.emptyPages++;
            if (result.dropped == pass.photoPosts + (pass.minimums == null ? 0 : pass.minimums.dropped())) return;
            if (viewer.lastEmptiedAt == NONE || at - viewer.lastEmptiedAt > RUN_GAP_MS) viewer.emptiedReelPages = 0;
            viewer.lastEmptiedAt = at;
            if (++viewer.emptiedReelPages < EMPTIED_PAGES_LIMIT) return;
            firstPast = viewer.emptiedReelPages == EMPTIED_PAGES_LIMIT;
        }
        if (!FeedVideoAlone.viewerMayShow()) {
            if (firstPast) {
                FeedFilterCounters.sawKind(SECTIONS_ROUTE, HELD_OFF_SCREEN);
                Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                        () -> "a viewer lost every reel on " + EMPTIED_PAGES_LIMIT
                                + " reel pages with no viewer on screen, so it stays filtered");
            }
            return;
        }
        synchronized (VIEWERS) {
            if (viewer.showingAll) return;
            viewer.showingAll = true;
        }
        FeedFilterCounters.sawKind(SECTIONS_ROUTE, SHOWING_ALL);
        Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                () -> "a viewer lost every reel on " + EMPTIED_PAGES_LIMIT + " reel pages, so it shows every reel now");
        Utils.showToastLong(L10n.t("Filters ran out of reels, so these aren't filtered."));
    }

    /** Whether [item] is a reel every route keeps: a viewer's first, or one of a viewer showing all. */
    private static boolean kept(Object item) {
        if (item == null) return false;
        synchronized (VIEWERS) {
            return KEPT.contains(item);
        }
    }

    /** Forgets every viewer, any player opening and the stand-in clock, for a test that opens a new one. */
    static void forgetViewers() {
        synchronized (VIEWERS) {
            VIEWERS.clear();
            KEPT.clear();
            LAUNCHED.clear();
            LAUNCHED_UNKNOWN.clear();
            OPENED_IDS.clear();
            OPENED_MODELS.clear();
        }
        OPENED_AT.set(NONE);
        clockForTests = null;
    }

    /** The switch. Off, unreadable, or asked before the settings are ready, the page passes as it came. */
    private static boolean switchedOn() {
        try {
            return Utils.settingsReady() && Settings.FOLLOWED_REELS_ONLY.get();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "followed reels switch read", failure);
            return false;
        }
    }

    /**
     * One page's run of the rules switched on: this followed-only rule, Hide posts in other
     * languages ({@link ReelLanguages}), and Hide posts with words you choose and Hide link posts
     * ({@link ReelWords}), and the minimum counts ({@link ReelLikes}), and Hide photo posts in
     * Reels ({@link ReelPhotos}), and Hide reels you've already watched ({@link SeenPosts#playedReel}),
     * with how many items each took off.
     */
    private static final class Pass {
        private final boolean followedOnly;
        private final boolean languages;
        private final boolean words;
        private final boolean links;
        @Nullable private final ReelLikes minimums;
        private final boolean photos;
        private final boolean played;
        private final String modelClassName;
        private final Statuses statuses;
        private final ReelWords.Readers readers;
        /** Whether each item read is counted on the rules' item routes; the listener walk's copy isn't. */
        private final boolean countItems;
        private int notFollowed;
        private int otherLanguage;
        private int withWords;
        private int withLinks;
        private int photoPosts;
        private int playedReels;
        private boolean relaxMinimums;

        private boolean isViewerReel(Object item) {
            return viewerReel(item, modelClassName, photos, readers.photos);
        }

        private Pass(boolean followedOnly, boolean languages, boolean words, boolean links, @Nullable ReelLikes minimums,
                boolean photos, boolean played, String modelClassName, Statuses statuses,
                ReelWords.Readers readers, boolean countItems) {
            this.followedOnly = followedOnly;
            this.languages = languages;
            this.words = words;
            this.links = links;
            this.minimums = minimums;
            this.photos = photos;
            this.played = played;
            this.modelClassName = modelClassName;
            this.statuses = statuses;
            this.readers = readers;
            this.countItems = countItems;
        }

        /** The run for a page, or null when no rule is on and the page passes as it came. */
        @Nullable
        static Pass start(String modelClassName, Statuses statuses, ReelWords.Readers readers, boolean countItems) {
            boolean followedOnly = switchedOn();
            boolean languages = ReelLanguages.switchedOn();
            boolean words = ReelWords.WORDS.switchedOn();
            boolean links = ReelWords.LINKS.switchedOn();
            ReelLikes minimums = ReelLikes.start();
            boolean photos = ReelPhotos.switchedOn();
            boolean played = SeenPosts.reelsOn();
            if (!followedOnly && !languages && !words && !links && minimums == null && !photos && !played) {
                return null;
            }
            return new Pass(followedOnly, languages, words, links, minimums, photos, played, modelClassName,
                    statuses, readers, countItems);
        }

        /**
         * Whether [item] comes off. The follow rule reads first, so a reel both it and a caption rule
         * would take is counted once, as not followed, and its caption is never read. The caption
         * rules go in the order News feed runs them: words, languages, then links. A reel a viewer
         * keeps, and a reel a player lately opened on in whatever item it comes, is never read. A photo
         * post is no reel at all, so the photo rule reads first and counts it as what it is (#267). The
         * played rule reads last, so a reel another rule takes doesn't use up the once more that Let
         * each post come back once gives it.
         */
        boolean drops(Object item) {
            if (kept(item) || openedOn(item, modelClassName)) return false;
            if (photos && (countItems ? ReelPhotos.drops(item, modelClassName, readers.photos)
                    : ReelPhotos.hides(ReelPhotos.kindOf(item, modelClassName, readers.photos)))) {
                photoPosts++;
                return true;
            }
            if (followedOnly && (countItems ? FollowedReels.drops(item, modelClassName, statuses)
                    : NOT_FOLLOWED.equals(kindOf(item, modelClassName, statuses)))) {
                notFollowed++;
                return true;
            }
            if (words && caption(ReelWords.WORDS, item, readers.words)) {
                withWords++;
                return true;
            }
            if (languages && (countItems ? ReelLanguages.drops(item, modelClassName, readers.languages)
                    : ReelLanguages.hides(ReelLanguages.kindOf(item, modelClassName, readers.languages)))) {
                otherLanguage++;
                return true;
            }
            if (links && caption(ReelWords.LINKS, item, readers.links)) {
                withLinks++;
                return true;
            }
            // Keep the other rules even when every video so far was below the minimum (#693).
            if (relaxMinimums && isViewerReel(item)) {
                relaxMinimums = false;
                keepIdentity(item, modelClassName);
                FeedFilterCounters.sawKind(SECTIONS_ROUTE, "kept one reel after empty pages");
                return false;
            }
            // After the rules above, so a reel a caption rule takes is never read for its counts.
            if (minimums != null && minimums.drops(item, modelClassName, readers.likes, countItems)) return true;
            if (played && playedBefore(item)) {
                playedReels++;
                return true;
            }
            return false;
        }

        /** Whether [item]'s story holds a video you played, by Hide seen posts' list. Never throws. */
        private boolean playedBefore(Object item) {
            Object story;
            try {
                story = GenAiReelFilter.reelStory(item, modelClassName);
            } catch (Throwable unreadable) {
                return false;
            }
            return story != null && SeenPosts.playedReel(story);
        }

        /** Whether [rule] takes [item] off, counted on its route unless this is the listener walk's copy. */
        private boolean caption(ReelWords.Rule rule, Object item, ReelLanguages.Captions reader) {
            return countItems ? rule.drops(item, modelClassName, reader)
                    : rule.hides(rule.kindOf(item, modelClassName, reader));
        }

        int dropped() {
            return notFollowed + otherLanguage + withWords + withLinks + photoPosts + playedReels
                    + (minimums == null ? 0 : minimums.dropped());
        }

        /** What came off the page, on [route] under each rule's reason. */
        void countOn(String route) {
            if (notFollowed > 0) FeedFilterCounters.removed(route, notFollowed, NOT_FOLLOWED);
            if (otherLanguage > 0) FeedFilterCounters.removed(route, otherLanguage, PostLanguages.REASON);
            if (withWords > 0) FeedFilterCounters.removed(route, withWords, WORDS_REASON);
            if (withLinks > 0) FeedFilterCounters.removed(route, withLinks, LINKS_REASON);
            if (minimums != null) minimums.countOn(route);
            if (photoPosts > 0) FeedFilterCounters.removed(route, photoPosts, PHOTO_REASON);
            if (playedReels > 0) FeedFilterCounters.removed(route, playedReels, PLAYED_REASON);
        }
    }

    /**
     * Whether the item comes off its page. Every item read is counted on the items route under what
     * the read found, and a dropped one as a removal, so a kept reel always has a reason in the report.
     */
    private static boolean drops(Object item, String modelClassName, Statuses statuses) {
        String kind = kindOf(item, modelClassName, statuses);
        FeedFilterCounters.sawList(ITEMS_ROUTE, 1);
        FeedFilterCounters.sawKind(ITEMS_ROUTE, kind);
        if (!NOT_FOLLOWED.equals(kind)) return false;
        FeedFilterCounters.removed(ITEMS_ROUTE, 1, kind);
        return true;
    }

    /** What one item counts as, by its reel model's follow status. Never throws. */
    static String kindOf(@Nullable Object item, String modelClassName, Statuses statuses) {
        Object model;
        try {
            model = GenAiReelFilter.reelModel(item, modelClassName);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "reel model reader", failure);
            return READ_FAILED;
        }
        if (model == null) return NO_MODEL;

        Object status;
        try {
            status = statuses.status(model);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "follow status", failure);
            return READ_FAILED;
        }
        if (status == UNPATCHED) {
            HookStatus.missingMember(FamilyNames.REEL_DECLUTTER, "method", "reel model", "follow status");
            return NOT_PATCHED;
        }
        if (!(status instanceof Enum)) return NO_STATUS;

        HookStatus.bound(FamilyNames.REEL_DECLUTTER, "follow status");
        String name = ((Enum<?>) status).name();
        if (CAN_FOLLOW_STATUS.equals(name)) return NOT_FOLLOWED;
        if (FOLLOWED_STATUS.equals(name)) return FOLLOWED;
        if (CANNOT_FOLLOW_STATUS.equals(name)) return CANT_FOLLOW;
        return OTHER_STATUS + name;
    }
}
