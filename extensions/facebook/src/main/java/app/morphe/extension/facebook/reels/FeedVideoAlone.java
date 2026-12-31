/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;

import app.morphe.extension.facebook.media.TapToPlay;
import app.morphe.extension.facebook.navigation.FacebookTabs;
import app.morphe.extension.facebook.navigation.StartTabRoute;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Opens a video tapped in the feed on its own, with no reels to swipe to after it (#161).
 *
 * <p>A video or reel tapped in the feed opens one of Facebook's full-screen players: a screen of its
 * own over the main one, or, for a reel in the feed, the Warion viewer inside the main screen. The
 * player starts with that one video, then fills in reels after it, and those are the endless reels a
 * swipe up leads to. The patch tells this class when a feed video tap goes through Facebook's Warion
 * step, where the reels viewer opens from, and when a Warion viewer opens and closes, and asks it
 * before every "fetch more" a reels feed makes and every time a reels data source asks whether it
 * shows its seed video alone.
 *
 * <p>With the switch on, a reels feed or data source that never asked before is taken to be a tapped
 * video's player when it first asks within {@link #WINDOW_MS} of a Warion step or of the reels viewer
 * opening from a feed, while a Warion viewer that opened within that time of one is open, or while a
 * full-screen player screen created within that time of one is in front. It gets no more reels (its
 * seed video alone, in the data source's case, a reel or a feed's ordinary video alike) then and on
 * every later ask, except the data source's first seed check, which starts the video loading and
 * keeps Facebook's answer ({@link #seedCheck}), while the page it lets through keeps the tapped
 * video only, or is skipped whole when the data source holds the video already ({@link #vending},
 * #457). One held for a Warion
 * viewer is decided again on its first ask after that viewer closes. One that first asked from the
 * main screen with no viewer open, the Reels and Video tabs' among them, keeps Facebook's answer, and
 * so does one asking in a viewer or player screen no feed video opened: the Watch page on a screen of
 * its own, or the reels viewer opened from a link or from anywhere but a feed (S22 audit 2026-10-18,
 * where both spun for good). A reels viewer whose params say it opened from a feed also shows no
 * loading page after its video. Off, paused, before the settings are ready, or when anything here
 * fails, everything gets Facebook's own answer.
 *
 * <p>Open shared reels on their own (#421) does the same for a reels viewer whose origin says it
 * opened from a link in another app or from a chat ({@link #shared}): its entry starts the window a
 * feed video's tap would. Each switch only covers its own origins, and a feed video tap never counts
 * for the shared switch. A link's viewer opens with no video in it ("Start new transition for vid[..]
 * failed"): its reels feed's fetch and the burst of seed checks its data source asks as it starts are
 * what bring the linked reel in (S22 2026-11-08, where holding the fetch, and then the seed checks
 * after the first, each left the viewer black). So a shared viewer gets Facebook's answers until a
 * reel takes the screen ({@link #reelOnScreen}, about 150 ms in, with a Reels player or with none
 * for a live link whose reel loads by itself), and is held from then on, before the ask a second
 * later that brings Facebook's "Up next" reel. The page that fetch brings holds the reels after the
 * linked one too, so while its viewer gets Facebook's answers each page its loader hands the viewer
 * keeps its first reel only ({@link #vending}).
 *
 * <p>A shared video drawn as a small link card on a post opens another way (#804): the card's tap
 * opens Facebook's link screen ({@link #LINK_CARD_SCREEN}), and that opens a full-screen player
 * screen for a Watch link, with no Warion step and no reels viewer entry. With Open feed videos on
 * their own such a player is the card's, and it goes the shared reel's way: Facebook's answers until
 * the video is on screen, nothing after it.
 */
public final class FeedVideoAlone {
    /** Counted once for each player a feed video opened that this kept to that video. */
    static final String OPENED = "Feed video opened on its own";

    /** Counted each time that player asked for more reels and got none. */
    static final String HELD_BACK = "More reels held back";

    /** Counted once for each reels viewer from a feed, or a shared reel's, whose list was told no more reels are coming. */
    static final String NO_LOADING_PAGE = "Reels loading page left out";

    /** Counted for each reel left out of a page handed to a shared reel's viewer while it loads that reel. */
    static final String LEFT_OUT = "Reels after a shared reel left out";

    /** Counted for each video left out of the page that brings a tapped feed video into its player (#457). */
    static final String NEXT_LEFT_OUT = "Videos after a feed video left out";

    /** How long after a feed video tap its player's first ask for more is still taken as that player's. */
    static final long WINDOW_MS = 5000;

    /** Facebook's full-screen player, the manifest screen a video or reel tapped in the feed opens in. */
    static final Set<String> PLAYER_SCREENS = Set.of(
            "com.facebook.katana.immersiveactivity.ImmersiveActivity",
            "com.facebook.katana.immersiveactivity.ImmersivePortraitActivity");

    /**
     * The surfaces of Facebook's feeds, a player origin's part before "::": home, groups, profiles,
     * pages, a single post, and the Following and Friends feeds. The Reels tab, a profile's reels,
     * search and notifications aren't among them.
     */
    static final Set<String> FEED_SURFACES = Set.of("newsfeed", "group", "user_timeline", "profile",
            "page_timeline", "permalink", "following_np_subtab", "friendly_feed");

    /**
     * The surfaces of a reel opened from outside the feeds, for Open shared reels on their own
     * (#421): a link from another app ("external_deeplink", S22 2026-11-07 with a facebook.com/reel
     * link) and the chats in Facebook ("messaging", the surface 585's PlayerOrigin table files its
     * thread video and shared video subsurfaces under).
     */
    static final Set<String> SHARED_SURFACES = Set.of("external_deeplink", "messaging");

    /** The subsurfaces of an "unknown" origin that are a reel link opened inside the app (#421). */
    static final Set<String> SHARED_SUBSURFACES = Set.of("fb_shorts_viewer");

    /** The screen a link card on a post opens first, which then opens what the link is for (#804). */
    static final String LINK_CARD_SCREEN = "com.facebook.deeplinking.activity.StoryDeepLinkLoadingActivity";

    /** What Facebook asks a full-screen player screen for when a link opens a video in it (#804). */
    static final String WATCH_LINK = "com.facebook.navigation.tabbar.ui.WATCH_TAB_DEEPLINK";

    /**
     * The surfaces a link card's video can say it opened from: none, the Video page's or a link's.
     * Never a feed's, so {@link #fromFeed} misses it.
     */
    static final Set<String> LINK_CARD_SURFACES = Set.of("unknown", "video_home", "external_deeplink");

    /** The screen created or resumed last, or an empty reference. */
    private static volatile WeakReference<Activity> front = new WeakReference<>(null);

    /** The last full-screen player screen a feed video opened, or an empty reference. */
    private static volatile WeakReference<Activity> feedPlayer = new WeakReference<>(null);

    private static boolean watching;

    private static final long NONE = Long.MIN_VALUE;

    private static final String FAMILY = FamilyNames.REEL_DECLUTTER;

    /**
     * Every feed that asked while the switch was on, and whether it's a tapped video's player. Told
     * apart by identity, never {@code equals}, so two of Facebook's feeds can't share an answer.
     */
    private static final List<Feed> FEEDS = new ArrayList<>();

    /** The Warion viewers open now, oldest first. Guarded by FEEDS. */
    private static final List<Viewer> VIEWERS = new ArrayList<>();

    /** When the last feed video tap that no player has used yet came, or NONE. */
    private static final AtomicLong TAPPED_AT = new AtomicLong(NONE);

    /**
     * When a feed video last opened, or NONE once something else opened since. Unlike TAPPED_AT no
     * asker uses it up: it tells whether a Warion viewer or player screen opening now is that video's.
     */
    private static final AtomicLong FEED_OPENED_AT = new AtomicLong(NONE);

    /** When a link card tapped in a feed last opened Facebook's link screen, or NONE once something else opened. */
    private static final AtomicLong LINK_CARD_AT = new AtomicLong(NONE);

    private static final class Feed {
        final WeakReference<Object> feed;
        final boolean player;
        /** The Warion viewer open when it first asked, whose closing ends the hold, or null. */
        @Nullable final Viewer viewer;
        /** The opening a player's first ask came after, or null for one that isn't a player. */
        @Nullable final Opening opening;
        /** Whether it already asked {@link #seedCheck} once. Guarded by FEEDS. */
        boolean asked;
        /** Whether its last {@link #seedCheck} kept Facebook's answer, so the page vended next goes through. Guarded by FEEDS. */
        boolean passed;

        Feed(Object feed, boolean player, @Nullable Viewer viewer, @Nullable Opening opening) {
            this.feed = new WeakReference<>(feed);
            this.player = player;
            this.viewer = viewer;
            this.opening = opening;
        }
    }

    /** A video opening its player: whether a link or a chat opened it, and whether a reel took the screen since. */
    private static final class Opening {
        /** Whether a link opened it, a link card's in a feed among them, so its asks go through until it's on screen. */
        final boolean shared;
        /** Whether that link was a card's in a feed, which is Open feed videos on their own's (#804). */
        final boolean card;
        /** When it opened on the uptime clock, or NONE. */
        final long at;
        volatile boolean reelShown;
        /** Whether the asks it lets through were logged. */
        volatile boolean passLogged;
        /** Whether {@link #sharedViewerList} has taken a list as its viewer's. Guarded by SHARED_LISTS. */
        boolean listTaken;

        Opening(boolean shared, boolean card, long at) {
            this.shared = shared;
            this.card = card;
            this.at = at;
        }
    }

    /** The last video opening, a feed video's, a shared reel's, or none (not shared). */
    private static volatile Opening lastOpening = new Opening(false, false, NONE);

    /** The origin a shared reel's viewer list reads, which names no surface (#421). */
    static final String NO_ORIGIN = "unknown::unknown";

    /** The list params taken as shared reels' viewers', by identity, kept while those viewers live (#421). */
    private static final List<WeakReference<Object>> SHARED_LISTS = new ArrayList<>();

    /** The same for the viewers of link cards' videos (#804). Guarded by SHARED_LISTS. */
    private static final List<WeakReference<Object>> CARD_LISTS = new ArrayList<>();

    /** The newest lists with no origin read when no shared opening could take them, so none takes them later. */
    private static final List<WeakReference<Object>> SEEN_LISTS = new ArrayList<>();

    /** How many such lists {@link #SEEN_LISTS} keeps. */
    private static final int SEEN_KEPT = 16;

    /** A Warion viewer, Facebook's fragment showing a feed reel and what comes after it. */
    private static final class Viewer {
        final WeakReference<Object> fragment;
        /** Whether a feed video opened it, rather than a link or another surface. */
        final boolean fromFeed;
        volatile boolean closed;
        boolean counted;

        Viewer(Object fragment, boolean fromFeed) {
            this.fragment = new WeakReference<>(fragment);
            this.fromFeed = fromFeed;
        }
    }

    /** Stands in for the uptime clock when a test sets it. */
    @Nullable
    static volatile LongSupplier clockForTests;

    private FeedVideoAlone() {
    }

    /** Whether either switch is on and the patch is running. */
    static boolean on() {
        // Settings mustn't load before the extension has its context.
        return Utils.settingsReady() && (Settings.FEED_VIDEOS_ALONE.get() || Settings.SHARED_REELS_ALONE.get());
    }

    /**
     * Whether a video opening from [origin], a player origin as text, is kept to itself: a feed's
     * with Open feed videos on their own, a link's or a chat's with Open shared reels on their own
     * (#421). Called with {@link #on} true.
     */
    static boolean aloneFrom(String origin) {
        if (fromFeed(origin)) return Settings.FEED_VIDEOS_ALONE.get();
        return shared(origin) && Settings.SHARED_REELS_ALONE.get();
    }

    /**
     * Whether [origin], a player origin as text, is a reel opened from a link or a chat (#421): its
     * surface is one of {@link #SHARED_SURFACES}, or it's the reels viewer a Facebook link inside the
     * app opens, "unknown::fb_shorts_viewer" (S22 2026-11-07, a fb://fb_shorts/viewer link).
     */
    static boolean shared(String origin) {
        int cut = origin.indexOf("::");
        String surface = cut < 0 ? origin : origin.substring(0, cut);
        if (SHARED_SURFACES.contains(surface)) return true;
        return cut >= 0 && "unknown".equals(surface) && SHARED_SUBSURFACES.contains(origin.substring(cut + 2));
    }

    /**
     * Called once per Facebook start, from the settings entry's onApplicationCreate, with Clean up
     * Reels in the build: from then on each screen that's created or resumed is the one in front.
     */
    public static synchronized void watch(Context context) {
        try {
            if (watching || !(context instanceof Application)) return;
            ((Application) context).registerActivityLifecycleCallbacks(new Screens());
            watching = true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "feed video screens", failure);
        }
    }

    /** Records [screen] as the one in front. */
    static void inFront(@Nullable Activity screen) {
        front = new WeakReference<>(screen);
    }

    /** Whether the screen in front is a full-screen player a feed video opened. */
    static boolean feedPlayerInFront() {
        Activity screen = front.get();
        return screen != null && !screen.isFinishing() && screen == feedPlayer.get();
    }

    /**
     * Whether a reels viewer can be what's on screen: a screen other than the main one in front, a
     * full-screen player among them, a Warion viewer open, or the main screen on the tab called Reels
     * or Video. Before any screen was seen, or with the main screen's tab unreadable, it can. Only the
     * main screen on Home or another tab with no viewer open can't: a page of reels that comes then is
     * Facebook filling a viewer nobody has open, as the feed's own reels did on Home (S22 2026-12-29).
     * Never throws.
     */
    static boolean viewerMayShow() {
        try {
            Activity screen = front.get();
            if (screen == null || !FacebookTabs.MAIN_TAB_ACTIVITY.equals(screen.getClass().getName())) return true;
            synchronized (FEEDS) {
                if (openViewer() != null) return true;
            }
            String tab = StartTabRoute.shownTab(screen);
            return tab == null || StartTabRoute.isReelsTab(tab);
        } catch (Throwable unreadable) {
            return true;
        }
    }

    /**
     * Whether another Facebook screen came in front of [screen], a reels viewer or a full-screen
     * player in a screen of its own among them. False before any screen was seen. Never throws.
     */
    public static boolean covered(Activity screen) {
        Activity shown = front.get();
        return shown != null && shown != screen;
    }

    /** Whether a feed video opened within WINDOW_MS, with nothing else opening since. */
    private static boolean feedOpenedLately() {
        long opened = FEED_OPENED_AT.get();
        return opened != NONE && now() - opened <= WINDOW_MS;
    }

    /** Whether a link card tapped in a feed opened Facebook's link screen within WINDOW_MS, with nothing else opening since. */
    private static boolean linkCardLately() {
        long opened = LINK_CARD_AT.get();
        return opened != NONE && now() - opened <= WINDOW_MS && Settings.FEED_VIDEOS_ALONE.get();
    }

    /** Whether [tab], the class name of the main screen's tab, has posts in it. One that can't be read does. */
    static boolean feedTab(@Nullable String tab) {
        return tab == null || !(StartTabRoute.isReelsTab(tab) || FacebookTabs.NOTIFICATIONS_CLASS.equals(tab)
                || FacebookTabs.MENU_CLASS.equals(tab) || FacebookTabs.MARKETPLACE_CLASS.equals(tab));
    }

    /**
     * Notes [screen], just created over [from], when it's Facebook's link screen opened by a card on a
     * post: Facebook itself opened it, not another app, and not from the Video tab, notifications or
     * another tab without posts (#804).
     */
    private static void linkScreen(Activity screen, @Nullable Activity from) {
        if (!LINK_CARD_SCREEN.equals(screen.getClass().getName()) || !on() || from == null) return;
        Uri sender = screen.getReferrer();
        boolean inside = sender != null && screen.getPackageName().equals(sender.getHost());
        boolean feed = !FacebookTabs.MAIN_TAB_ACTIVITY.equals(from.getClass().getName())
                || feedTab(StartTabRoute.shownTab(from));
        LINK_CARD_AT.set(inside && feed ? now() : NONE);
    }

    /** Whether [player], a full-screen player screen just created, is a link card's video's. */
    private static boolean linkCardPlayer(Activity player) {
        Intent intent = player.getIntent();
        return linkCardLately() && on() && intent != null && WATCH_LINK.equals(intent.getAction());
    }

    /**
     * Keeps the screen in front up to date, and marks a full-screen player created soon after a feed
     * video opened as that video's, a link card's video on a post among them (#804). One created with
     * no feed video opening, the Watch page on its own screen among them, isn't.
     */
    static final class Screens implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityCreated(Activity activity, @Nullable Bundle state) {
            Activity from = front.get();
            inFront(activity);
            try {
                linkScreen(activity, from);
                if (!PLAYER_SCREENS.contains(activity.getClass().getName())) return;
                if (linkCardPlayer(activity)) {
                    opened(new Opening(true, true, now()));
                    Logger.printDebug(() -> "Feed videos on their own: a link card in the feed is opening its video's player");
                }
                if (feedOpenedLately()) feedPlayer = new WeakReference<>(activity);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "feed video screens", failure);
            }
        }

        @Override
        public void onActivityResumed(Activity activity) {
            inFront(activity);
        }

        @Override
        public void onActivityStarted(Activity activity) {
        }

        @Override
        public void onActivityPaused(Activity activity) {
        }

        @Override
        public void onActivityStopped(Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle state) {
        }

        @Override
        public void onActivityDestroyed(Activity activity) {
        }
    }

    /** Injection point, first thing in Facebook's Warion step, as a feed video opens its player. Never throws. */
    public static void feedVideoTapped() {
        FollowedReels.playerOpening();
        try {
            HookStatus.invoked(FAMILY);
            TapToPlay.feedVideoOpening();
            if (!on() || !Settings.FEED_VIDEOS_ALONE.get()) {
                feedOpened(false);
                return;
            }
            HookStatus.bound(FAMILY, "feed video tap");
            feedOpened(true);
            Logger.printDebug(() -> "Feed videos on their own: a feed video is opening its player");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "feed video tap", failure);
        }
    }

    /**
     * Injection point, in Facebook's reels viewer entry as it reads where the video opens from, before
     * the viewer's data source first asks. A feed reel goes this way on some accounts with no Warion
     * step (S25 2026-10-18), so a video opening from a feed surface counts as a feed video tap, and
     * with Open shared reels on their own so does one opening from a link or a chat (#421). One
     * opening from anywhere else is left to Facebook along with the viewer and player screen it
     * opens. Never throws.
     *
     * @param origin Facebook's player origin, "surface::subsurface" as text.
     */
    public static void reelsViewerOpening(@Nullable Object origin) {
        SavedChain.viewerOpening(origin == null ? null : origin.toString());
        FollowedReels.playerOpening();
        try {
            HookStatus.invoked(FAMILY);
            if (origin != null && fromFeed(origin.toString())) TapToPlay.feedVideoOpening();
            if (!on()) {
                feedOpened(false);
                return;
            }
            if (origin == null) return;
            HookStatus.bound(FAMILY, "reels viewer entry");
            String where = origin.toString();
            boolean card = linkCardLately() && LINK_CARD_SURFACES.contains(surface(where));
            boolean alone = card || aloneFrom(where);
            if (card) opened(new Opening(true, true, now()));
            else feedOpened(alone, !fromFeed(where));
            Logger.printDebug(() -> alone
                    ? "Feed videos on their own: the reels viewer opening from " + where + " shows that video alone"
                    : "Feed videos on their own: the reels viewer is opening from " + where + " and keeps Facebook's reels");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reels viewer entry", failure);
        }
    }

    /** Records a feed video opening now, or, for false, that what opened last wasn't one. */
    private static void feedOpened(boolean feed) {
        feedOpened(feed, false);
    }

    /** As {@link #feedOpened(boolean)}, with [shared] true for a reel a link or a chat opened. */
    private static void feedOpened(boolean feed, boolean shared) {
        opened(new Opening(feed && shared, false, feed ? now() : NONE));
    }

    /** Records [opening] as the last one, whose player the next to ask, or to open, is. */
    private static void opened(Opening opening) {
        LINK_CARD_AT.set(NONE);
        TAPPED_AT.set(opening.at);
        FEED_OPENED_AT.set(opening.at);
        lastOpening = opening;
    }

    /** The surface of [origin], a player origin as text: what comes before its "::". */
    private static String surface(String origin) {
        int cut = origin.indexOf("::");
        return cut < 0 ? origin : origin.substring(0, cut);
    }

    /** Whether [origin], a player origin as text, names a feed's surface. */
    public static boolean fromFeed(String origin) {
        return FEED_SURFACES.contains(surface(origin));
    }

    /**
     * Whether [origin] is a player in one of Facebook's viewers, whichever surface opened it, as in
     * "newsfeed::fb_shorts_viewer" or "profile::fb_shorts_profile_viewer" (#505). {@link #fromFeed}
     * reads only the surface, so it says yes to those.
     */
    static boolean inViewer(String origin) {
        return origin.contains("::") && origin.endsWith("_viewer");
    }

    /**
     * Injection point, as Facebook's video fragment reads whether it's a Warion viewer while it's
     * created. The viewer is kept until it closes with either switch off too, since Only reels from
     * accounts you follow asks {@link #viewerMayShow} whatever they say. Never throws.
     *
     * @param fragment the fragment being created.
     * @param inWarion whether it's a Warion viewer, as Facebook read it.
     */
    public static void warionOpening(@Nullable Object fragment, boolean inWarion) {
        try {
            HookStatus.invoked(FAMILY);
            if (!inWarion || fragment == null) return;
            boolean on = on();
            boolean fromFeed = on && feedOpenedLately();
            synchronized (FEEDS) {
                VIEWERS.add(new Viewer(fragment, fromFeed));
            }
            if (!on) return;
            HookStatus.bound(FAMILY, "warion viewer");
            Logger.printDebug(() -> fromFeed
                    ? "Feed videos on their own: a Warion viewer opened for a feed video"
                    : "Feed videos on their own: a Warion viewer opened, not for a feed video");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "warion viewer", failure);
        }
    }

    /** Injection point, first thing as Facebook's video fragment is destroyed. Never throws. */
    public static void warionClosed(@Nullable Object fragment) {
        try {
            if (fragment == null) return;
            synchronized (FEEDS) {
                for (Iterator<Viewer> each = VIEWERS.iterator(); each.hasNext(); ) {
                    Viewer viewer = each.next();
                    Object held = viewer.fragment.get();
                    if (held == null || held == fragment) {
                        viewer.closed = true;
                        each.remove();
                    }
                }
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "warion viewer", failure);
        }
    }

    /**
     * Injection point, first thing in a reels feed's fetch more. True answers Facebook's caller that
     * nothing was fetched. Never throws.
     *
     * @param feed the reels feed asking, Facebook's own object behind the fetch.
     */
    public static boolean holdsBack(@Nullable Object feed) {
        return alone(feed, "reels fetch more", "reels feed", true);
    }

    /**
     * Injection point, first thing in a reels data source's answer to whether it shows its seed video
     * alone. True answers yes. A data source {@link #seedOnly} holds for a tapped feed video gets the
     * yes from its second ask on. Its first comes from its own start as the viewer opens, where a no
     * starts loading the video: the yes there left the viewer black for a moment until the first page
     * brought the video in (#237, a group's reel and a home feed reel, 585 emulator 2026-10-30). The
     * asks after it get the yes, the one that would bring Facebook's "Up next" reel in among them.
     * A feed's ordinary video, not a reel, goes the same way: its first ask is what the yes held back
     * there too (584 emulator 2026-10-27, the viewer stood empty 1.4-2.3 s with the yes on every ask
     * against 0.1-0.7 s without). Never throws.
     *
     * @param source the data source asking.
     */
    public static boolean seedCheck(@Nullable Object source) {
        if (!seedOnly(source)) return false;
        try {
            boolean first = false;
            synchronized (FEEDS) {
                for (Feed seen : FEEDS) {
                    if (seen.feed.get() == source) {
                        first = !seen.asked;
                        seen.asked = true;
                        seen.passed = first;
                        break;
                    }
                }
            }
            if (!first) return true;
            Logger.printDebug(() -> "Feed videos on their own: a tapped feed video's reels data source keeps Facebook's answer on its first ask, so the video starts loading");
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "seed video only", failure);
            return false;
        }
    }

    /**
     * Whether a reels data source shows its seed video alone, which skips both the reels Facebook
     * would add after it and every later fetch more. True answers yes. A feed's ordinary video gets
     * it like a reel does: with Facebook's answer on every ask, a group's video post opened from the
     * home feed, and an anonymous member's in a group, still led to the next video a swipe away
     * (#237, 2026-11-02). Never throws.
     *
     * @param source the data source asking.
     */
    public static boolean seedOnly(@Nullable Object source) {
        return alone(source, "seed video only", "reels data source", false);
    }

    /**
     * Injection point, in the reels viewer's list as it reads whether more reels are coming, and
     * again as it reads whether to add its pagination page. Either puts a loading page after the last
     * reel. A viewer opened from a feed gets no more reels with the switch on, so that page would spin
     * for good after its video (S25 2026-10-18): the list is told no. So is a shared reel's viewer with
     * Open shared reels on their own, found by its origin or by {@link #sharedViewerList}.
     * When hiding photo posts, Search can run through its finite results in a few swipes. Leave
     * out its trailing spinner without stopping the next fetch or hiding a video that arrives.
     *
     * @param more   Facebook's answer.
     * @param params the viewer's params, or null.
     */
    public static boolean moreReelsComing(boolean more, @Nullable Object params) {
        try {
            HookStatus.invoked(FAMILY);
            if (!more || params == null) return more;
            boolean alone = on();
            boolean photos = ReelPhotos.switchedOn();
            if (!alone && !photos) return more;
            Function<Object, Object> forced = originForTests;
            Object origin = forced != null ? forced.apply(params) : viewerOrigin(params);
            if (origin == null) return more;
            HookStatus.bound(FAMILY, "reels loading page");
            String where = origin.toString();
            boolean search = photos && "search::fb_shorts_viewer".equals(where);
            if (!search && (!alone || !aloneFrom(where) && !sharedViewerList(where, params))) return more;
            if (loadingPageLogged.get() != params) {
                loadingPageLogged = new WeakReference<>(params);
                HookStatus.counted(FAMILY, NO_LOADING_PAGE);
                Logger.printDebug(() -> "Feed videos on their own: the reels viewer from " + where + " shows no loading page after its video");
            }
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reels loading page", failure);
            return more;
        }
    }

    /**
     * Whether [params], whose origin [where] names no surface, are a shared reel's viewer's list params
     * (#421). That viewer's entry reads the link's origin, but its list reads none (S22 2026-11-08:
     * "unknown::fb_shorts_viewer" at the entry, "unknown::unknown" on every list read after it), so it
     * kept Facebook's loading page after the reel, and with the viewer's fetch held that page never
     * filled. A shared opening takes one list: the first such list read within WINDOW_MS of it that
     * wasn't read before it, so a list already on screen, the Reels tab's say, is never taken. A taken
     * list stays taken, by identity, for as long as its viewer lives, since its fetch stays held after
     * another viewer opens over it and closes again. Every other list keeps Facebook's answer.
     *
     * <p>A link card's opening takes its list the same way for Open feed videos on their own, with no
     * surface or one of {@link #LINK_CARD_SURFACES} in its origin (#804).
     */
    private static boolean sharedViewerList(String where, Object params) {
        boolean plain = NO_ORIGIN.equals(where);
        if (!plain && !LINK_CARD_SURFACES.contains(surface(where))) return false;
        boolean shared = plain && Settings.SHARED_REELS_ALONE.get();
        boolean cards = Settings.FEED_VIDEOS_ALONE.get();
        if (!shared && !cards) return false;
        synchronized (SHARED_LISTS) {
            if (shared && holds(SHARED_LISTS, params) || cards && holds(CARD_LISTS, params)) return true;
            Opening opening = lastOpening;
            if ((opening.card ? cards : shared && opening.shared) && !opening.listTaken
                    && now() - opening.at <= WINDOW_MS && !holds(SEEN_LISTS, params)) {
                opening.listTaken = true;
                (opening.card ? CARD_LISTS : SHARED_LISTS).add(new WeakReference<>(params));
                return true;
            }
            if (!holds(SEEN_LISTS, params)) {
                SEEN_LISTS.add(new WeakReference<>(params));
                if (SEEN_LISTS.size() > SEEN_KEPT) SEEN_LISTS.remove(0);
            }
            return false;
        }
    }

    /** Whether [refs] hold [target] itself, dropping the references whose objects are gone. */
    private static boolean holds(List<WeakReference<Object>> refs, Object target) {
        boolean found = false;
        for (Iterator<WeakReference<Object>> it = refs.iterator(); it.hasNext(); ) {
            Object held = it.next().get();
            if (held == null) it.remove();
            else if (held == target) found = true;
        }
        return found;
    }

    /** The viewer whose loading page was last logged as left out, so a list drawn again isn't logged again. */
    private static volatile WeakReference<Object> loadingPageLogged = new WeakReference<>(null);

    /**
     * Filled in by the patch: the viewer params' PlayerOrigin, the field the reels viewer's entry reads.
     * Only the viewer's params may be passed. Unpatched there's none.
     */
    @Nullable
    public static Object viewerOrigin(Object params) {
        return null;
    }

    /** Stands in for {@link #viewerOrigin} when a test sets it. */
    @Nullable
    static volatile Function<Object, Object> originForTests;

    /**
     * Injection point, in the reels loader as it hands its viewer a page of reels, right after its
     * data source's seed check answered and before the loader goes by that answer. A shared reel's
     * viewer gets Facebook's answers while it loads its reel, and the page its fetch brings has the
     * linked reel first and Facebook's next reels after it (S22 2026-11-08: "Up next" under the reel,
     * and a swipe went on to it). So while that viewer's data source passes, its page keeps the first
     * reel only. A tapped feed video's data source passes once, on its first ask, and the page that
     * brings the video in can hold the next video after it too, a swipe away (#457, 586 with Open
     * feed videos on their own: now and then one more video, then nothing). That page keeps its first
     * video only as well, and so does the first page of a data source a shared reel's viewer starts
     * after its reel is on screen (#421, a reel opened from a chat inside Facebook: one more reel,
     * then nothing). A tapped feed video's pass can land on the loader's ask while its data source
     * already holds the video, though, and that page carries only the videos after it, so keeping
     * its first still let one more video in (#457 on 0.23.0, a home feed video). That page is
     * skipped whole, the way Facebook skips every page for a seed video alone, and the pass goes
     * back to the data source's own next ask. Every other page, and any page held back anyway, is
     * left as it is. Never throws.
     *
     * @param source the data source the loader just asked.
     * @param reels  the reels the loader is about to hand over, a list Facebook made for this page.
     * @return true to answer the loader's ask yes, so it hands the viewer no page.
     */
    public static boolean vending(@Nullable Object source, @Nullable Object reels) {
        try {
            HookStatus.invoked(FAMILY);
            if (source == null || !(reels instanceof List) || !on()) return false;
            Feed record = null;
            boolean passed = false;
            synchronized (FEEDS) {
                for (Feed seen : FEEDS) {
                    if (seen.feed.get() == source) {
                        if (seen.player) {
                            record = seen;
                            passed = seen.passed;
                        }
                        break;
                    }
                }
            }
            Opening from = record == null ? null : record.opening;
            // A data source the viewer starts after its shared reel is on screen gets its one first
            // ask too (#421, a chat's reel: a second data source 0.4 s after the reel showed), and
            // the page that ask lets through carries the next reel as well.
            if (from == null || (!passed && (!from.shared || from.reelShown))) return false;
            boolean shared = from.shared;
            HookStatus.bound(FAMILY, "reels page");
            List<?> page = (List<?>) reels;
            int size = page.size();
            int held = shared ? UNKNOWN : heldVideos(source);
            if (passed && held > 0) {
                synchronized (FEEDS) {
                    record.asked = false;
                    record.passed = false;
                }
                for (int left = 0; left < size; left++) HookStatus.counted(FAMILY, NEXT_LEFT_OUT);
                Logger.printDebug(() -> "Feed videos on their own: a page of " + size + " video(s) comes after the tapped feed video, already one of its data source's "
                        + held + ", so it's skipped like a seed video's, and the data source's next ask keeps Facebook's answer");
                return true;
            }
            String holding = held == UNKNOWN ? "" : " (its data source holds " + held + ")";
            if (size <= 1) {
                Logger.printDebug(() -> shared
                        ? "Shared reels on their own: a page of " + size + " reel(s) for the shared reel's viewer, nothing to leave out"
                        : "Feed videos on their own: a page of " + size + " video(s) brings the tapped feed video in" + holding + ", nothing to leave out");
                return false;
            }
            page.subList(1, size).clear();
            for (int left = 1; left < size; left++) HookStatus.counted(FAMILY, shared ? LEFT_OUT : NEXT_LEFT_OUT);
            Logger.printDebug(() -> shared
                    ? "Shared reels on their own: a page of " + size + " reels for the shared reel's viewer keeps its first, the linked reel"
                    : "Feed videos on their own: a page of " + size + " videos bringing the tapped feed video in" + holding + " keeps its first, that video");
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reels page", failure);
            return false;
        }
    }

    /** What {@link #heldVideos} answers for a data source whose videos it can't read. */
    private static final int UNKNOWN = -1;

    /** How many videos [source] holds already, through {@link #sourceVideos}, or UNKNOWN. */
    private static int heldVideos(Object source) {
        Function<Object, Object> forced = sourceVideosForTests;
        Object videos;
        try {
            videos = forced != null ? forced.apply(source) : sourceVideos(source);
        } catch (ClassCastException other) {
            // A data source of another kind than the one the vend reads its videos from.
            Logger.printDebug(() -> "Feed videos on their own: the loader's data source is a " + source.getClass().getName() + ", whose videos aren't read");
            return UNKNOWN;
        }
        return videos instanceof Collection ? ((Collection<?>) videos).size() : UNKNOWN;
    }

    /**
     * Filled in by the patch: the videos a reels data source holds, the list the loader's vend reads
     * from it. Only the data source the vend asks may be passed. Unpatched there's none.
     */
    @Nullable
    public static Object sourceVideos(Object source) {
        return null;
    }

    /** Stands in for {@link #sourceVideos} when a test sets it. */
    @Nullable
    static volatile Function<Object, Object> sourceVideosForTests;

    /**
     * Called as Facebook's Reels controller is handed the player of the reel taking the screen, or
     * none for a reel Facebook plays with a player of its own ({@link ReelBinding#bound}). The first
     * after a shared reel's opening is that reel: its viewer's asks are held from here on. A link
     * that loads its reel by itself goes the second way (S22 2026-11-08, a NASA reel: the controller
     * was handed no player 0.4 s in and never a player after, and the pages a second later held
     * only Facebook's next reels), so a hold that waited for a player never started. Never throws.
     */
    static void reelOnScreen() {
        try {
            Opening opening = lastOpening;
            if (!opening.shared || opening.reelShown) return;
            opening.reelShown = true;
            Logger.printDebug(() -> "Shared reels on their own: the shared reel is on screen, so nothing more comes after it");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel on screen", failure);
        }
    }

    /**
     * Whether [asker] is a tapped feed video's player, deciding on its first ask. A shared reel's
     * player gets Facebook's answers, [fetch] or seed check, until that reel is on screen: they're
     * what load the reel itself.
     */
    private static boolean alone(@Nullable Object asker, String road, String what, boolean fetch) {
        try {
            HookStatus.invoked(FAMILY);
            if (asker == null || !on()) return false;
            HookStatus.bound(FAMILY, road);
            boolean alone;
            boolean first;
            boolean opened = false;
            Viewer open = null;
            Viewer bound = null;
            Opening from;
            boolean passing;
            synchronized (FEEDS) {
                Feed record;
                Feed known = null;
                for (Iterator<Feed> each = FEEDS.iterator(); each.hasNext(); ) {
                    Feed seen = each.next();
                    Object held = seen.feed.get();
                    if (held == null) {
                        each.remove();
                    } else if (held == asker) {
                        // Held for a viewer that has closed: decided again, in case Facebook reuses it.
                        if (seen.viewer != null && seen.viewer.closed) each.remove();
                        else known = seen;
                    }
                }
                first = known == null;
                if (first) {
                    // The tap goes to one player only, even with a tap landing while this reads it.
                    long tapped = TAPPED_AT.get();
                    boolean fromTap = tapped != NONE && now() - tapped <= WINDOW_MS && TAPPED_AT.compareAndSet(tapped, NONE);
                    open = openViewer();
                    // A viewer no feed video opened, a link's or the Reels tab's, is left to Facebook.
                    bound = open != null && open.fromFeed ? open : null;
                    alone = fromTap || feedPlayerInFront() || bound != null;
                    from = alone ? lastOpening : null;
                    record = new Feed(asker, alone, alone ? bound : null, from);
                    FEEDS.add(record);
                    if (bound != null && !bound.counted) {
                        // A viewer's feed and data source both ask; it's one video opened.
                        bound.counted = true;
                        opened = true;
                    } else if (bound == null && alone) {
                        opened = true;
                    }
                } else {
                    record = known;
                    alone = known.player;
                    from = known.opening;
                }
                passing = alone && from != null && from.shared && !from.reelShown;
                // Its seed check's one ask with Facebook's answer is spent on the asks let through.
                if (passing && !fetch) record.asked = true;
            }
            if (first) {
                if (opened) HookStatus.counted(FAMILY, OPENED);
                String id = asker.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(asker));
                Activity screen = front.get();
                String where = (screen == null ? "no screen" : screen.getClass().getName())
                        + (bound != null ? ", Warion viewer open" : open != null ? ", a Warion viewer not from a feed open" : "");
                boolean player = alone;
                Logger.printDebug(() -> player
                        ? "Feed videos on their own: " + what + " " + id + " is a tapped feed video's player (" + where + "), nothing comes after the video"
                        : "Feed videos on their own: " + what + " " + id + " asked from " + where + " and keeps Facebook's answer");
            }
            if (passing) {
                if (!from.passLogged) {
                    from.passLogged = true;
                    Logger.printDebug(() -> "Shared reels on their own: " + what + " keeps Facebook's answers until the shared reel is on screen, so the reel itself loads");
                }
                return false;
            }
            if (alone) HookStatus.counted(FAMILY, HELD_BACK);
            return alone;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, road, failure);
            return false;
        }
    }

    /** The newest Warion viewer still open, or null. Called holding FEEDS. */
    @Nullable
    private static Viewer openViewer() {
        for (int at = VIEWERS.size() - 1; at >= 0; at--) {
            Viewer viewer = VIEWERS.get(at);
            if (!viewer.closed && viewer.fragment.get() != null) return viewer;
        }
        return null;
    }

    private static long now() {
        LongSupplier clock = clockForTests;
        return clock != null ? clock.getAsLong() : SystemClock.uptimeMillis();
    }

    /** Forgets every feed, viewer, player screen, any pending tap and the stand-in clock. Tests only. */
    static void forgetForTests() {
        synchronized (FEEDS) {
            FEEDS.clear();
            VIEWERS.clear();
        }
        TAPPED_AT.set(NONE);
        FEED_OPENED_AT.set(NONE);
        LINK_CARD_AT.set(NONE);
        lastOpening = new Opening(false, false, NONE);
        synchronized (SHARED_LISTS) {
            SHARED_LISTS.clear();
            CARD_LISTS.clear();
            SEEN_LISTS.clear();
        }
        feedPlayer = new WeakReference<>(null);
        clockForTests = null;
        loadingPageLogged = new WeakReference<>(null);
        originForTests = null;
        sourceVideosForTests = null;
        inFront(null);
    }
}
