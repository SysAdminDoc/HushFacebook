/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.time.Duration;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Search tab (#706): with the switch on, every read of Facebook's Search tab flag answers yes and is
 * counted, and Home's top bar loses its search button. Off or paused, the flag reads Facebook's
 * answer and the button stays.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SearchTabTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
        SearchTab.forgetLogged();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.SEARCH_TAB.resetToDefault();
        Settings.SEARCH_TAB_KEYBOARD_ON_TAP.resetToDefault();
        Settings.SEARCH_TAB_CLASSIC_ICON.resetToDefault();
        SearchTab.exited(screen);
        HookStatus.clear();
        SearchTab.forgetLogged();
    }

    /** Stands in for the Search tab's GraphSearchFragment: Fragment's getView() keeps its name. */
    public static final class SearchScreen {
        final View view;

        SearchScreen(View view) {
            this.view = view;
        }

        public View getView() {
            return view;
        }
    }

    /** Stands in for Facebook's icon enum, the names kept. */
    enum Icon { GEN_AI_MAGNIFYING_GLASS, MAGNIFYING_GLASS }

    private SearchScreen screen;
    private EditText box;

    /** The Search tab's screen in an activity, its search box in the top of its view. */
    private void openScreen() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout view = new FrameLayout(activity);
        box = new EditText(activity);
        view.addView(box, 600, 120);
        activity.setContentView(view);
        screen = new SearchScreen(view);
    }

    private boolean keyboardUp() {
        InputMethodManager keyboard = (InputMethodManager) box.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        return box.hasFocus() && shadowOf(keyboard).isSoftInputVisible();
    }

    private static void idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1000));
    }

    /** #721: Facebook raised the keyboard the first time the tab opened only. With the switch on it comes up on every entry. */
    @Test
    public void eachEntryToTheSearchTabPutsTheCursorInTheSearchBox() {
        Settings.SEARCH_TAB.save(true);
        openScreen();
        SearchTab.entered(screen);
        idle();
        assertTrue("entering the tab left the keyboard down", keyboardUp());
        SearchTab.exited(screen);
        box.clearFocus();
        InputMethodManager keyboard = (InputMethodManager) box.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        keyboard.hideSoftInputFromWindow(box.getWindowToken(), 0);
        assertFalse(keyboardUp());
        SearchTab.entered(screen);
        idle();
        assertTrue("going back to the tab left the keyboard down", keyboardUp());
    }

    /** #721: with Keyboard on a second tap, opening the tab only opens it, and a tap on the open tab raises the keyboard. */
    @Test
    public void withKeyboardOnASecondTapOnlyATapOnTheOpenTabRaisesIt() {
        Settings.SEARCH_TAB.save(true);
        assertFalse(Settings.SEARCH_TAB_KEYBOARD_ON_TAP.defaultValue);
        Settings.SEARCH_TAB_KEYBOARD_ON_TAP.save(true);
        Intent intent = new Intent();
        SearchTab.tabIntent(intent);
        assertTrue("the tab's screen still raises the keyboard as it's made", intent.getBooleanExtra("hide_keyboard", false));
        openScreen();
        com.facebook.search.tab.SearchTab tab = new com.facebook.search.tab.SearchTab();
        SearchTab.tapped(tab);
        SearchTab.entered(screen);
        idle();
        assertFalse("the first tap raised the keyboard", keyboardUp());
        SearchTab.tapped(new Object());
        idle();
        assertFalse("a tap on another tab raised it", keyboardUp());
        SearchTab.tapped(tab);
        idle();
        assertTrue("a second tap on the open tab left the keyboard down", keyboardUp());

        Settings.SEARCH_TAB_KEYBOARD_ON_TAP.save(false);
        Intent plain = new Intent();
        SearchTab.tabIntent(plain);
        assertFalse(plain.hasExtra("hide_keyboard"));
    }

    @Test
    public void offOrPausedTheTabsKeyboardIsFacebooks() {
        openScreen();
        Settings.SEARCH_TAB_KEYBOARD_ON_TAP.save(true);
        Intent intent = new Intent();
        SearchTab.tabIntent(intent);
        assertFalse(intent.hasExtra("hide_keyboard"));
        SearchTab.entered(screen);
        SearchTab.tapped(new com.facebook.search.tab.SearchTab());
        idle();
        assertFalse(keyboardUp());
    }

    /** #721: Classic search icon gives the tab the top bar's plain magnifying glass. */
    @Test
    public void classicSearchIconSwapsTheTabsIcon() {
        assertSame("the icon changed with the switch off", Icon.GEN_AI_MAGNIFYING_GLASS, SearchTab.icon(Icon.GEN_AI_MAGNIFYING_GLASS));
        Settings.SEARCH_TAB.save(true);
        assertSame(Icon.GEN_AI_MAGNIFYING_GLASS, SearchTab.icon(Icon.GEN_AI_MAGNIFYING_GLASS));
        assertFalse(Settings.SEARCH_TAB_CLASSIC_ICON.defaultValue);
        Settings.SEARCH_TAB_CLASSIC_ICON.save(true);
        assertSame("the tab kept Facebook's newer icon", Icon.MAGNIFYING_GLASS, SearchTab.icon(Icon.GEN_AI_MAGNIFYING_GLASS));
        assertNull(SearchTab.icon(null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(Icon.GEN_AI_MAGNIFYING_GLASS, SearchTab.icon(Icon.GEN_AI_MAGNIFYING_GLASS));
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return null;
    }

    @Test
    public void offTheFlagReadsFacebooksAnswer() {
        assertFalse("the switch starts on", Settings.SEARCH_TAB.get());
        assertFalse(SearchTab.flag(0));
        assertTrue("Facebook's yes was turned into a no", SearchTab.flag(1));
        String line = statusLine();
        assertNotNull(line);
        assertFalse("a read was counted with the switch off: " + line, line.contains(SearchTab.TURNED_ON));
    }

    @Test
    public void onEveryReadAnswersYes() {
        Settings.SEARCH_TAB.save(true);
        assertTrue(SearchTab.flag(0));
        assertTrue(SearchTab.flag(1));
        String line = statusLine();
        assertNotNull(line);
        assertTrue("the reads weren't counted: " + line, line.contains(SearchTab.TURNED_ON + " 2"));
    }

    @Test
    public void pausedTheFlagReadsFacebooksAnswer() {
        Settings.SEARCH_TAB.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " turned the flag on", SearchTab.flag(0));
            PauseForTests.resume();
        }
    }

    @Test
    public void onHomesTopBarSearchButtonGoes() {
        View classic = new View(RuntimeEnvironment.getApplication());
        TopBarButtons.searchButton(classic);
        assertEquals("the button went with the switch off", View.VISIBLE, classic.getVisibility());

        Settings.SEARCH_TAB.save(true);
        View home = new View(RuntimeEnvironment.getApplication());
        TopBarButtons.searchButton(home);
        assertEquals("Home's classic bar kept its search button", View.GONE, home.getVisibility());
        View newer = new View(RuntimeEnvironment.getApplication());
        TopBarButtons.barSearchButton(newer, "NewsFeedFragment");
        assertEquals("Home's newer bar kept its search button", View.GONE, newer.getVisibility());
        View marketplace = new View(RuntimeEnvironment.getApplication());
        TopBarButtons.barSearchButton(marketplace, "MarketplaceHomeFragment");
        assertEquals("another screen's bar lost its search button", View.VISIBLE, marketplace.getVisibility());
    }
}
