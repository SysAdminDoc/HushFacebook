/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.Setting;

/**
 * Whether the tab bar at the bottom slides away while the feed scrolls down. Facebook has this
 * built in: as its main screen starts, it adds the bottom bar to the views that scroll away with
 * the feed, the way the top bar does, when one check answers yes. That check passes only with
 * scroll-away running on the phone and the bar at the bottom, and then asks two server settings
 * that turn the experiment on for some accounts. The hook sits between those two parts. Its yes
 * stands in for the server settings, and Facebook's own code then slides the bar out scrolling
 * down, brings it back scrolling up or at the top, and keeps the feed clear of it. The feed's
 * floating button, the mini player and the screens that make room for the bar ask the same check,
 * so they move with it. A kept bar answers no there instead, so it stays put on the accounts the
 * server settings give the experiment to.
 *
 * <p>Off, paused, before the settings are ready, or when anything here fails, the answer is no and
 * Facebook asks its server settings as before. With the bar at the top the hook isn't reached. The
 * bar's entry is made as the main screen starts, so a change shows after a restart.
 *
 * <p>The top bar is a scroll-away entry of its own, added whatever the server settings say. Each
 * move of an entry asks {@link #topBarOffset}, which keeps a kept top bar where it rests, and
 * {@link #topBarFade}, which keeps it from fading out as it would have gone. Its entry keeps its
 * place in Facebook's insets, so the feed still starts below it. With See-through bars on, the top
 * bar slides away without fading, kept or not: at the top of the feed only the list's empty padding
 * is under it, so Facebook's fade let the page's darker background through as a strip while the
 * bar slid up (#588).
 *
 * <p>A kept bar with See-through bars on is kept another way (#250). Answering the check no has
 * Facebook pad the pages up to the bar, so nothing is drawn under it and the see-through showed
 * black. With both on the check is answered yes instead, so Facebook builds its scroll-away layout,
 * the one that runs the pages under the bar, and the bar's own entry is then held where it rests
 * the way a kept top bar is. Off the feed it goes with Facebook's own hide, like the top bar.
 * That layout is built as the main screen starts, so on a kept bar a See-through bars change waits
 * for a restart, and {@link #seeThroughRestartOwed} tells the settings page to say so.
 */
public final class TabBarScrollAway {
    /** Counted under the patch's name each time the check is answered yes. */
    static final String SLIDES_AWAY = "Tab bar set to slide away";
    /** Counted under the patch's name each time the check is answered no for a kept bar. */
    static final String STAYS_PUT = "Tab bar kept on screen";
    /** Counted under the patch's name each time a kept top bar is held where it rests. */
    static final String TOP_BAR_HELD = "Top bar held on screen";
    /** Counted each time a kept top bar is kept from fading as Facebook moves it. */
    static final String TOP_BAR_UNFADED = "Top bar kept from fading";
    /** Counted each time a see-through top bar is kept from fading as Facebook slides it away (#588). */
    static final String SEE_THROUGH_UNFADED = "See-through top bar kept from fading";
    /** Counted each time a kept bar's pages are padded past the navigation bar under it. */
    static final String PAGES_CLEARED = "Pages kept clear of the kept tab bar";
    /** Counted each time a kept top bar lets a move through because Facebook left the bars' surface. */
    static final String TOP_BAR_LET_GO = "Top bar let go off the feed";
    /** Counted each time the check is answered yes for a kept see-through bar, so its pages run under it. */
    static final String PAGES_RUN_UNDER = "Tab bar kept with its pages under it";
    /** Counted each time a kept see-through bar's entry is held where it rests inside Facebook's scroll-away. */
    static final String BAR_HELD = "Tab bar held on screen";
    /** Counted each time a kept see-through bar lets a move through because Facebook left the bars' surface. */
    static final String BAR_LET_GO = "Tab bar let go off the feed";

    /** The name Facebook's main screen gives the top bar's scroll-away entry. */
    static final String APP_HEADER = "app_header_container";
    /** The entry's name when the tabs sit at the top, under the top bar, and move with it. */
    static final String TITLE_AND_TABS = "title_bar_tab_bar_container";
    /** The name Facebook's main screen gives the bottom bar's scroll-away entry. */
    static final String BOTTOM_TABS = "bottom_tabs_container";

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    /**
     * Whether the main screen has left the surface the bars belong on. Facebook turns scroll-away
     * off as it opens the Reels tab, another tab that isn't Home or a full-screen page and hides the
     * bars itself, then back on as it returns to the feed. Between the two, a kept top bar lets
     * Facebook's moves through, so it goes with the feed instead of sitting over a reel (issue #159).
     */
    private static volatile boolean offTheFeed;

    /** The main screen, for the tab it shows. */
    static volatile WeakReference<Activity> mainScreen = new WeakReference<>(null);

    /**
     * Whether the bar was kept, and whether it was see-through, as Facebook's check first ran in
     * this process: the layout the bar was built with, whatever the settings say now. Null until
     * the check runs.
     */
    @Nullable
    private static volatile Boolean builtKept;
    @Nullable
    private static volatile Boolean builtSeeThrough;

    private TabBarScrollAway() {
    }

    /** The first run of Facebook's check builds the bar's layout: remembered, so a later change can be compared with it. */
    private static void noteBuilt() {
        if (builtKept != null) return;
        builtSeeThrough = Settings.TRANSLUCENT_BARS.get();
        builtKept = !Settings.TAB_BAR_SCROLL_AWAY.get() && Settings.KEEP_TAB_BAR.get();
    }

    /**
     * Whether a See-through bars change waits for a restart: the bar was built kept and is still
     * kept, and the see-through switch differs from the one it was built with. A bar that isn't
     * kept, or one not built yet, shows the change right away, and a kept bar's own switches say
     * their restart themselves. Never throws.
     */
    public static boolean seeThroughRestartOwed() {
        try {
            Boolean kept = builtKept;
            Boolean seeThrough = builtSeeThrough;
            if (kept == null || seeThrough == null || !kept || !Utils.settingsReady()) return false;
            if (Settings.TAB_BAR_SCROLL_AWAY.get() || !Settings.KEEP_TAB_BAR.get()) return false;
            boolean seeThroughNow = Settings.TRANSLUCENT_BARS.get();
            return seeThrough != seeThroughNow;
        } catch (Throwable failure) {
            Logger.printException(() -> "Could not tell whether See-through bars waits for a restart", failure);
            return false;
        }
    }

    /** Forgets the layout the bar was built with, for a test that builds it again. */
    public static void forgetBuilt() {
        builtKept = null;
        builtSeeThrough = null;
        slidOnOurSwitch = false;
        tabsInTopEntry = false;
        forgetTabBar();
        droppedTop = 0;
        loggedUnder = false;
        reelsList = new WeakReference<>(null);
        reelsTabList = new WeakReference<>(null);
        listIdForTests = 0;
        restingRow = 0;
        windowRows.clear();
    }

    /**
     * Whether the top bar's scroll-away entry carries the tabs as well, which is how Facebook lays
     * the bars out with the tab bar at the top. That covers a bar Facebook put there itself, on the
     * accounts its server setting gives a top bar, as well as one Put the tab bar at the top moved
     * (#390). Read from the entries Facebook moves, so false until one has moved. Some accounts get
     * that entry with the tabs along the bottom (#594, #665), so {@link #tabsOnTop} only falls back
     * on it before the tab bar is laid out.
     */
    private static volatile boolean tabsInTopEntry;

    /** Notes which top bar entry Facebook moves: the one holding the tabs, or the title bar alone. */
    private static void noteTopEntry(@Nullable String entry) {
        boolean was = tabsInTopEntry;
        if (TITLE_AND_TABS.equals(entry)) tabsInTopEntry = true;
        else if (APP_HEADER.equals(entry)) tabsInTopEntry = false;
        else return;
        // A reel page sized for tabs on top ran past a list with the tabs at the bottom on the S22
        // (#594), so each change of mind is in the log with the entry behind it.
        if (was != tabsInTopEntry) {
            boolean onTop = tabsOnTop();
            boolean fromBar = tabBarSeenOnTop != null;
            Logger.printDebug(() -> "Tab bar: Facebook moves " + entry + ", and the tabs are read as "
                    + (onTop ? "in the top bar" : "not in the top bar")
                    + (fromBar ? ", from where the tab bar is laid out" : ", from the entry's name"));
        }
    }

    /** A new main screen, as it's created. */
    static void mainScreenCreated(Activity screen) {
        if (mainScreen.get() != screen) sectionWatch = null;
        mainScreen = new WeakReference<>(screen);
        frontScreen = new WeakReference<>(screen);
        forgetTabBar();
        ReelsStatusBar.mainScreenCreated(screen);
        if (screen != null) watchScreens(screen.getApplication());
    }

    /** The Facebook screen last made or brought back, held weakly: the one in front. */
    private static volatile WeakReference<Activity> frontScreen = new WeakReference<>(null);

    /** The application the screen watch went on, so a second main screen adds none. */
    private static volatile WeakReference<Application> watching = new WeakReference<>(null);

    private static synchronized void watchScreens(@Nullable Application application) {
        if (application == null || watching.get() == application) return;
        application.registerActivityLifecycleCallbacks(new FrontScreen());
        watching = new WeakReference<>(application);
    }

