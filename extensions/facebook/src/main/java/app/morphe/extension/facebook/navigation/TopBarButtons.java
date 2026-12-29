/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.search.PictureSearch;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The home top bar's optional hides: the Messenger button, the count on it and the Facebook logo
 * (#181), the Create (+) button (#257) and the search button (#321). The patch calls each hook
 * where Facebook builds the thing it hides.
 *
 * <ul>
 *   <li>{@link #messengerButton} runs right after the bar adds the Messenger button. With the
 *       switch on the button is set to GONE, which takes it out of the bar's layout, so the buttons
 *       beside it close up.
 *   <li>{@link #messengerCount} runs first in the two methods that put an unread count on the
 *       button. With the switch on the count is 0, which Facebook draws as no badge.
 *   <li>{@link #facebookLogo} runs right after the bar builds the logo. With the switch on the
 *       logo is drawn fully transparent. It keeps its size and its touch listener, so the empty
 *       spot still opens Hushfacebook settings on a long press. With Hide the top bar on (#781) the
 *       same hook takes the whole bar away once the logo is in a window ({@link #hideTopBar}).
 *   <li>{@link #createButton} runs right after the bar adds the Create button, and sets it GONE
 *       like the Messenger button.
 *   <li>{@link #searchButton} runs right after the bar adds the search button (#321), and
 *       {@link #barSearchButton} right after the newer bar makes it, and on Home's bar they set it
 *       GONE the same way. A kept button gets the Google Lens long press of {@link PictureSearch}
 *       while that switch is on (#245).
 * </ul>
 *
 * <p>Some accounts get the newer bar instead, where every button is a glyph the bar makes from a
 * named spec. There {@link #barButton} runs as each glyph is made: it hides the one named
 * "trep-composer-button" (Create) and keeps the one named "messenger", and {@link #barButtonCount}
 * runs first in that glyph class's count setters, which every glyph of the bar shares, so only the
 * kept one loses its count. It also runs right before the bar's count observer hands a glyph its
 * count, because that observer words the glyph's TalkBack label ("Messaging, 15 unread messages")
 * from the same number.
 *
 * <p>Others get the bar drawn as a Litho component. There {@link #barSpecCount} runs where the
 * render has a button's count, so the Messenger spec's label and dot get 0, and {@link #barSpecKey}
 * keeps that spec's badge store key. Its numeric badge reads the store by that key on its own, and
 * each of those reads goes through {@link #barBadgeCount}.
 *
 * <p>Off, paused, before the settings are ready, or when anything here fails, Facebook's own
 * buttons, count and logo are left alone. The buttons and logo are built as the main screen
 * starts, so those switches show after a restart. The count switch shows with the next count.
 */
public final class TopBarButtons {
    /** Counted under the patch's name each time one of the three is hidden. */
    static final String BUTTON_HIDDEN = "Messenger button hidden";
    static final String COUNT_HIDDEN = "Messenger count hidden";
    static final String LOGO_HIDDEN = "Facebook logo hidden";
    static final String CREATE_HIDDEN = "Create button hidden";
    static final String SEARCH_HIDDEN = "Search button hidden";
    /** Counted each time Hide the top bar takes Home's top bar away (#781). */
    static final String TOP_BAR_HIDDEN = "Top bar hidden";
    /** Counted each time Hide the top bar leaves the bar because a button of Facebook's other than Menu is in it. */
    static final String TOP_BAR_KEPT = "Top bar kept, another button is in it";
    /** Menu's button in Home's row on 591, by its class name, which Litho keeps. */
    private static final String MENU_BUTTON = "com.facebook.litho.LithoView";

    /** The newer bar's spec name for the Messenger button, which Badge and logo colors goes by too. */
    public static final String MESSENGER_SPEC = "messenger";

    /** The newer bar's spec name for the Create button. */
    static final String CREATE_SPEC = "trep-composer-button";

    /** The screen name the home feed's top bar gives the newer bar inside it. */
    static final String HOME_BAR_SCREEN = "NewsFeedFragment";

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    /** The newer bar's Messenger glyphs. Weak, so a rebuilt bar lets the old ones go. */
    private static final Set<View> BAR_MESSENGER_BUTTONS = Collections.newSetFromMap(new WeakHashMap<>());

    /** The classic bar's Messenger buttons, kept the same way for Share to Facebook chats to press (#568). */
    private static final Set<View> CLASSIC_MESSENGER_BUTTONS = Collections.newSetFromMap(new WeakHashMap<>());

    /** The Litho bar's badge store keys for its Messenger button. Weak, so a dropped key goes. */
    private static final Set<Object> BAR_MESSENGER_KEYS = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * The Messenger, Create and search buttons the hooks have seen, shown or hidden, weakly. Hide the
     * top bar finds the bar's row by them and knows them from anything else in it, such as Menu.
     */
    private static final Set<View> BAR_ITEMS = Collections.newSetFromMap(new WeakHashMap<>());

    /** The part of Home's top bar Hide the top bar took away, weakly, and its height then (0 before it was laid out). */
    private static volatile WeakReference<View> hiddenBar = new WeakReference<>(null);
    private static volatile int hiddenBarHeight;

    /** How deep a part of the bar is looked through for the tab bar. */
    private static final int TAB_BAR_LEVELS = 12;

    private TopBarButtons() {
    }

    /** Forgets the top bar hidden here and the buttons seen, for a test that builds a new one. */
    static void forgetTopBar() {
        hiddenBar = new WeakReference<>(null);
        hiddenBarHeight = 0;
        synchronized (BAR_ITEMS) {
            BAR_ITEMS.clear();
        }
    }

    private static void remember(@Nullable View button) {
        if (button == null) return;
        synchronized (BAR_ITEMS) {
            BAR_ITEMS.add(button);
        }
    }

    /** Injection point, after the bar adds the Messenger button. Never throws. */
    public static void messengerButton(View button) {
        try {
            HookStatus.invoked(FAMILY);
            if (button != null) {
                synchronized (CLASSIC_MESSENGER_BUTTONS) {
                    CLASSIC_MESSENGER_BUTTONS.add(button);
                }
            }
            remember(button);
            hideButton(button);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Messenger button", failure);
        }
    }

    /**
     * The Messenger button on screen in [activity]'s top bar, the newer bar's or the classic one's,
     * or null while there's none: hidden, not built yet, or on a tab whose bar has none. The Litho
     * bar keeps no view of its own for it, so it never has one. Share to Facebook chats presses it
     * to open Chats (#568).
     */
    @Nullable
    public static View messengerButtonIn(Activity activity) {
        View screen = activity.getWindow().getDecorView();
        View found = shownIn(BAR_MESSENGER_BUTTONS, screen);
        return found != null ? found : shownIn(CLASSIC_MESSENGER_BUTTONS, screen);
    }

    @Nullable
    private static View shownIn(Set<View> buttons, View screen) {
        synchronized (buttons) {
            for (View button : buttons) {
                if (button.isAttachedToWindow() && button.isShown() && button.getRootView() == screen) return button;
            }
        }
        return null;
    }

    /**
     * Injection point, right after the newer bar makes a button's glyph from its spec, before the
     * glyph gets its first count. Hides the one named {@link #CREATE_SPEC}, and keeps and hides the
     * one named {@link #MESSENGER_SPEC}. Never throws.
     */
    public static void barButton(View button, String name) {
        try {
            HookStatus.invoked(FAMILY);
            if (button == null) return;
            if (CREATE_SPEC.equals(name) || MESSENGER_SPEC.equals(name)) remember(button);
            if (CREATE_SPEC.equals(name)) {
                hideCreate(button);
                return;
            }
            if (!MESSENGER_SPEC.equals(name)) return;
            synchronized (BAR_MESSENGER_BUTTONS) {
                BAR_MESSENGER_BUTTONS.add(button);
            }
            hideButton(button);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Messenger button", failure);
        }
    }

    private static void hideButton(View button) {
        if (button == null || !Utils.settingsReady() || !Settings.HIDE_MESSENGER_BUTTON.get()) return;
        button.setVisibility(View.GONE);
        HookStatus.bound(FAMILY, "Messenger button");
        HookStatus.counted(FAMILY, BUTTON_HIDDEN);
        Logger.printDebug(() -> "Top bar: hid the Messenger button");
    }

    /** Injection point, after the bar adds the Create button. Never throws. */
    public static void createButton(View button) {
        try {
            HookStatus.invoked(FAMILY);
            remember(button);
            hideCreate(button);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Create button", failure);
        }
    }

    private static void hideCreate(View button) {
        if (button == null || !Utils.settingsReady() || !Settings.HIDE_CREATE_BUTTON.get()) return;
        button.setVisibility(View.GONE);
        HookStatus.bound(FAMILY, "Create button");
        HookStatus.counted(FAMILY, CREATE_HIDDEN);
        Logger.printDebug(() -> "Top bar: hid the Create button");
    }

    /** Injection point, after the classic bar adds the search button. That bar is only ever Home's. */
    public static void searchButton(View button) {
        searchButton(button, true);
    }

    /**
     * Injection point, after the newer bar makes its search button, with the name of the screen the
     * bar is for. Marketplace and other screens build their top bars from the same class, and their
     * search stays when Home's is hidden.
     */
    public static void barSearchButton(View button, String screen) {
        searchButton(button, HOME_BAR_SCREEN.equals(screen));
    }

    /**
     * Hides a search button of Home's bar, or with Search with a picture on gives any kept one the
     * long press that opens Google Lens (#245). Never throws.
     */
    private static void searchButton(View button, boolean onHome) {
        try {
            HookStatus.invoked(FAMILY);
            if (onHome) remember(button);
            if (button == null || !Utils.settingsReady()) return;
            // With Search tab on, search is a tab, so Home's top bar drops its button too (#706).
            if (!onHome || !(Settings.HIDE_SEARCH_BUTTON.get() || Settings.SEARCH_TAB.get())) {
                if (Settings.SEARCH_WITH_PICTURE.get()) PictureSearch.attach(button);
                return;
            }
            button.setVisibility(View.GONE);
            HookStatus.bound(FAMILY, "Search button");
            HookStatus.counted(FAMILY, SEARCH_HIDDEN);
            Logger.printDebug(() -> "Top bar: hid the search button");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Search button", failure);
        }
    }

    /**
     * Injection point, first thing in each count setter of the newer bar's glyph class, and right
     * before a call to one that is followed by a label worded from the same count. The count to
     * show: {@link #messengerCount}'s answer for a kept Messenger glyph, the given count for any
     * other glyph. Never throws.
     */
    public static int barButtonCount(View button, int count) {
        try {
            if (count == 0) return 0;
            synchronized (BAR_MESSENGER_BUTTONS) {
                if (!BAR_MESSENGER_BUTTONS.contains(button)) return count;
            }
            return messengerCount(count);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Messenger count", failure);
            return count;
        }
    }

    /**
     * Injection point, where the Litho bar has a button's unread count, read off the badge store or
     * the spec, before it words the label and picks the badge from it. The count to show:
     * {@link #messengerCount}'s answer for the button spec named {@link #MESSENGER_SPEC}, the given
     * count for any other. Never throws.
     */
    public static int barSpecCount(String name, int count) {
        try {
            if (count == 0 || !MESSENGER_SPEC.equals(name)) return count;
            return messengerCount(count);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Messenger count", failure);
            return count;
        }
    }

    /**
     * Injection point, right after {@link #barSpecCount}, with the badge store key the Litho bar
     * hands the numeric badge. Keeps the one of the button spec named {@link #MESSENGER_SPEC}, switch
     * on or off, for {@link #barBadgeCount}. Never throws.
     */
    public static void barSpecKey(String name, Object key) {
        try {
            HookStatus.invoked(FAMILY);
            if (key == null || !MESSENGER_SPEC.equals(name)) return;
            synchronized (BAR_MESSENGER_KEYS) {
                BAR_MESSENGER_KEYS.add(key);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Messenger count", failure);
        }
    }

    /**
     * Injection point, wherever the Litho bar's numeric badge takes a count off the badge store by
     * its key: as it starts, as its key changes, and with each update the store posts. The count to
     * show: {@link #messengerCount}'s answer for a key {@link #barSpecKey} kept, the given count for
     * any other. Never throws.
     */
    public static int barBadgeCount(Object key, int count) {
        try {
            if (count == 0 || key == null) return count;
            synchronized (BAR_MESSENGER_KEYS) {
                if (!BAR_MESSENGER_KEYS.contains(key)) return count;
            }
            return messengerCount(count);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Messenger count", failure);
            return count;
        }
    }

    /**
     * Injection point, first thing in each method that sets the Messenger button's unread count.
     * The count to show: 0 while the switch is on, the given count otherwise. Never throws.
     */
    public static int messengerCount(int count) {
        try {
            HookStatus.invoked(FAMILY);
            if (count == 0 || !Utils.settingsReady() || !Settings.HIDE_MESSENGER_COUNT.get()) return count;
            HookStatus.bound(FAMILY, "Messenger count");
            HookStatus.counted(FAMILY, COUNT_HIDDEN);
            return 0;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Messenger count", failure);
            return count;
        }
    }

    /** Injection point, after the bar builds the Facebook logo. Never throws. */
    public static void facebookLogo(View logo) {
        try {
            HookStatus.invoked(FAMILY);
            if (logo == null || !Utils.settingsReady()) return;
            if (Settings.HIDE_TOP_BAR.get()) hideTopBarOnceShown(logo);
            if (!Settings.HIDE_FACEBOOK_LOGO.get()) return;
            // Alpha keeps the view's size and its long press. The image alpha also survives a later
            // drawable swap, such as the words or picture Home header text dresses the logo with.
            if (logo instanceof ImageView) {
                ((ImageView) logo).setImageAlpha(0);
            } else {
                logo.setAlpha(0f);
            }
            HookStatus.bound(FAMILY, "Facebook logo");
            HookStatus.counted(FAMILY, LOGO_HIDDEN);
            Logger.printDebug(() -> "Top bar: hid the Facebook logo");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Facebook logo", failure);
        }
    }

    /** Takes the top bar [logo] sits in away once the logo is in a window, where all its parents are. */
    private static void hideTopBarOnceShown(View logo) {
        if (logo.isAttachedToWindow()) {
            hideTopBar(logo);
            return;
        }
        logo.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View view) {
                view.removeOnAttachStateChangeListener(this);
                hideTopBar(view);
            }

            @Override
            public void onViewDetachedFromWindow(View view) {
            }
        });
    }

    /**
     * Hide the top bar (#781): with Messenger, search and the logo hidden, a blank strip stayed where
     * they were. From the logo, the bar's row is the nearest parent that also holds a Messenger,
     * Create or search button the hooks saw. Any other button of Facebook's in that row leaves the
     * bar where it is, since it would be out of reach, but Menu goes with the bar ({@link #isMenu}):
     * every other tab has it at the top. Otherwise the part that goes is
     * the row and each parent above it that holds nothing else, stopping below one holding the tab
     * bar: the whole entry over the pages with the tabs elsewhere (S22, 591), only the bar above them
     * with the tabs at the top. GONE takes it out of the layout, and {@link #pagesTopWithoutBar} takes
     * its room off the pages' padding. Off, paused or before the settings are ready the bar stays.
     * Hushfacebook settings still open from the app icon's shortcut. Never throws.
     */
    static void hideTopBar(View logo) {
        try {
            if (!Utils.settingsReady() || !Settings.HIDE_TOP_BAR.get()) return;
            List<View> items;
            synchronized (BAR_ITEMS) {
                items = new ArrayList<>(BAR_ITEMS);
            }
            ViewGroup row = rowOf(logo, items);
            if (row == null || foreignButtonIn(row, logo, items)) {
                HookStatus.counted(FAMILY, TOP_BAR_KEPT);
                boolean found = row != null;
                Logger.printDebug(() -> "Top bar: kept, " + (found ? "another button is in it" : "its buttons weren't found"));
                return;
            }
            View part = row;
            while (part.getParent() instanceof ViewGroup) {
                ViewGroup up = (ViewGroup) part.getParent();
                if (up.getId() == android.R.id.content || up.getChildCount() != 1
                        || GroupTabBar.tabBarIn(up, TAB_BAR_LEVELS) != null) break;
                part = up;
            }
            if (GroupTabBar.tabBarIn(part, TAB_BAR_LEVELS) != null) return;
            hiddenBarHeight = part.getHeight();
            hiddenBar = new WeakReference<>(part);
            part.setVisibility(View.GONE);
            HookStatus.bound(FAMILY, "top bar hidden");
            HookStatus.counted(FAMILY, TOP_BAR_HIDDEN);
            int height = hiddenBarHeight;
            Logger.printDebug(() -> "Top bar: hid it, " + height + " px");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "top bar hidden", failure);
        }
    }

    /** The nearest parent of [logo] that also holds one of [items], or null below the screen's content. */
    @Nullable
    private static ViewGroup rowOf(View logo, List<View> items) {
        for (ViewParent up = logo.getParent(); up instanceof ViewGroup; up = up.getParent()) {
            ViewGroup group = (ViewGroup) up;
            if (group.getId() == android.R.id.content) return null;
            for (View item : items) {
                if (item != null && holds(group, item)) return group;
            }
        }
        return null;
    }

    /** Whether a shown child of [row] that holds neither [logo], one of [items] nor Menu has something to tap. */
    private static boolean foreignButtonIn(ViewGroup row, View logo, List<View> items) {
        children:
        for (int index = 0; index < row.getChildCount(); index++) {
            View child = row.getChildAt(index);
            if (child.getVisibility() == View.GONE || holds(child, logo) || isMenu(child)) continue;
            for (View item : items) {
                if (item != null && holds(child, item)) continue children;
            }
            if (tappable(child)) return true;
        }
        return false;
    }

    /**
     * Whether [view], a child of Home's row, is Menu's button: on 591 the row's one LithoView, first
     * in it. Notifications, Profile and Reels each have Menu at the top of their page (S22, tabs at
     * the bottom), so it stays in reach with the bar gone, which is what #781 asked for. Litho sets
     * Menu's tap only as the bar is first laid out, after this runs, so a test of its tap missed it
     * and the bar went anyway; now that holds however late the bar's logo comes.
     */
    private static boolean isMenu(View view) {
        return MENU_BUTTON.equals(view.getClass().getName());
    }

    /** Whether [view] is [inner] or one of its parents. */
    private static boolean holds(View view, View inner) {
        for (View at = inner; at != null; at = at.getParent() instanceof View ? (View) at.getParent() : null) {
            if (at == view) return true;
        }
        return false;
    }

    /** Whether [view], or a shown view in it, takes a tap or a long press. */
    private static boolean tappable(View view) {
        if (view.getVisibility() == View.GONE) return false;
        if (view.isClickable() || view.isLongClickable()) return true;
        if (!(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            if (tappable(group.getChildAt(index))) return true;
        }
        return false;
    }

    /**
     * The top padding Facebook gives the pages, less the bar {@link #hideTopBar} took away: none with
     * the tabs elsewhere, since the bar was all of it, and the bar's height with the tabs at the top,
     * so the pages keep the tabs' room. [padding] itself while no bar is gone.
     */
    static int pagesTopWithoutBar(int padding, boolean tabsOnTop) {
        View bar = hiddenBar.get();
        if (bar == null || bar.getVisibility() != View.GONE) return padding;
        return tabsOnTop ? Math.max(0, padding - hiddenBarHeight) : 0;
    }
}