    /** Notes the screen in front as each one is made or comes back. */
    private static final class FrontScreen implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(Activity activity, @Nullable Bundle state) { frontScreen = new WeakReference<>(activity); }
        @Override public void onActivityStarted(Activity activity) { }
        @Override public void onActivityResumed(Activity activity) { frontScreen = new WeakReference<>(activity); }
        @Override public void onActivityPaused(Activity activity) { }
        @Override public void onActivityStopped(Activity activity) { }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        @Override public void onActivityDestroyed(Activity activity) { }
    }

    /**
     * Whether another of Facebook's screens covers the main one, such as a saved video opened from
     * the Reels tab's library. Its reels come from the same code as the Reels tab's, in a screen of
     * its own with no tab or top bars, while the main screen behind it still shows the Reels tab.
     */
    private static boolean behindAnotherScreen() {
        Activity main = mainScreen.get();
        Activity front = frontScreen.get();
        return main != null && front != null && front != main && !front.isFinishing() && !front.isDestroyed();
    }

    /** The screen the Reels list being made on this thread belongs to, from its start to its row's height. */
    private static final ThreadLocal<WeakReference<Activity>> listScreen = new ThreadLocal<>();

    /**
     * The hook at the start of the Reels list's maker, with the context it makes the list for. Facebook
     * makes the Reels tab's list again while another screen covers the main one, as it does a while
     * after a Page's link opens, and the screen in front alone made that list's rows look like the
     * other screen's (#575, #715). Never throws.
     */
    public static void reelListFor(@Nullable Context context) {
        try {
            Activity screen = activityOf(context);
            if (screen != null) listScreen.set(new WeakReference<>(screen));
            else listScreen.remove();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Reels row under the top bar", failure);
        }
    }

    /** The screen [context] is or wraps, or null. */
    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        Context at = context;
        while (at instanceof ContextWrapper && !(at instanceof Activity)) at = ((ContextWrapper) at).getBaseContext();
        return at instanceof Activity ? (Activity) at : null;
    }

    /** The screen the Reels list being made on this thread is for, or null when it isn't known. */
    @Nullable
    private static Activity listMadeFor() {
        WeakReference<Activity> made = listScreen.get();
        return made == null ? null : made.get();
    }

    /** Whether the Reels list being made on this thread is known to be the main screen's own. */
    private static boolean madeForMainScreen() {
        Activity screen = listMadeFor();
        return screen != null && screen == mainScreen.get();
    }

    /**
     * The hook at the start of Facebook's deactivate of scroll-away: the main screen is leaving the
     * bars' surface and is about to hide them. Never throws.
     */
    public static void topBarsLetGo() {
        offTheFeed = true;
    }

    /** The hook at the start of Facebook's reactivate of scroll-away: the main screen is back on the feed. */
    public static void topBarsTakenBack() {
        offTheFeed = false;
    }

    /** Counted each time the top padding under the top bars is dropped so the reel fills the screen. */
    static final String REEL_UNDER_BAR = "Reel run under the top bars";
    /** Counted each time the pages' top padding loses the room of the top bar Hide the top bar took away (#781). */
    static final String PAGES_UP = "Pages moved up into the hidden top bar's room";

    /**
     * The hook at the return of each method that answers how far down Facebook pads a page's
     * content for the top bars (#264). With the tab bar at the top, the Reels tab started its reel
     * below the bar and the video's letterbox read as a black strip. While the main screen shows the
     * Reels tab the answer is 0, so the reel fills the screen behind the bar. Off the feed alone
     * isn't enough, since Facebook turns scroll-away off on Notifications, Groups and Feeds too, and
     * those need the padding or the bar covers their first rows (#328). With Reels first on the bar,
     * Facebook treats it as its feed and leaves scroll-away on there, so the title bar slides off as
     * the reels move and a pad by its height left a black band over every reel after the first
     * (#390). That happens wherever the tab bar sits, since only the title bar slides there, so the
     * answer is 0 for it whatever the bar's position, unless Keep the top bar on screen holds the
     * bar. Reels further along a bar that isn't at the top keeps Facebook's number: Facebook hides
     * the title bar there itself. A bar Facebook put at the top on its own counts as at the top, so
     * Reels further along it runs under it too instead of leaving a black band where the title bar
     * was (#390). With Hide the top bar on, the room of the bar it took away comes off first, on every
     * tab (#781). Anywhere else, paused, before the settings are ready or on a failure, it's
     * Facebook's own number.
     */
    public static int pagesTop(int padding) {
        try {
            if (padding == 0) return padding;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || Setting.isPaused()) return padding;
            int left = TopBarButtons.pagesTopWithoutBar(padding, tabsOnTop());
            if (left != padding) {
                HookStatus.bound(FAMILY, "pages under the hidden top bar");
                HookStatus.counted(FAMILY, PAGES_UP);
                if (left == 0) return 0;
                padding = left;
            }
            if (!reelUnderBars(tabsOnTop())) {
                loggedUnder = false;
                return padding;
            }
            if (padding > droppedTop) droppedTop = padding;
            HookStatus.bound(FAMILY, "reel under the top bar");
            HookStatus.counted(FAMILY, REEL_UNDER_BAR);
            if (!loggedUnder) {
                loggedUnder = true;
                Logger.printDebug(() -> "Top bars: the reel runs under them");
            }
            return 0;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel under the top bar", failure);
            return padding;
        }
    }

    /** The largest top padding {@link #pagesTop} has dropped, which Facebook took off each Reels row. */
    private static volatile int droppedTop;

    /**
     * Whether {@link #pagesTop} has logged the reel running under the bars since it last kept
     * Facebook's padding. Facebook asks on every layout pass, so it's logged once per stretch.
     */
    private static volatile boolean loggedUnder;

    /** Counted each time a Reels row gets back the top padding the reel runs under. */
    static final String REEL_ROW_FILLED = "Reels row made the page's height";

    /** Counted each time a Reels row worked out for the screen held the other way is fitted to the window (#531). */
    static final String REEL_ROW_TURNED = "Reels row fitted to the turned screen";

    /** Counted each time a Reels row made while a full-screen video holds the screen on its side keeps its upright height (#621). */
    static final String REEL_ROW_KEPT = "Reels row kept upright through a full-screen video";

    /** Counted each time the Reels tab's list, laid out at Facebook's row, replaces a taller one kept for that row (#620). */
    static final String REEL_ROW_REFIT = "Reels row kept to the Reels tab's list";

    /**
     * The hook on the height Facebook gives each row of the Reels tab, as it makes the tab's list
     * (#466). Facebook sizes a row to the room left below the top bars, so a reel that {@link
     * #pagesTop} runs under them ended that much short of the page's bottom, and the next reel
     * showed in the gap. Facebook works the height out once per list and hands every row that, and
     * it makes the list ahead, often while Home shows and before the Reels page is laid out, then
     * keeps the rows it made then. The same short row shows with the tabs at the bottom, where Hide
     * the status bar and see-through bars let the list run taller than the room Facebook counted
     * (#494). Each row is a whole page of that list, so the row gets, in order: the Reels list's own
     * height ({@link #reelsListHeight}) once it's laid out taller
     * than the row, as Facebook itself reads it, wherever the bars sit; the height last seen that
     * way for a row of this height under the same bar switches, kept across starts for the rows
     * made before the list is laid out; with none kept for the switches of the moment, the window's
     * height where the laid out list will fill it ({@link #pageFillsWindow}, #503), and otherwise at
     * least the list that's coming, from the status bar down to the navigation bar ({@link
     * #listToCome}, #642); where the Reels tab runs its reel
     * under the bars once it shows, with the tabs at the top, the padding Facebook handed the list
     * for the tab bar ({@link #tabPadding}), or on the Reels tab, the padding {@link #pagesTop}
     * dropped. Anywhere else, in a picture in picture window, for a screen over the main one such as
     * a saved video opened from the Reels tab's library ({@link #behindAnotherScreen}, unless the
     * list is known to be the main screen's own, {@link #reelListFor}), paused,
     * before the settings are ready or on a failure, it's Facebook's own height, but for a screen
     * over the main one whose list runs down to three-button navigation ({@link #aboveButtons}).
     *
     * <p>A tablet or an unfolded phone that turns Facebook (#531) keeps the list and the height
     * Facebook worked out for it, so a row made after the turn is the list's height whenever the
     * height Facebook hands it is taller than the window, as one worked out upright is in a window
     * turned on its side, and a short one gets the list's height as above. Made ahead on its side
     * before the list is laid out, such a row gets the list height last seen on its side, or the
     * window's (#680). The heights seen are kept
     * for each way up, so the rows made ahead at the next start fit whichever way it's held. Pages
     * made before a turn keep their height: 588 hands every row the height from its list section
     * (a Litho prop), so a page's layout params don't carry it and resizing them changes nothing
     * (S22 as a tablet, 2026-11-22); the rows made after the turn fit.
     *
     * <p>A full-screen video turns a phone's main screen on its side and back, and Facebook makes
     * Reels rows while it's on its side that it keeps once it's upright again. Fitted to the turned
     * window, they came back 1080 tall in a page of 2316, so the next reel showed below the one on
     * screen until a swipe (S22, 588, #621). Rows made while the screen asks for its side get the
     * row the screen last got upright instead.
     *
     * @param height the row height Facebook worked out.
     * @param maker  the list's maker, which holds the tab bar padding.
     */
    public static int reelRow(int height, @Nullable Object maker) {
        try {
            if (height <= 0) return height;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || Setting.isPaused()) return height;
            return rowFor(height, maker == null ? 0 : tabPadding(maker), reelsListHeight(), windowHeight());
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Reels row under the top bar", failure);
            return height;
        } finally {
            listScreen.remove();
        }
    }

    /** {@link #rowFor(int, int, int, int)} with the window's height unknown. */
    static int rowFor(int height, int tabPad, int list) {
        return rowFor(height, tabPad, list, 0);
    }

    /**
     * {@link #reelRow} once the settings are ready and Hushfacebook isn't paused, with the Reels
     * list's height inside its padding, or 0 when it isn't laid out, and the main screen's window
     * height, or 0 when it isn't known.
     */
    static int rowFor(int height, int tabPad, int list, int window) {
        if (inWindow()) {
            noteWindowRow(height);
            Logger.printDebug(() -> "Top bars: a Reels row of " + height
                    + " in a picture in picture window, left as Facebook made it");
            return height;
        }
        if (behindAnotherScreen() && !madeForMainScreen()) {
            Activity viewer = listMadeFor();
            if (viewer == null) viewer = frontScreen.get();
            int kept = rowUnderPlayer(viewer, height);
            if (kept > 0) return kept;
            int turned = viewerRow(viewer, reelsListIn(viewer), height);
            if (turned != height) return shownRow(viewer, aboveButtons(turned));
            int fit = shownRow(viewer, aboveButtons(height));
            if (fit > height) {
                Logger.printDebug(() -> "Top bars: a Reels row of " + height
                        + " for a screen over the main one, made " + fit + ", its list's height above the navigation buttons");
                HookStatus.bound(FAMILY, "Reels row under the top bar");
                HookStatus.counted(FAMILY, REEL_ROW_ABOVE_BUTTONS);
                return fit;
            }
            Logger.printDebug(() -> "Top bars: a Reels row of " + height
                    + " for a screen over the main one, left as Facebook made it");
            return height;
        }
        boolean shown = onReelsTab();
        View overTab = shown ? null : reelsOpenedOverTab();
        if (overTab != null) {
            Activity screen = mainScreen.get();
            int kept = rowUnderPlayer(screen, height);
            if (kept > 0) return kept;
            int fit = shownRow(screen, viewerRow(screen, overTab, height));
            if (fit != height) return fit;
            Logger.printDebug(() -> "Top bars: a Reels row of " + height
                    + " for reels opened from a post over another tab, left as Facebook made it");
            return height;
        }
        boolean covered = underPlayer(mainScreen.get());
        boolean turned = covered || turnedForFullScreen();
        int resting = restingRow;
        if (turned && resting > 0) {
            Logger.printDebug(() -> "Top bars: a Reels row of " + height
                    + (covered ? " made under Facebook's sideways player, made " + resting + " as before it"
                    : " made while a full-screen video holds the screen on its side, made " + resting + " as upright"));
            HookStatus.bound(FAMILY, "Reels row under the top bar");
            HookStatus.counted(FAMILY, REEL_ROW_KEPT);
            return resting;
        }
        int row = sized(height, tabPad, list, window, shown);
        if (!turned) restingRow = row;
        return row;
    }

    /**
     * The Reels row the screen held the way it rests last got, upright on a phone, or 0 before one
     * was made. A full-screen video turns the main screen on its side and back, and Facebook keeps
     * the rows it made in between, so those get this one (#621).
     */
    private static volatile int restingRow;

    /** Filled by the patch: whether Facebook's full-screen player shows in the screen [context] belongs to. */
    public static boolean fullScreenPlayerShows(Context context) {
        return false;
    }

    static java.util.function.Predicate<Context> fullScreenPlayer = TabBarScrollAway::fullScreenPlayerShows;

    /**
     * Whether Facebook's own player covers the reels in [screen], a tablet. Turned on its side in the
     * Reels tab or in a viewer, Facebook 591 opens the reel in its sideways player, and the list waits
     * under it in its turned size. Rows fitted to that list stayed that short once the tablet was
     * upright again, so the next reel's top showed under the reel until a swipe (#531, S22 as a tablet:
     * pages of 1458 in a list of 2147). Nobody sees the rows under the player, so they stay as they were.
     */
    private static boolean underPlayer(@Nullable Activity screen) {
        try {
            return screen != null && tablet(screen) && fullScreenPlayer.test(screen);
        } catch (RuntimeException midChange) {
            return false;
        }
    }

    /** The row last made for the reels in each screen that shows them over a tab, its player aside. */
    private static final Map<Activity, Integer> shownRows = Collections.synchronizedMap(new WeakHashMap<>());

    private static int shownRow(@Nullable Activity screen, int row) {
        if (screen != null && row > 0 && !underPlayer(screen)) shownRows.put(screen, row);
        return row;
    }

    /** The row [screen]'s reels had before Facebook's player covered them, or 0 with no player over them or none seen. */
    private static int rowUnderPlayer(@Nullable Activity screen, int height) {
        Integer before = underPlayer(screen) ? shownRows.get(screen) : null;
        if (before == null) return 0;
        Logger.printDebug(() -> "Top bars: a Reels row of " + height + " for reels opened over a tab, made under Facebook's sideways player, made "
                + before + " as before it");
        HookStatus.bound(FAMILY, "Reels row under the top bar");
        HookStatus.counted(FAMILY, REEL_ROW_KEPT);
        return before;
    }

    /**
     * Row heights Facebook built while the main screen sat in a picture-in-picture window (#750, #758).
     * Keeping Facebook's height inside the window preserves playback on unlock (#495); once the window
     * expands back to full screen, any row built at one of these heights rebinds to the full-screen list.
     * Someone can pinch the window to a new size any number of times, so the cap is well past that.
     */
    private static final Set<Integer> windowRows = Collections.synchronizedSet(new HashSet<>());

    private static void noteWindowRow(int height) {
        if (height > 0 && windowRows.size() < 512) windowRows.add(height);
    }

    /** Called by the Reels root even when its children are prepared off the UI thread. */
    public static void bindReelSection(Object context, int height) {
        try {
            Activity screen = mainScreen.get();
            if (context == null || height <= 0 || screen == null || !Utils.settingsReady() || Setting.isPaused()) return;
            Activity viewer = activityOf(sectionScreen.apply(context));
            if (viewer != null && viewer != screen) {
                bindViewerSection(viewer, context, height);
                return;
            }
            boolean tablet = tablet(screen);
            boolean windowed = inWindow();
            if (windowed) noteWindowRow(height);
            if (!tablet && !windowed && !windowRows.contains(height) && sectionWatch == null) return;
            ReelSection section = ReelSection.of(context, height);
            if (section == null) return;
            screen.runOnUiThread(() -> {
                if (screen != mainScreen.get() || screen.isDestroyed() || screen.isFinishing()) return;
                View decor = screen.getWindow().peekDecorView();
                if (decor == null) return;
                if (sectionWatch == null) {
                    sectionWatch = new ReelLayout(null);
                    decor.getViewTreeObserver().addOnGlobalLayoutListener(sectionWatch);
                }
                sectionWatch.bind(section);
            });
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Reels row under the top bar", failure);
        }
    }

    /**
     * {@link #bindReelSection} for reels opened in a screen of their own, which a tablet can turn
     * too (#531). Such a screen has its own watch, so the Reels tab's keeps the tab's section.
     */
    private static void bindViewerSection(Activity viewer, Object context, int height) {
        if (!tablet(viewer)) return;
        ReelSection section = ReelSection.of(context, height);
        if (section == null) return;
        viewer.runOnUiThread(() -> {
            try {
                if (viewer.isDestroyed() || viewer.isFinishing()) return;
                View decor = viewer.getWindow().peekDecorView();
                if (decor == null) return;
                ReelLayout watch = viewerWatches.get(viewer);
                if (watch == null) {
                    watch = new ReelLayout(viewer);
                    viewerWatches.put(viewer, watch);
                    decor.getViewTreeObserver().addOnGlobalLayoutListener(watch);
                }
                watch.bind(section);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "Reels row under the top bar", failure);
            }
        });
    }

    /** Filled by the patch with the Android context of a Reels section's own, or null. */
    @Nullable
    public static Context sectionContext(Object context) {
        return null;
    }

    static java.util.function.Function<Object, Context> sectionScreen = TabBarScrollAway::sectionContext;

    /** Filled by the patch with the tree a Reels section was built in and its root's key there, or null. */
    @Nullable
    public static Object[] sectionHome(Object context) {
        return null;
    }

    static java.util.function.Function<Object, Object[]> sectionTree = TabBarScrollAway::sectionHome;

    /** Filled by the patch with the list on screen a section tree fills, or null while it fills none. */
    @Nullable
    public static View sectionList(Object tree) {
        return null;
    }

    static java.util.function.Function<Object, View> filledList = TabBarScrollAway::sectionList;

    /** Filled by the patch with Facebook's async state update for the root [key] of a Reels section [tree]. */
    public static boolean requestReelResize(Object tree, String key, int newHeight) {
        return false;
    }

    interface ResizeRequest {
        boolean send(Object tree, String key, int newHeight);
    }

    static ResizeRequest resizeRequest = TabBarScrollAway::requestReelResize;

    /**
     * One of Facebook's Reels lists on a screen, by its section tree, which lives as long as the list
     * does. Each build gets a context of its own, and Facebook can drop that one right after.
     */
    private static final class ReelSection {
        private final WeakReference<Object> context;
        private final WeakReference<Object> tree;
        private final String key;
        /** The height its rows were last built at, and the one asked for since, or 0. */
        final int height;
        int requested;
        int generation;

        private ReelSection(Object context, Object tree, String key, int height) {
            this.context = new WeakReference<>(context);
            this.tree = new WeakReference<>(tree);
            this.key = key;
            this.height = height;
        }

        @Nullable
        static ReelSection of(Object context, int height) {
            Object[] home = sectionTree.apply(context);
            return home == null ? null : new ReelSection(context, home[0], (String) home[1], height);
        }

        boolean gone() {
            return tree.get() == null;
        }

        boolean sameTree(ReelSection other) {
            return tree.get() == other.tree.get();
        }

        /** Whether [other] is this very build, told of again. */
        boolean sameBuild(ReelSection other) {
            Object built = context.get();
            return built != null && built == other.context.get() && height == other.height;
        }

        @Nullable
        View list() {
            Object held = tree.get();
            return held == null ? null : filledList.apply(held);
        }

        boolean ask(int fit) {
            Object held = tree.get();
            return held != null && resizeRequest.send(held, key, fit);
        }
    }

    private static ReelLayout sectionWatch;
    /** The watches on screens over the main one, touched on the main thread only. */
    private static final Map<Activity, ReelLayout> viewerWatches = new WeakHashMap<>();

    /** The list can arrive after its rows or be replaced on rotation. Observe the window it's in. */
    private static final class ReelLayout implements android.view.ViewTreeObserver.OnGlobalLayoutListener {
        /** The screen over the main one this watches, or null for the main screen. */
        @Nullable final WeakReference<Activity> viewer;
        /**
         * The Reels lists built for this screen, the last one built at the end. A tablet on its side
         * has two: Facebook's sideways player fills a list of its own with the same root. Turned with
         * the comments open, that one came last, and it got the height meant for the list on screen once
         * the player was closed, so the reel there kept its upright page (#531, S22 as a tablet).
         */
        final List<ReelSection> sections = new ArrayList<>();

        ReelLayout(@Nullable Activity viewer) {
            this.viewer = viewer == null ? null : new WeakReference<>(viewer);
        }

        void bind(ReelSection section) {
            ReelSection before = null;
            for (ReelSection known : sections) {
                if (known.sameTree(section)) before = known;
            }
            // The last layout can arrive before the section, including during a rebind.
            if (before == null || !before.sameBuild(section)) {
                sections.remove(before);
                sections.add(section);
            }
            sections.removeIf(ReelSection::gone);
            onGlobalLayout();
        }

        /** The section that fills [list], or the last one built that fills no list this can tell. */
        @Nullable
        private ReelSection sectionIn(View list) {
            ReelSection last = null;
            for (ReelSection section : sections) {
                if (section.gone()) continue;
                View filled = section.list();
                if (filled == list) return section;
                if (filled == null) last = section;
            }
            return last;
        }

        @Override
        public void onGlobalLayout() {
            measure(true);
        }

        private boolean current() {
            if (viewer == null) return this == sectionWatch;
            Activity screen = viewer.get();
            return screen != null && !screen.isFinishing() && viewerWatches.get(screen) == this;
        }

        /** The list on screen whose rows this keeps at its height, or null. */
        @Nullable
        private View list() {
            if (viewer != null) return reelsListIn(viewer.get());
            if (behindAnotherScreen()) return null;
            View list = reelsListShown();
            if (list != null && onReelsTabScreen(list)) return list;
            Activity screen = mainScreen.get();
            return screen == null || !tablet(screen) || onReelsTab() ? null : reelsOpenedOverTab();
        }

        /** The height [list]'s rows should have now, or 0 to leave them. */
        private int fit(View list) {
            if (viewer != null) {
                int fit = viewerFit(viewer.get(), list);
                return fit > 0 ? aboveButtons(fit) : 0;
            }
            return onReelsTabScreen(list) ? reelsListHeight() : viewerFit(mainScreen.get(), list);
        }

        private void measure(boolean retry) {
            try {
                if (sections.isEmpty() || !current()) return;
                View list = list();
                ReelSection section = list == null ? null : sectionIn(list);
                if (section == null) return;
                int fit = fit(list);
                if (fit == section.requested || !refreshReels(section.height, fit)) return;
                section.requested = fit;
                int ticket = ++section.generation;
                if (!list.post(() -> {
                    try {
                        if (!current() || !pending(section, fit, ticket)) return;
                        if (!list.isAttachedToWindow() || !list.isShown() || list() != list || sectionIn(list) != section
                                || !refreshReels(section.height, fit) || fit(list) != fit) {
                            section.requested = 0;
                            return;
                        }
                        boolean queued = section.ask(fit);
                        if (!queued && pending(section, fit, ticket)) {
                            // Keep this height reserved until the one retry. Another layout can
                            // arrive before the state queue has accepted the new section.
                            if (!retry || !list.postDelayed(() -> {
                                if (!pending(section, fit, ticket)) return;
                                section.requested = 0;
                                measure(false);
                            }, 32L)) section.requested = 0;
                        }
                        Logger.printDebug(() -> "Top bars: Reels layout changed from " + section.height + " to " + fit
                                + ", requested new rows " + queued);
                    } catch (Throwable failure) {
                        if (pending(section, fit, ticket)) section.requested = 0;
                        HookStatus.threw(FAMILY, "Reels row under the top bar", failure);
                    }
                })) section.requested = 0;
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "Reels row under the top bar", failure);
            }
        }

        /** Whether [section] is still the build that asked for [fit], with nothing asked since. */
        private boolean pending(ReelSection section, int fit, int ticket) {
            return sections.contains(section) && !section.gone() && section.requested == fit && section.generation == ticket;
        }
    }

    private static boolean tabletRows() {
        Activity screen = mainScreen.get();
        return screen != null && tablet(screen) && Utils.settingsReady() && !Setting.isPaused()
                && !turnedForFullScreen() && !inWindow() && !underPlayer(frontScreen.get());
    }

    private static boolean tablet(Activity screen) {
        return screen.getResources().getConfiguration().smallestScreenWidthDp >= 600;
    }

    /**
     * The height Facebook gave the rows of reels opened over a tab, in each screen that shows them,
     * as it stands with the screen upright, and 1 when that was worked out here from a row that fit
     * the screen on its side. Facebook makes rows off the main thread.
     */
    private static final Map<Activity, int[]> uprightRows = Collections.synchronizedMap(new WeakHashMap<>());

    /** The most, in dp, a viewer's list may end short of the row worked out for it and still set its height. */
    static final int VIEWER_SLACK_DP = 64;

    /** The most, in dp, a viewer's comment box takes off an upright window: the S22's and the Xiaomi Pad 8's are 75. */
    static final int COMMENT_BOX_DP = 96;

    /**
     * The row [height] Facebook worked out for reels opened from a post or the feed's Reels row, for
     * the way [screen] is held now. Facebook opens those in a viewer with a comment box under the reel,
     * in a screen of its own or over the tab, and works its row out as the window's height less
     * the same room whichever way it's held, but for a tablet held upright. Turned on its side the
     * reel on screen stayed as narrow as it was, against the left edge, and the ones after it ran
     * about 1060 px past the bottom with their caption and buttons (#531, a Xiaomi Pad 8 at 3200x2136:
     * the page ended 168 px above the window's bottom upright and 167 on its side). So the row loses
     * what the window lost, or takes the list's height where that's a little less.
     */
    static int viewerRow(@Nullable Activity screen, @Nullable View list, int height) {
        if (screen == null || height <= 0 || !tablet(screen) || screen.isInPictureInPictureMode()) return height;
        Window window = screen.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        int across = decor == null ? 0 : decor.getWidth();
        int down = decor == null ? 0 : decor.getHeight();
        if (across <= 0 || down <= 0) {
            uprightRows.put(screen, new int[]{height, 0});
            return height;
        }
        boolean fits = height <= down;
        uprightRows.put(screen, across > down && fits ? new int[]{height + across - down, 1} : new int[]{height, 0});
        int fit = across <= down || fits ? 0 : viewerFit(screen, list);
        if (fit <= 0 || fit == height) return height;
        Logger.printDebug(() -> "Top bars: a Reels row of " + height + " for reels opened over a tab, worked out upright, made "
                + fit + " in a window of " + across + "x" + down);
        HookStatus.bound(FAMILY, "Reels row under the top bar");
        HookStatus.counted(FAMILY, REEL_ROW_TURNED);
        return fit;
    }

    /** {@link #viewerRow} for the row last made in [screen], or 0 where its rows stay as they are. */
    private static int viewerFit(@Nullable Activity screen, @Nullable View list) {
        int[] row = screen == null ? null : uprightRows.get(screen);
        if (row == null || !tablet(screen) || screen.isInPictureInPictureMode() || turnedForFullScreen(screen)) return 0;
        Window window = screen.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        int across = decor == null ? 0 : decor.getWidth();
        int down = decor == null ? 0 : decor.getHeight();
        if (across <= 0 || down <= 0) return 0;
        int inside = list == null ? 0 : list.getHeight() - list.getPaddingTop() - list.getPaddingBottom();
        float density = decor.getResources().getDisplayMetrics().density;
        if (across <= down && row[1] == 0) {
            // As a tablet turns back upright, Facebook can make the row the whole window, before the
            // list has given the comment box its room. Kept, so the keyboard doesn't bring that row back.
            if (row[0] == down && inside > 0 && inside < down && down - inside <= Math.round(COMMENT_BOX_DP * density)) {
                uprightRows.put(screen, new int[]{inside, 0});
                return inside;
            }
            return row[0];
        }
        int fit = row[0] - Math.max(0, across - down);
        // Two apps side by side, say, where the window lost more than the turn took.
        if (fit > down || fit < down / 2) return 0;
        // The keyboard makes the list much shorter for a while, and the reel stays behind it.
        return inside > 0 && inside < fit && fit - inside <= Math.round(VIEWER_SLACK_DP * density) ? inside : fit;
    }

    /** The Reels list on screen in [screen], or null. */
    @Nullable
    private static View reelsListIn(@Nullable Activity screen) {
        Window window = screen == null ? null : screen.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        int id = reelsListId();
        if (id == 0) id = listIdForTests;
        if (decor == null || id == 0) return null;
        try {
            return onScreenWithId(decor, id, null);
        } catch (RuntimeException midChange) {
            return null;
        }
    }

    /** The same watch items still need new rows after a tablet turns or a floating window expands (#531, #750, #758). */
    public static boolean refreshReels(int oldHeight, int newHeight) {
        if (oldHeight <= 0 || newHeight <= 0 || oldHeight == newHeight) return false;
        try {
            if (tabletRows()) return true;
            return windowRows.contains(oldHeight) && newHeight > oldHeight
                    && Utils.settingsReady() && !Setting.isPaused() && !turnedForFullScreen() && !inWindow();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Reels row under the top bar", failure);
            return false;
        }
    }

    /**
     * Whether the main screen is on its side because a full-screen video asked for it: its window
     * is wide and the screen asks for landscape whichever way the phone is held, as Facebook's full
     * screen does. A tablet or an unfolded phone turned by hand (#531) asks for no side.
     */
    static boolean turnedForFullScreen() {
        Activity screen = mainScreen.get();
        return screen != null && turnedForFullScreen(screen);
    }

    private static boolean turnedForFullScreen(Activity screen) {
        if (screen.getResources().getConfiguration().orientation != Configuration.ORIENTATION_LANDSCAPE) return false;
        switch (screen.getRequestedOrientation()) {
            case ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE:
            case ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:
            case ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE:
            case ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE:
                return true;
            default:
                return false;
        }
    }

    /** Counted each time a Reels row in a screen over the main one is made its list's height above three-button navigation (#585). */
    static final String REEL_ROW_ABOVE_BUTTONS = "Reels row made its list's height above the navigation buttons";

    /** The most, in dp, {@link #aboveButtons} adds to a row: the S22's gap was 35 px, a reporter's 38. */
    static final int ABOVE_BUTTONS_MOST_DP = 48;

    /** The front screen's window insets for tests, or null to read the window's. */
    @Nullable static volatile WindowInsets frontInsetsForTests;

    /**
     * The height a Reels row in a screen over the main one, such as the Shorts viewer a feed video
     * opens in, gets with three-button navigation: its list's height down to the top of the buttons,
     * when that's taller than [height] by no more than {@link #ABOVE_BUTTONS_MOST_DP}. Otherwise, with
     * gesture navigation, no list laid out or no insets to read, [height] comes back. Facebook worked
     * the viewer's row out 35 to 38 px short of the list there, so every reel ended that far above
     * the buttons and the next one showed in the strip (#585, S22 589: page to 2146 over buttons from
     * 2181; a reporter's rows of 1980 over buttons at 2093). The list is found the way Facebook reads
     * it, by the Reels list's id in that screen. Facebook makes rows off the main thread, so a search
     * that meets the view tree mid-change leaves the row as it is.
     */
    static int aboveButtons(int height) {
        try {
            Activity front = frontScreen.get();
            Window window = front == null ? null : front.getWindow();
            View decor = window == null ? null : window.peekDecorView();
            int id = reelsListId();
            if (id == 0) id = listIdForTests;
            if (decor == null || id == 0) return height;
            WindowInsets insets = frontInsetsForTests;
            if (insets == null) insets = decor.getRootWindowInsets();
            int buttons = buttonsHeight(insets);
            if (buttons <= 0) return height;
            View list = onScreenWithId(decor, id, null);
            if (list == null || list.getHeight() <= 0) return height;
            int[] at = new int[2];
            list.getLocationInWindow(at);
            int top = at[1] + list.getPaddingTop();
            int bottom = Math.min(at[1] + list.getHeight() - list.getPaddingBottom(), decor.getHeight() - buttons);
            int fit = bottom - top;
            float density = decor.getResources().getDisplayMetrics().density;
            return fit > height && fit - height <= Math.round(ABOVE_BUTTONS_MOST_DP * density) ? fit : height;
        } catch (RuntimeException midChange) {
            return height;
        }
    }

    /** The height of three-button navigation along the bottom in [insets], or 0 with gesture navigation or none read. */
    static int buttonsHeight(@Nullable WindowInsets insets) {
        if (insets == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0;
        // Gesture navigation leaves nothing to tap along the bottom; buttons are the strip's whole height.
        if (insets.getInsets(WindowInsets.Type.tappableElement()).bottom <= 0) return 0;
        return insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
    }

    /** {@link #rowFor(int, int, int, int)} past the screens whose rows stay Facebook's, for the Reels tab [shown] or not. */
    private static int sized(int height, int tabPad, int list, int window, boolean shown) {
        boolean tabsOnTop = tabsOnTop();
        boolean under = shown ? reelUnderBars(tabsOnTop) : reelsWillRunUnderBars(tabsOnTop);
        int dropped = droppedTop;
        // A list not laid out yet runs down past the bar Hide the tab bar on the Reels tab takes
        // away (#566); a list laid out says how tall it is.
        int freed = list > 0 || tabsOnTop ? 0 : ReelsTabBarHidden.roomFreed();
        Logger.printDebug(() -> "Top bars: a Reels row of " + height + (shown ? " on the Reels tab" : " made ahead")
                + ", under the bars " + under + ", list " + list + ", tab padding " + tabPad + ", padding dropped " + dropped
                + ", room the hidden tab bar frees " + freed);
        if (list > 0 && window > 0 && height > window) {
            Logger.printDebug(() -> "Top bars: a Reels row of " + height + " is taller than the window's "
                    + window + ", worked out for the screen held the other way, made " + list);
            HookStatus.bound(FAMILY, "Reels row under the top bar");
            HookStatus.counted(FAMILY, REEL_ROW_TURNED);
            return list;
        }
        int setup = barSetup();
        boolean wide = wide();
        IntegerSetting rowMade = wide ? Stored.WIDE_ROW_MADE : Stored.ROW_MADE;
        IntegerSetting listSeen = wide ? Stored.WIDE_LIST_HEIGHT : Stored.LIST_HEIGHT;
        IntegerSetting setupSeen = wide ? Stored.WIDE_ROW_SETUP : Stored.ROW_SETUP;
        if (list <= 0 && window > 0 && height > window && wide && !turnedForFullScreen()) {
            // #680: a tablet held on its side makes rows ahead with the height worked out upright,
            // before its list is laid out, and those ran far past the bottom of the screen. The
            // list height seen on its side under these switches fits them, or with none seen yet,
            // the window, less the navigation bar's room where the hidden Reels tab bar keeps it.
            // Facebook holds a phone upright but for a full-screen video, whose rows stay as they
            // were (#621).
            int seen = listSeen.get();
            int fit;
            if (seen > 0 && seen <= window && (setupSeen.get() == setup || sameListUnderTabBar(setupSeen.get(), setup))) {
                fit = seen;
            } else if (ReelsTabBarHidden.on() && !topBarKept(tabsOnTop)) {
                fit = Math.max(1, window - ReelsTabBarHidden.navigationStrip() - ReelsTabBarHidden.pageTop());
            } else {
                int expected = heightBeforeLayout(window, tabsOnTop, under);
                fit = expected > 0 ? expected : window;
            }
            Logger.printDebug(() -> "Top bars: a Reels row of " + height + " made ahead on its side is taller than the window's "
                    + window + ", worked out upright, made " + fit);
            HookStatus.bound(FAMILY, "Reels row under the top bar");
            HookStatus.counted(FAMILY, REEL_ROW_TURNED);
            return fit;
        }
        int wanted;
        boolean keptForRow = rowMade.get() == height && listSeen.get() > 0
                && (setupSeen.get() == setup || sameListUnderTabBar(setupSeen.get(), setup));
        // A row can fit the window and still run behind a visible status bar on a tablet.
        // Never shrink it to a passing list height while the tabs move into place.
        if (wide && !keptForRow && window >= height && height > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && tabletRows()) {
            int expected = heightBeforeLayout(window, tabsOnTop, under);
            WindowInsets bars = mainScreenInsets();
            if (expected > 0 && height > expected && (list <= 0 || list == expected)
                    && bars != null && bars.isVisible(WindowInsets.Type.statusBars())) {
                HookStatus.bound(FAMILY, "Reels row under the top bar");
                HookStatus.counted(FAMILY, REEL_ROW_TURNED);
                return expected;
            }
        }
        boolean seenFits = keptForRow && listSeen.get() > height;
        if (shown && list == height && seenFits) {
            // The Reels tab's own list is Facebook's row, so the taller list kept for this row was
            // laid out for another tab, with its bar out of the way. Rows made from it ran past the
            // screen and hid each reel's caption, sound line and comment box (#620, every bar switch
            // off: rows made 2290 for a list of 2133). The Reels tab's list is kept instead.
            int stale = listSeen.get();
            listSeen.save(list);
            seenFits = false;
            HookStatus.counted(FAMILY, REEL_ROW_REFIT);
            Logger.printDebug(() -> "Top bars: the Reels tab's list of " + list + " is its row, not the "
                    + stale + " kept for it");
        }
        // A row made before the list is laid out, with none kept for this row and these switches,
        // gets at least the list that's coming (#642).
        int ahead = list > 0 || keptForRow ? 0 : listToCome(window, tabsOnTop, under);
        if (ahead > height) {
            Logger.printDebug(() -> "Top bars: the Reels list isn't laid out yet, expected height " + ahead);
        }
        // A list laid out while another tab shows is laid out for that tab. With the tab bar kept on
        // screen under See-through bars, Home leaves the Reels list its whole height, only pushed
        // down below the status bar's strip, so the strip's room was counted twice: the first reel
        // came out taller than its page and its caption, time and seek bar sat behind the bar (#554,
        // S22 2026-11-26: rows made 2391 for a list of 2316). The height seen under the same switches
        // wins for those rows, so once the Reels tab has shown, its list is the one they get.
        if (list > height && (shown || !keptForRow)) {
            wanted = list;
            if (rowMade.get() != height) rowMade.save(height);
            if (listSeen.get() != list) listSeen.save(list);
            if (setupSeen.get() != setup) setupSeen.save(setup);
        } else if (seenFits) {
            wanted = listSeen.get();
        } else if (!keptForRow && list <= 0 && window > height && pageFillsWindow()) {
            // The first start after a bar switch changes has no list kept for the new setup, and
            // Facebook makes the first rows before the list is laid out. Rows made then stopped at
            // Facebook's 2041 in a 2316 list on the S22, so the first reel stopped short and the
            // next one showed under the bar until a swipe (#503).
            wanted = window;
        } else if (under || freed > 0) {
            int grown = height + (!under ? 0 : tabsOnTop && tabPad > 0 ? tabPad : shown ? dropped : 0) + freed;
            if (under && list <= 0 && window > 0 && ReelsTabBarHidden.on() && !topBarKept(tabsOnTop)) {
                // The list a reel under the bars runs in once the tab bar is hidden on Reels: the
                // window down to the navigation bar its page keeps. With no list seen for this
                // setup yet, as on the first start after the switch goes on, Facebook's height
                // stopped short of it by the tab bar it was worked out for (#566). Where the pages
                // don't stretch, the list starts under the status bar, and a row made the window
                // less the navigation bar ran that much past it (#646, S22: 2274 in a 2199 list).
                grown = Math.max(grown, window - ReelsTabBarHidden.navigationStrip() - ReelsTabBarHidden.pageTop());
            }
            wanted = Math.max(grown, ahead);
        } else if (ahead > height) {
            wanted = ahead;
        } else {
            return height;
        }
        if (wanted <= height) return height;
        HookStatus.bound(FAMILY, "Reels row under the top bar");
        HookStatus.counted(FAMILY, REEL_ROW_FILLED);
        Logger.printDebug(() -> "Top bars: a Reels row of " + height + " made " + wanted);
        return wanted;
    }

    /**
     * Whether the Reels list runs the main screen's whole window once it's laid out, the strip
     * behind the status bar counted ({@link #reelsListHeight}): See-through bars with the tab bar
     * along the bottom, on Android 15 or newer, where Facebook is drawn edge to edge and the page
     * runs under the tab bar and the navigation bar. A kept top bar may sit over the list, and with
     * the Reels tab bar hidden the page keeps the navigation bar's room ({@link ReelsTabBarHidden}),
     * so those wait for the list.
     */
    private static boolean pageFillsWindow() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && ReelsStatusBar.wanted()
                && TranslucentBars.stretchesPages() && !topBarKept(tabsOnTop()) && !ReelsTabBarHidden.on();
    }

    /**
     * How tall the Reels list will run once it's laid out, for a row Facebook makes before then, or
     * 0 where that can't be told yet (#642). Facebook 589 hands the list's maker no tab bar padding
     * ({@link #tabPadding} reads -1) and makes rows ahead on Home, and again as the Reels tab first
     * shows, before the list is laid out. On the first start after a bar switch changes, with no
     * list kept for the new switches, those rows kept Facebook's height, so the first reels stopped
     * short and the next one showed under them until a swipe (S22: 2075 in a list of 2199 with
     * gesture navigation, 1982 in 2106 with three buttons, 2041 in 2199 with See-through bars; a
     * Xiaomi 13 on Android 14: 2098 in 2252). Where it runs under the bars, the list reaches at
     * least from the status bar's bottom to the navigation bar's top: with the tabs at the top it
     * ends there ({@link #pastNavigationBar}), and with the tabs at the bottom, where See-through bars
     * or Rounded tab bar run the page under the tab bar, it can run further, into the strip behind
     * the status bar or under the navigation bar ({@link #pageFillsWindow}), so a row only grows to
     * it. A kept top bar may sit over the list, the hidden Reels tab bar is its own case (#566), a
     * screen on its side keeps its own heights (#680), and solid bars with the tabs at the bottom
     * end the list at the tab bar, so those answer 0, as do Android 10 and older, where the status
     * bar's showing can't be read, and a main screen with no insets to read.
     */
    static int listToCome(int window, boolean tabsOnTop, boolean under) {
        return wide() ? 0 : heightBeforeLayout(window, tabsOnTop, under);
    }

    private static int heightBeforeLayout(int window, boolean tabsOnTop, boolean under) {
        if (window <= 0 || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0;
        boolean top = tabsOnTop && !Settings.BOTTOM_TAB_BAR.get();
        if (top) {
            if (!under) return 0;
        } else if (!TranslucentBars.stretchesPages() || topBarKept(tabsOnTop) || ReelsTabBarHidden.on()) {
            return 0;
        }
        WindowInsets insets = mainScreenInsets();
        if (insets == null) return 0;
        int status = insets.isVisible(WindowInsets.Type.statusBars())
                ? Math.max(0, insets.getInsets(WindowInsets.Type.statusBars()).top) : 0;
        // On Android 15+ a stretched bottom page runs behind navigation even when the status
        // bar stays above it. A shorter first row sends the seek bar to the next full-height row.
        int navigation = !top && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
                ? 0 : RoundedTabBar.navigationBottom(insets);
        return Math.max(0, window - status - navigation);
    }

    /** The main screen's window insets, {@link #listInsetsForTests} in tests, or null before its window can say. */
    @Nullable
    private static WindowInsets mainScreenInsets() {
        WindowInsets insets = listInsetsForTests;
        if (insets != null) return insets;
        Activity screen = mainScreen.get();
        Window window = screen == null ? null : screen.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        return decor == null ? null : decor.getRootWindowInsets();
    }

    /**
     * Whether the main screen shows in a picture in picture window. Facebook makes the Reels rows
     * again for the window's height there while the list still reads its full screen height, so a
     * row grown to it ran the reel mostly outside the window and Facebook let its video go (#495).
     * It also kept the window's row as the one seen, so the next start's rows came out short.
     */
    static boolean inWindow() {
        Activity screen = mainScreen.get();
        return screen != null && screen.isInPictureInPictureMode();
    }

    /**
     * The top padding for the tab bar that Facebook handed the Reels list's maker, which it takes off
     * each row. The patch fills this in with a read of the maker's field; until then it's 0.
     */
    public static int tabPadding(Object maker) {
        return 0;
    }

    /**
     * The view id of the Reels list, the one Facebook reads the list's height from as it works the
     * row height out. The patch fills this in; until then it's 0.
     */
    public static int reelsListId() {
        return 0;
    }

    /**
     * Whether [view] is a Reels list: one this class found, or one with the Reels list's view id.
     * {@link CenteredFeed} leaves it the whole screen even when its pages no longer match its
     * height, as the pages Facebook made before a tablet turned don't (#680).
     */
    public static boolean isReelsList(@Nullable View view) {
        if (view == null) return false;
        if (view == reelsList.get() || view == reelsTabList.get()) return true;
        int id = reelsListId();
        if (id == 0) id = listIdForTests;
        return id != 0 && view.getId() == id;
    }

    /** The home swipe can reach higher than the visible navigation bar (#756). Neither includes the keyboard. */
    public static int reelNavigationBottom(@Nullable WindowInsets insets) {
        if (insets == null) return 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return insets.getInsets(WindowInsets.Type.navigationBars()
                    | WindowInsets.Type.mandatorySystemGestures()).bottom;
        }
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            return Math.max(insets.getStableInsetBottom(), insets.getMandatorySystemGestureInsets().bottom);
        }
        return insets.getStableInsetBottom();
    }

    /** With tabs at the top, a full reel can stop at Home while its list extends behind it. */
    public static boolean fillsReelsListAboveNavigation(View list, int height) {
        if (height <= 0 || height >= list.getHeight() || !isReelsList(list)) return false;
        int inside = list.getHeight() - list.getPaddingTop() - list.getPaddingBottom();
        if (height == inside) return true;
        // A moving viewer changes the overlap, not the size its rows were given. The
        // scrubber can attach mid-transition and won't look for a list again on its own.
        WindowInsets insets = listInsetsForTests;
        if (insets == null) insets = list.getRootWindowInsets();
        // After picture-in-picture the page can stop at the swipe strip above the
        // visible navigation bar. Use the same boundary as the scrubber.
        return height < inside && inside - height <= reelNavigationBottom(insets);
    }

    /** The Reels list last found, held weakly, so each row doesn't search the main screen again. */
    static volatile WeakReference<View> reelsList = new WeakReference<>(null);

    /**
     * The Reels list while it's shown, or null. One not found yet, or no longer in the window, is
     * looked up by its id: as the Reels tab first opens, Facebook makes the first rows ahead, before
     * its list is in the window, and the next row only as the second reel loads, about a second and
     * a half later. Until then {@link ReelDetailsLift} had no list, so the first reel's name, caption
     * and buttons sat behind the see-through tab bar and jumped up 200 px a moment later (#594).
     */
    @Nullable
    static View reelsListShown() {
        View list = reelsList.get();
        if (list == null || !list.isAttachedToWindow()) list = findReelsList();
        return list != null && list.isAttachedToWindow() && list.isShown() ? list : null;
    }

    /**
     * The Reels list by its id in the main screen, remembered when found, or null. Facebook makes
     * rows off the main thread too and reads the list there itself, so a search that meets the view
     * tree mid-change finds nothing.
     */
    @Nullable
    private static View findReelsList() {
        int id = reelsListId();
        if (id == 0) id = listIdForTests;
        Activity screen = mainScreen.get();
        if (id == 0 || screen == null) return null;
        View list;
        try {
            list = screen.findViewById(id);
        } catch (RuntimeException midChange) {
            Logger.printDebug(() -> "Top bars: the Reels list couldn't be read: " + midChange);
            return null;
        }
        if (list != null) reelsList = new WeakReference<>(list);
        return list;
    }

    /**
     * The Reels list's height inside its padding, or 0 when there's no main screen, no list id, no
     * list, a list not laid out or a main screen out of sight behind another screen, which may be
     * making rows of its own. See-through bars and Rounded tab bar run the Reels page down under
     * the tab bar, and a row that filled all of it put the reel's name, caption and buttons behind
     * the bar (#503). The row fills it still, so the video runs under the bar and the gesture bar
     * (#466), and {@link ReelDetailsLift} holds the name, caption and buttons above the bar. Where
     * the strip behind the status bar closes over the Reels tab ({@link ReelsStatusBar}), the list
     * runs that much taller there, so a row made while the strip is open, on Home most of all, gets
     * that room as well and the next reel doesn't show under the see-through tab bar. With the tabs
     * at the top, Facebook 589 runs the list down behind the navigation bar, where 588's stopped
     * above it, and a row that filled it put the name, sound line and caption on the gesture bar, so
     * the list counts only down to the bar's top there ({@link #pastNavigationBar}; S22: 2241 from
     * 75 in a 2316 window, 2199 as on 588).
     * A list whose page still stops at the tab bar, or waits for its layout under it, gets the room
     * that's coming as well ({@link #roomUnderTabBar}).
     * Facebook makes rows off the main thread too and reads the list there itself, so a search that
     * meets the view tree mid-change answers 0 for that row.
     */
    static int reelsListHeight() {
        View list = reelsList.get();
        if (list == null || !list.isAttachedToWindow()) {
            list = findReelsList();
            if (list == null) return 0;
        }
        if (list.isShown() && onReelsTab()) reelsTabList = new WeakReference<>(list);
        if (list.getWindowVisibility() != View.VISIBLE) return 0;
        int height = list.getHeight() - list.getPaddingTop() - list.getPaddingBottom();
        if (height <= 0) return 0;
        if (tabsOnTop() && !Settings.BOTTOM_TAB_BAR.get()) return Math.max(0, height - pastNavigationBar(list));
        return height + ReelsStatusBar.roomAbove(list) + roomUnderTabBar(list);
    }

    /**
     * How much taller [list] gets once See-through bars or Rounded tab bar have its page under a tab
     * bar along the bottom, or 0 once it's laid out there and wherever pages stop at the bar. They
     * stretch a page as it first draws, and Facebook makes the Reels tab's first rows around that
     * same frame, off the main thread. Read before the stretch was laid out, the list was as tall as
     * Facebook's own row (S22, 589: 2041 two milliseconds after the 200 px went), so the 2241 kept
     * for it was dropped and those rows stayed 200 px short of their list: the next reel showed
     * under the bar, and the last one loaded sat 200 px low, with the reel before it above.
     */
    private static int roomUnderTabBar(View list) {
        if (!TranslucentBars.stretchesPages() || ReelsTabBarHidden.on()) return 0;
        View bar = tabBar.get();
        if (bar == null || !bar.isAttachedToWindow() || bar.getHeight() <= 0 || !GroupTabBar.atBottom(bar)) return 0;
        try {
            return TranslucentBars.roomToCome(list, TranslucentBars.laidOutTop(bar));
        } catch (RuntimeException midChange) {
            return 0;
        }
    }

    /** The Reels list's window insets for tests, or null to read its window's. */
    @Nullable static volatile WindowInsets listInsetsForTests;

    /**
     * How far the inside of [list] runs down past the top of the navigation bar, in pixels, or 0
     * where it stops above it, the bar is hidden or Android can't say.
     */
    static int pastNavigationBar(View list) {
        WindowInsets insets = listInsetsForTests;
        if (insets == null) insets = list.getRootWindowInsets();
        if (insets == null) return 0;
        int bar = RoundedTabBar.navigationBottom(insets);
        if (bar <= 0) return 0;
        int[] at = new int[2];
        list.getLocationInWindow(at);
        int bottom = at[1] + list.getHeight() - list.getPaddingBottom();
        return Math.max(0, bottom - (list.getRootView().getHeight() - bar));
    }

    /** The Reels tab's own list, as last read while that tab showed, held weakly. */
    static volatile WeakReference<View> reelsTabList = new WeakReference<>(null);

    /** The Reels list's view id for tests, where the patch hasn't filled {@link #reelsListId}. */
    static volatile int listIdForTests;

    /**
     * A Reels list on screen in the main screen that isn't the Reels tab's own, or null: Facebook's
     * reels scroller, which some phones open inside the main screen over Home when a reel in a post
     * is tapped (a OnePlus 13, #505), where others open a screen of their own. Facebook worked its
     * rows out from that list, laid out already, so they fit it. The height kept from the Reels tab,
     * where See-through bars and Rounded tab bar run the list down under the tab bar, made each of
     * its rows 210 px taller than the list there: every reel slid down over its seek bar, and
     * Facebook only called a reel fully in view a swipe later, so the seek bar stayed on the reel
     * before. Facebook makes rows off the main thread too, so a search that meets the view tree
     * mid-change finds nothing for that row.
     */
    @Nullable
    static View reelsOpenedOverTab() {
        View tabList = reelsTabList.get();
        View list = reelsList.get();
        if (list != tabList && onScreen(list)) return list;
        int id = reelsListId();
        if (id == 0) id = listIdForTests;
        Activity screen = mainScreen.get();
        Window window = screen == null ? null : screen.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        if (id == 0 || decor == null) return null;
        try {
            return onScreenWithId(decor, id, tabList);
        } catch (RuntimeException midChange) {
            return null;
        }
    }

    /** The first view under [view] with [id] that's on screen and isn't [skip], or null. */
    @Nullable
    private static View onScreenWithId(View view, int id, @Nullable View skip) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view.getId() == id && view != skip && onScreen(view)) return view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            View found = child == null ? null : onScreenWithId(child, id, skip);
            if (found != null) return found;
        }
        return null;
    }

    /** Whether [view] shows on screen now, some part of it inside the window. */
    private static boolean onScreen(@Nullable View view) {
        return view != null && view.isAttachedToWindow() && view.isShown()
                && view.getWindowVisibility() == View.VISIBLE && view.getGlobalVisibleRect(new Rect());
    }

    /** The main screen's window height, or 0 when there's no main screen or it isn't laid out. */
    static int windowHeight() {
        Activity screen = mainScreen.get();
        Window window = screen == null ? null : screen.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        return decor == null ? 0 : decor.getHeight();
    }

    /** Whether the main screen is held on its side, so the row heights seen that way are the ones to use. */
    static boolean wide() {
        Activity screen = mainScreen.get();
        return screen != null
                && screen.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    /** The {@link #barSetup} bits that only say whether the tab bar slides away or stays on screen. */
    static final int TAB_BAR_SHOWING = (1 << 2) | (1 << 4);

    /**
     * Whether a list height seen under {@code seen} fits rows made under {@code setup}: the two
     * differ only in whether the tab bar slides away or stays, and pages run under the tab bar
     * ({@link TranslucentBars#stretchesPages}), so the Reels list is the whole page either way.
     * Choosing Stays on screen used to leave the rows made ahead at the next start short, with the
     * next reel showing under the bar, until a start after the list was seen again (#552).
     */
    static boolean sameListUnderTabBar(int seen, int setup) {
        return seen >= 0 && ((seen ^ setup) & ~TAB_BAR_SHOWING) == 0 && TranslucentBars.stretchesPages();
    }

    /**
     * Set in every {@link #barSetup}, so a list height kept before the setup counted Rounded tab bar
     * and Hide the tab bar on the Reels tab matches none, and is seen again once (#551).
     */
    static final int COUNTS_REELS_BAR_SWITCHES = 1 << 10;

    /**
     * The bar switches that change how tall the Reels list runs while Facebook's row stays the same,
     * as one number, so a list height seen under one setup isn't handed to rows under another.
     * Rounded tab bar and Hide the tab bar on the Reels tab both run the list down to the screen's
     * bottom. Left out, the height seen with either on stayed the setup's after it was turned off,
     * so every start grew Facebook's rows by the tab bar's height and the reel's name, caption and
     * buttons sat behind the bar (#551; emulator 2026-11-24: rows of 2062 made 2272 in a 2062 list).
     */
    static int barSetup() {
        int bits = COUNTS_REELS_BAR_SWITCHES;
        if (Settings.TOP_TAB_BAR.get()) bits |= 1;
        if (Settings.BOTTOM_TAB_BAR.get()) bits |= 1 << 1;
        if (Settings.TAB_BAR_SCROLL_AWAY.get()) bits |= 1 << 2;
        if (Settings.KEEP_TOP_BAR.get()) bits |= 1 << 3;
        if (Settings.KEEP_TAB_BAR.get()) bits |= 1 << 4;
        if (Settings.TRANSLUCENT_BARS.get()) bits |= 1 << 5;
        if (Settings.HIDE_STATUS_BAR.get()) bits |= 1 << 6;
        // The Reels list runs up under the status bar too (#466), so a height seen before doesn't fit.
        if (ReelsStatusBar.wanted()) bits |= 1 << 7;
        if (Settings.ROUNDED_TAB_BAR.get()) bits |= 1 << 8;
        if (Settings.HIDE_REELS_TAB_BAR.get()) bits |= 1 << 9;
        // The Reels list stops below the camera with the status bar hidden (#745), so it's shorter.
        if (ReelsStatusBar.cameraKept()) bits |= 1 << 11;
        return bits;
    }

    /**
     * The row height Facebook last worked out for the Reels list, that list's height, seen on a laid
     * out list, and the {@link #barSetup} it was seen under. Hushfacebook's own state: kept while
     * paused and never in a settings file. A class of its own, so nothing here loads a setting
     * before the context is set. The list's height is back under the key 0.23.0 kept it in, since
     * rows fill the list again (#466); the short room main kept for a while under another key isn't
     * read.
     */
    static final class Stored {
        static final IntegerSetting ROW_MADE = new IntegerSetting("hushfacebook_reels_row_made", 0, false, false);
        static final IntegerSetting LIST_HEIGHT = new IntegerSetting("hushfacebook_reels_list_height", 0, false, false);
        static final IntegerSetting ROW_SETUP = new IntegerSetting("hushfacebook_reels_row_setup", -1, false, false);
        /** The same three seen with the screen on its side ({@link #wide}), on a tablet or an unfolded phone (#531). */
        static final IntegerSetting WIDE_ROW_MADE = new IntegerSetting("hushfacebook_reels_wide_row_made", 0, false, false);
        static final IntegerSetting WIDE_LIST_HEIGHT = new IntegerSetting("hushfacebook_reels_wide_list_height", 0, false, false);
        static final IntegerSetting WIDE_ROW_SETUP = new IntegerSetting("hushfacebook_reels_wide_row_setup", -1, false, false);
        /**
         * The room the tab bar takes above the phone's navigation bar, held upright and on its side,
         * last read off a laid out bar ({@link ReelsTabBarHidden#roomFreed}). Facebook makes the first
         * Reels rows as it starts, before its bar is laid out (#566).
         */
        static final IntegerSetting BAR_ROOM = new IntegerSetting("hushfacebook_reels_bar_room", 0, false, false);
        static final IntegerSetting WIDE_BAR_ROOM = new IntegerSetting("hushfacebook_reels_wide_bar_room", 0, false, false);

        static {
            Setting.keepWhenPaused(ROW_MADE, LIST_HEIGHT, ROW_SETUP, WIDE_ROW_MADE, WIDE_LIST_HEIGHT, WIDE_ROW_SETUP,
                    BAR_ROOM, WIDE_BAR_ROOM);
        }

        private Stored() {
        }
    }

    /**
     * Whether the tabs sit at the top. Where the main screen's tab bar is laid out says so first:
     * Facebook names its top bar's scroll-away entry for the title and the tabs on some accounts
     * whose tabs sit along the bottom, every tab bar switch off (#594, #665, S22 pass 30, 589: tab
     * row 2116 to 2274), and read from the name, Reels rows ran past their list under the tab bar
     * and the corner speaker was clipped. Before the bar is laid out, the top bar's entry or the
     * switch decide, as before.
     */
    static boolean tabsOnTop() {
        Boolean laidOut = tabBarOnTop();
        if (laidOut != null) return laidOut;
        return tabsInTopEntry || (Settings.TOP_TAB_BAR.get() && !Settings.BOTTOM_TAB_BAR.get());
    }

    /** Whether the main screen's tabs sit along the bottom, as {@link #tabsOnTop} reads it, for Run Reels behind the tab bar (#793). */
    public static boolean tabsAlongBottom() {
        return !tabsOnTop();
    }

    /** The main screen's tab bar, weakly, once found. */
    private static volatile WeakReference<View> tabBar = new WeakReference<>(null);
    /** Where that bar was last seen laid out: true in the top half of its window, null before it was. */
    @Nullable
    private static volatile Boolean tabBarSeenOnTop;
    /** When the main screen was last looked through for its tab bar and none was there, so a miss isn't looked for on every layout. */
    private static volatile long tabBarMissedAt;
    /** How long a look that found no tab bar stands. */
    static final long TAB_BAR_LOOK_MS = 1_000;
    /** How deep the main screen's views are looked through for its tab bar. */
    private static final int TAB_BAR_LEVELS = 30;

    /**
     * Whether the main screen's tab bar sits in the top half of its window, from the bar itself, or
     * null when no bar has been seen laid out on this main screen. A bar seen once keeps its answer
     * while it's hidden or rebuilt, since the tabs only change sides on a restart. Never throws.
     */
    @Nullable
    static Boolean tabBarOnTop() {
        try {
            View bar = tabBar.get();
            if (bar == null || !bar.isAttachedToWindow()) {
                bar = null;
                long now = SystemClock.uptimeMillis();
                if (tabBarMissedAt == 0 || now - tabBarMissedAt >= TAB_BAR_LOOK_MS) {
                    Activity screen = mainScreen.get();
                    Window window = screen == null ? null : screen.getWindow();
                    View decor = window == null ? null : window.peekDecorView();
                    bar = decor == null ? null : GroupTabBar.tabBarIn(decor, TAB_BAR_LEVELS);
                    tabBar = new WeakReference<>(bar);
                    tabBarMissedAt = bar == null ? now : 0;
                }
            }
            if (bar != null && bar.getHeight() > 0 && bar.getRootView().getHeight() > 0) {
                boolean onTop = !GroupTabBar.atBottom(bar);
                Boolean was = tabBarSeenOnTop;
                tabBarSeenOnTop = onTop;
                if (was == null || was != onTop) {
                    Logger.printDebug(() -> "Tab bar: laid out " + (onTop ? "at the top" : "along the bottom")
                            + " of the main screen, so the tabs are read as " + (onTop ? "on top" : "at the bottom"));
                }
            }
            return tabBarSeenOnTop;
        } catch (RuntimeException midChange) {
            return tabBarSeenOnTop;
        }
    }

    /** Forgets the tab bar found and where it was, for a new main screen. */
    private static void forgetTabBar() {
        tabBar = new WeakReference<>(null);
        tabBarSeenOnTop = null;
        tabBarMissedAt = 0;
    }

    /** Whether Tab bar while scrolling says Stays on screen: Keep the tab bar on, Hide it while scrolling off. */
    static boolean tabBarStays() {
        return !Settings.TAB_BAR_SCROLL_AWAY.get() && Settings.KEEP_TAB_BAR.get();
    }

    /**
     * Whether the top bar stays where it rests: Keep the top bar on screen, or Stays on screen for a
     * tab bar at the top. Facebook moves the tabs at the top in one entry with the top bar, so keeping
     * them keeps it too; the bottom bar's switches never reached that entry, and the tabs slid off
     * with it (#662).
     */
    static boolean topBarKept(boolean tabsOnTop) {
        return Settings.KEEP_TOP_BAR.get() || topTabsStay(tabsOnTop);
    }

    /** {@link #topBarKept(boolean)} for a scroll-away entry: the top bar's, or the one the tabs at the top share with it. */
    private static boolean keptEntry(String entry) {
        return Settings.KEEP_TOP_BAR.get() || topTabsStay(TITLE_AND_TABS.equals(entry) && tabsOnTop());
    }

    /**
     * Whether Stays on screen holds the top bar for tabs at the top. Never with Tab bar at the bottom
     * on, which wins over the other switches: Facebook can still name the top bar's entry for the
     * tabs then, and the top bar never slid away (#588).
     */
    private static boolean topTabsStay(boolean tabsOnTop) {
        return tabsOnTop && !Settings.BOTTOM_TAB_BAR.get() && tabBarStays();
    }

    /** Whether the main screen's Reels tab runs its reel under the top bars, as {@link #pagesTop} decides. */
    private static boolean reelUnderBars(boolean tabsOnTop) {
        if (offTheFeed && !tabsOnTop) return false;
        if (!offTheFeed && topBarKept(tabsOnTop)) return false;
        return onReelsTab();
    }

    /**
     * Whether the Reels tab will run its reel under the top bars once it shows, for a list made while
     * another tab shows, as {@link #reelUnderBars} will decide there. Facebook keeps scroll-away on
     * for the first tab alone, so Reels further along the bar runs off the feed, under the bars only
     * with the tabs at the top. False when the main screen's tabs can't be read or have no Reels.
     */
    private static boolean reelsWillRunUnderBars(boolean tabsOnTop) {
        Activity screen = mainScreen.get();
        List<Object> tabs = screen == null ? null : StartTabRoute.TabBar.tabs(screen);
        if (tabs == null || tabs.isEmpty() || !StartTabRoute.TabBar.has(tabs, StartTab.VIDEO)) return false;
        boolean reelsFirst = StartTab.VIDEO.isTab(tabs.get(0).getClass().getName());
        return reelsFirst ? !topBarKept(tabsOnTop) : tabsOnTop;
    }

    /** Whether the main screen shows the tab called Reels or Video. */
    static boolean onReelsTab() {
        Activity screen = mainScreen.get();
        Object tab = screen == null ? null : StartTabRoute.TabBar.currentTab(screen);
        return tab != null && StartTab.VIDEO.isTab(tab.getClass().getName());
    }

    /**
     * Whether [view] is in the main screen's window while it shows the tab called Reels or Video
     * (#631). A video opened from a post plays in a viewer inside the main screen over the tab it
     * came from, or in a screen of its own, and neither runs under the main screen's bars.
     */
    static boolean onReelsTabScreen(View view) {
        Activity screen = mainScreen.get();
        Window window = screen == null ? null : screen.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        return decor != null && view.getRootView() == decor && onReelsTab();
    }

    /**
     * The hook, right after Facebook's check finds the tab bar at the bottom. True lets the bar
     * slide away; false leaves the answer to Facebook's server settings.
     */
    public static boolean slidesAway() {
        try {
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady()) return false;
            noteBuilt();
            if (Settings.TAB_BAR_SCROLL_AWAY.get()) {
                HookStatus.bound(FAMILY, "tab bar scroll-away");
                HookStatus.counted(FAMILY, SLIDES_AWAY);
                Logger.printDebug(() -> "Tab bar scroll-away: the bar at the bottom slides away");
                slidOnOurSwitch = true;
                return true;
            }
            if (keptUnderSeeThrough()) {
                HookStatus.bound(FAMILY, "tab bar kept see-through");
                HookStatus.counted(FAMILY, PAGES_RUN_UNDER);
                Logger.printDebug(() -> "Tab bar scroll-away: the kept see-through bar takes the layout with the pages under it");
                return true;
            }
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "tab bar scroll-away", failure);
            return false;
        }
    }

    /** Whether {@link #slidesAway()} answered yes for the switch in this process, so the bar at the bottom slides away. */
    private static volatile boolean slidOnOurSwitch;

    /** Counted each time the bars are brought all the way back as the feed reaches its top. */
    static final String BARS_BACK_AT_TOP = "Bars brought all the way back at the top";
    /** Counted each time Facebook's nudge of the feed after a cold start is skipped. */
    static final String NUDGE_SKIPPED = "Opening nudge of the feed skipped";

    /**
     * A distance that brings any bar all the way back. Facebook takes it off each bar's hidden part
     * and stops at 0, fully shown, so the size only has to beat the tallest bar.
     */
    static final int ALL_THE_WAY_BACK = -(1 << 20);

    /**
     * The hook at the start of the step of Facebook's scroll-away that brings the bars back as the
     * feed scrolls up, with the view the bars scroll with and the distance, below 0. When that view
     * can't scroll up any more, the answer brings every bar all the way back. A short scroll near the
     * top hides the bars, and Facebook then snaps them all fully out of sight, the bottom one by its
     * whole height, while the feed itself moved less. Scrolling back to the top then gave back only
     * as much as the feed moved, and the bottom tabs stopped short, over the gesture handle. Facebook's
     * own snap back works by scrolling the feed up, which can't happen at the top. Any other distance,
     * paused, before the settings are ready or on a failure, it's Facebook's own.
     *
     * <p>The view comes in as an Object. When Facebook has no manager the register still holds that
     * null manager, and ART's verifier merges the two paths to Object, so a View parameter had it
     * reject the whole class and Facebook didn't start (S22, 588, 2026-11-22). Only a list counts,
     * as Facebook checks before it treats the view as one: a view that can't scroll at all would
     * read as always at its top and pop the bars back on every scroll up.
     */
    public static int shownAtTop(@Nullable Object content, int distance) {
        try {
            if (distance >= 0 || !(content instanceof View)) return distance;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return distance;
            View list = (View) content;
            if (!TranslucentBars.isList(list) || list.canScrollVertically(-1)) return distance;
            HookStatus.bound(FAMILY, "bars back at the top");
            HookStatus.counted(FAMILY, BARS_BACK_AT_TOP);
            Logger.printDebug(() -> "Top bars: the feed is at its top, every bar comes all the way back");
            return ALL_THE_WAY_BACK;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "bars back at the top", failure);
            return distance;
        }
    }

    /**
     * The hook at the start of Facebook's nudge of the feed a few seconds after a cold start, which
     * scrolls Home down a little on its own. True skips it. With the bar at the bottom set to slide
     * away, that scroll took the top bar and the tab bar off screen before anything was touched, so
     * Home opened scrolled with no tabs. Only while Hide the tab bar while scrolling slides the bar in
     * this process; otherwise, paused, before the settings are ready or on a failure, the nudge runs.
     */
    public static boolean skipsOpeningNudge() {
        try {
            HookStatus.invoked(FAMILY);
            if (!slidOnOurSwitch || !Utils.settingsReady() || !Settings.TAB_BAR_SCROLL_AWAY.get()) return false;
            HookStatus.bound(FAMILY, "opening nudge");
            HookStatus.counted(FAMILY, NUDGE_SKIPPED);
            Logger.printDebug(() -> "Top bars: Facebook's opening nudge of the feed skipped, the tab bar slides away");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "opening nudge", failure);
            return false;
        }
    }

    /**
     * Asked just ahead of {@link #slidesAway()}. True answers Facebook's check no outright, so the
     * bar keeps its place whatever the server settings say. Hide the tab bar while scrolling wins
     * when both are on, the way the settings page greys this switch out while that one is on. A
     * kept bar with See-through bars on answers yes there instead and is held in the layout that
     * gives (#250), so this is false for it.
     */
    public static boolean staysPut() {
        try {
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady()) return false;
            noteBuilt();
            if (Settings.TAB_BAR_SCROLL_AWAY.get() || !Settings.KEEP_TAB_BAR.get()) return false;
            if (Settings.TRANSLUCENT_BARS.get()) return false;
            HookStatus.bound(FAMILY, "tab bar kept");
            HookStatus.counted(FAMILY, STAYS_PUT);
            Logger.printDebug(() -> "Tab bar scroll-away: the bar at the bottom stays put");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "tab bar kept", failure);
            return false;
        }
    }

    /**
     * Whether the kept bar is held inside Facebook's scroll-away layout rather than kept by a no:
     * Keep the tab bar on screen and See-through bars on, Hide the tab bar while scrolling off. The
     * settings are read, so the caller checks they're ready first.
     */
    static boolean keptUnderSeeThrough() {
        return !Settings.TAB_BAR_SCROLL_AWAY.get() && Settings.KEEP_TAB_BAR.get() && Settings.TRANSLUCENT_BARS.get();
    }

    /**
     * The hook at the start of each method that moves a scroll-away view, with the entry's name and
     * the distance Facebook is about to move it from where it rests. A kept top bar gets 0, so it
     * stays where it rests, and so does the bottom bar's entry for a kept see-through bar; every
     * other entry, and each bar while its switch is off, keeps Facebook's distance. So does a kept
     * bar while the main screen is off the feed, where Facebook hides the bars itself.
     */
    public static int topBarOffset(@Nullable String entry, int offset) {
        try {
            noteTopEntry(entry);
            if (offset == 0) return offset;
            boolean topBar = APP_HEADER.equals(entry) || TITLE_AND_TABS.equals(entry);
            if (!topBar && !BOTTOM_TABS.equals(entry)) return offset;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady()) return offset;
            if (topBar ? !keptEntry(entry) : !keptUnderSeeThrough()) return offset;
            HookStatus.bound(FAMILY, topBar ? "top bar kept" : "tab bar kept see-through");
            if (offTheFeed) {
                HookStatus.counted(FAMILY, topBar ? TOP_BAR_LET_GO : BAR_LET_GO);
                return offset;
            }
            HookStatus.counted(FAMILY, topBar ? TOP_BAR_HELD : BAR_HELD);
            return 0;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "top bar kept", failure);
            return offset;
        }
    }

    /**
     * The hook beside {@link #topBarOffset} in the same moves, with how far out of sight the move
     * takes the entry, 0 to 1. Facebook fades some entries by it as they go (an entry over a
     * see-through navigation bar, and one part of the top bar on some accounts), which a held
     * distance doesn't stop. A kept top bar gets 0, so it stays fully drawn, and so does the bottom
     * bar's entry for a kept see-through bar. So does a see-through top bar sliding away: at the top
     * of the feed its fills keep Facebook's color over the list's empty padding, and the fade let the
     * page's darker background through them as a strip until the bar was gone (#588).
     */
    public static float topBarFade(@Nullable String entry, float hidden) {
        try {
            noteTopEntry(entry);
            if (hidden == 0f) return hidden;
            boolean topBar = APP_HEADER.equals(entry) || TITLE_AND_TABS.equals(entry);
            if (!topBar && !BOTTOM_TABS.equals(entry)) return hidden;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || offTheFeed) return hidden;
            boolean kept = topBar ? keptEntry(entry) : keptUnderSeeThrough();
            boolean seeThrough = topBar && !kept && TranslucentBars.on();
            if (!kept && !seeThrough) return hidden;
            HookStatus.bound(FAMILY, topBar ? "top bar kept drawn" : "tab bar kept see-through");
            if (topBar) HookStatus.counted(FAMILY, seeThrough ? SEE_THROUGH_UNFADED : TOP_BAR_UNFADED);
            return 0f;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "top bar kept drawn", failure);
            return hidden;
        }
    }

    /**
     * The tab pager's padding call as the main screen starts. Facebook's padding is set first,
     * always. With the bar staying put, that's the bar's height, but on a phone drawing under its
     * navigation bar the bar's holder covers the navigation bar too, so the bottom of each page, a
     * reel's progress bar with it, sat behind the tab bar. For a kept bar the pager then adds that
     * overlap each time it's laid out with Facebook's padding, and leaves any other padding alone.
     * One listener per pager, however often Facebook sets it up. A kept see-through bar's pages run
     * under it by design, so they get no listener either.
     */
    public static void padsPager(@Nullable View pager, int left, int top, int right, int bottom) {
        if (pager == null) return;
        pager.setPadding(left, top, right, bottom);
        try {
            HookStatus.invoked(FAMILY);
            if (bottom <= 0 || !Utils.settingsReady() || Settings.TAB_BAR_SCROLL_AWAY.get() || !Settings.KEEP_TAB_BAR.get()) return;
            if (Settings.TRANSLUCENT_BARS.get()) return;
            HookStatus.bound(FAMILY, "tab bar kept pages");
            ClearsNavigationBar listening;
            synchronized (CLEARED_PAGERS) {
                listening = CLEARED_PAGERS.get(pager);
                if (listening == null) {
                    listening = new ClearsNavigationBar(bottom);
                    CLEARED_PAGERS.put(pager, listening);
                    pager.addOnLayoutChangeListener(listening);
                }
            }
            listening.facebooks = bottom;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "tab bar kept pages", failure);
        }
    }

    /** The pagers given a listener, so a second set-up doesn't add another. */
    static final Map<View, ClearsNavigationBar> CLEARED_PAGERS = new WeakHashMap<>();

    /**
     * The bottom padding a kept bar's pager wants: [facebooks], plus as much of the navigation bar
     * as the pager reaches under, with the pager ending at [pagerBottom] in a window [windowBottom]
     * tall. With the bar hidden on the Reels tab ([barGone], {@link ReelsTabBarHidden}) only the
     * navigation bar's part: Facebook's padding is the bar's, for every tab, and stayed behind as a
     * black band across the bottom of the Reels page (#646). -1 leaves [current] alone, as Facebook
     * set it to something other than its own or [ours].
     */
    static int keptPadding(int current, int facebooks, int ours, int pagerBottom, int windowBottom, int navigationBar,
                           boolean barGone) {
        if (current != facebooks && current != ours) return -1;
        int under = navigationBar <= 0 ? 0 : Math.max(0, Math.min(navigationBar, pagerBottom - (windowBottom - navigationBar)));
        return (barGone ? 0 : facebooks) + under;
    }

    /**
     * Pads every kept bar's pager for the bar as it is now, at once: called as the Reels tab's bar
     * goes or comes back ({@link ReelsTabBarHidden#tabShown}), which lays nothing out that the pager
     * would hear. Never throws.
     */
    static void refitPagers() {
        try {
            List<Map.Entry<View, ClearsNavigationBar>> pagers;
            synchronized (CLEARED_PAGERS) {
                if (CLEARED_PAGERS.isEmpty()) return;
                pagers = new ArrayList<>(CLEARED_PAGERS.entrySet());
            }
            for (Map.Entry<View, ClearsNavigationBar> entry : pagers) {
                View pager = entry.getKey();
                if (pager != null) entry.getValue().refit(pager, true);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "tab bar kept pages", failure);
        }
    }

    static final class ClearsNavigationBar implements View.OnLayoutChangeListener {
        private volatile int facebooks;
        private int ours = -1;

        ClearsNavigationBar(int facebooks) {
            this.facebooks = facebooks;
        }

        @Override
        public void onLayoutChange(View pager, int left, int top, int right, int bottom,
                                   int oldLeft, int oldTop, int oldRight, int oldBottom) {
            // Not in the middle of this layout: the padding change asks for the next one.
            refit(pager, false);
        }

        /** Pads [pager] for the bar as it is now, [now] or on the next frame. */
        void refit(View pager, boolean now) {
            try {
                WindowInsets insets = ReelsTabBarHidden.insetsForTests;
                if (insets == null) insets = pager.getRootWindowInsets();
                if (insets == null) return;
                int[] at = new int[2];
                pager.getLocationInWindow(at);
                int current = pager.getPaddingBottom();
                int facebooks = this.facebooks;
                boolean gone = ReelsTabBarHidden.barGone();
                int wanted = keptPadding(current, facebooks, ours, at[1] + pager.getHeight(),
                        pager.getRootView().getHeight(), RoundedTabBar.navigationBottom(insets), gone);
                // A padding of Facebook's own for another kind of page stays, and the overlap comes
                // back once Facebook puts the bar's padding back.
                if (wanted < 0 || wanted == current) return;
                ours = wanted;
                Runnable pad = () -> {
                    if (pager.getPaddingBottom() != current) return;
                    pager.setPadding(pager.getPaddingLeft(), pager.getPaddingTop(), pager.getPaddingRight(), wanted);
                    if (gone) {
                        HookStatus.counted(FAMILY, ReelsTabBarHidden.UNPADDED);
                        Logger.printDebug(() -> "Reels tab bar: the tab pages keep " + wanted
                                + " for the navigation bar, not Facebook's " + facebooks + " for the bar");
                    } else if (wanted != facebooks) {
                        HookStatus.counted(FAMILY, PAGES_CLEARED);
                    }
                };
                if (now) pad.run();
                else pager.post(pad);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "tab bar kept pages", failure);
                pager.removeOnLayoutChangeListener(this);
            }
        }
    }
}
