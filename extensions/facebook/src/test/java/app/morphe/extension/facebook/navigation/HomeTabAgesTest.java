/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.view.View;
import android.widget.ListView;

import com.facebook.feed.tab.FeedTab;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

import java.util.Map;

import app.morphe.extension.facebook.feed.PostAge;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.HushfacebookPreferenceFragment;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.PatchFamilyForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10nTablesForTests;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hold the Home tab to pick a post age (#669): with the switch on and Hide posts by words in the
 * build, a long press on the Home tab lists Hide posts older than's ages over the feed, the one in
 * use checked, and takes the press. A pick saves the age, names it in a toast and, when it changed,
 * taps Home so Facebook takes the feed to the top and loads it again. With Hold the Home tab for
 * Hushfacebook settings on too, the list's last row opens the settings. The presses go through
 * {@link ProfileTabHold#held} the way the patched tab bar listener sends them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class HomeTabAgesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String[] LANGUAGES = {"ar", "bg", "de", "es", "fr", "in", "it", "ko", "pl", "pt-rbr", "ru",
            "th", "tr", "vi", "zh-rcn", "zh-rtw"};

    private ActivityController<Activity> main;

    /** Long presses Facebook's own handling of the tab got, after the hook let them through. */
    private int facebooksPresses;

    /** Taps Facebook's own handling of the tab got. */
    private int facebooksTaps;

    @Before
    public void start() {
        HookStatus.clear();
        ShadowToast.reset();
        PatchFamilyForTests.carry(PatchFamily.BOTTOM_TAB_BAR, PatchFamily.POST_WORDS);
        main = Robolectric.buildActivity(Activity.class).setup();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        PatchFamilyForTests.reset();
        Settings.HOME_TAB_POST_AGE.resetToDefault();
        Settings.HOME_TAB_SETTINGS.resetToDefault();
        Settings.HIDE_POSTS_OLDER_THAN.resetToDefault();
        main.pause().stop().destroy();
        HookStatus.clear();
    }

    /** The Home tab in the main screen: the tab bar's long-click listener, the hook first, and Facebook's tap. */
    private View home() {
        View tab = new View(main.get());
        Object tag = new FeedTab();
        tab.setOnLongClickListener(view -> {
            if (ProfileTabHold.held(view, tag)) return true;
            facebooksPresses++;
            return true;
        });
        tab.setOnClickListener(view -> facebooksTaps++);
        return tab;
    }

    /** The list a long press showed, or null when none is showing. */
    private static AlertDialog shownList() {
        ShadowLooper.idleMainLooper();
        Dialog latest = ShadowDialog.getLatestDialog();
        return latest instanceof AlertDialog && latest.isShowing() ? (AlertDialog) latest : null;
    }

    private Object settingsScreen() {
        ShadowLooper.idleMainLooper();
        main.get().getFragmentManager().executePendingTransactions();
        return main.get().getFragmentManager().findFragmentByTag("hushfacebook_settings");
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return null;
    }

    private static void pick(AlertDialog list, int row) {
        list.getListView().performItemClick(null, row, 0);
        ShadowLooper.idleMainLooper();
    }

    @Test
    public void startsOffAndBelongsToTheTabBarSwitches() {
        assertFalse("it starts off", Settings.HOME_TAB_POST_AGE.get());
        assertFalse("a change shows on the next press", Settings.HOME_TAB_POST_AGE.rebootApp);
        assertTrue(PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.HOME_TAB_POST_AGE));
    }

    @Test
    public void offTheHoldIsFacebooks() {
        assertTrue(home().performLongClick());
        assertEquals("Facebook's own long press ran", 1, facebooksPresses);
        assertNull("no list showed", shownList());
    }

    @Test
    public void onTheHoldListsTheAgesWithTheOneInUseChecked() {
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.ONE_DAY);
        Settings.HOME_TAB_POST_AGE.save(true);
        assertTrue(home().performLongClick());
        assertEquals("Facebook's own long press didn't run", 0, facebooksPresses);
        AlertDialog list = shownList();
        assertNotNull("the ages are listed", list);
        ListView rows = list.getListView();
        PostAge[] ages = PostAge.values();
        assertEquals("one row per age and nothing else", ages.length, rows.getAdapter().getCount());
        for (int i = 0; i < ages.length; i++) {
            assertEquals(HushfacebookPreferenceFragment.postAgeLabel(ages[i]), String.valueOf(rows.getAdapter().getItem(i)));
        }
        assertEquals("the age in use is checked", PostAge.ONE_DAY.ordinal(), rows.getCheckedItemPosition());
        assertNull("nothing opened under it", settingsScreen());
        String line = statusLine();
        assertTrue(line, line != null && line.contains(HomeTabAges.SHOWN + " 1"));
    }

    @Test
    public void aPickSavesTheAgeNamesItAndTapsHome() {
        Settings.HOME_TAB_POST_AGE.save(true);
        View home = home();
        assertTrue(home.performLongClick());
        AlertDialog list = shownList();
        assertNotNull(list);
        pick(list, PostAge.THREE_DAYS.ordinal());
        assertEquals(PostAge.THREE_DAYS, Settings.HIDE_POSTS_OLDER_THAN.get());
        assertFalse("the list closed", list.isShowing());
        assertEquals("Post age: 3 days", ShadowToast.getTextOfLatestToast());
        assertEquals("Home was tapped once so Facebook loads it again", 1, facebooksTaps);
        String line = statusLine();
        assertTrue(line, line != null && line.contains(HomeTabAges.PICKED + " 1"));

        ShadowToast.reset();
        assertTrue(home.performLongClick());
        list = shownList();
        assertNotNull(list);
        assertEquals("the new age is the one checked", PostAge.THREE_DAYS.ordinal(), list.getListView().getCheckedItemPosition());
        pick(list, PostAge.OFF.ordinal());
        assertEquals(PostAge.OFF, Settings.HIDE_POSTS_OLDER_THAN.get());
        assertEquals("Post age: Off", ShadowToast.getTextOfLatestToast());
        assertEquals(2, facebooksTaps);
    }

    @Test
    public void pickingTheAgeInUseLeavesHomeWhereItIs() {
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.ONE_WEEK);
        Settings.HOME_TAB_POST_AGE.save(true);
        assertTrue(home().performLongClick());
        AlertDialog list = shownList();
        assertNotNull(list);
        pick(list, PostAge.ONE_WEEK.ordinal());
        assertEquals(PostAge.ONE_WEEK, Settings.HIDE_POSTS_OLDER_THAN.get());
        assertEquals("Post age: 1 week", ShadowToast.getTextOfLatestToast());
        assertEquals("nothing changed, so Home isn't tapped", 0, facebooksTaps);
    }

    @Test
    public void withTheSettingsSwitchTheListEndsWithTheSettings() {
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.TWELVE_HOURS);
        Settings.HOME_TAB_POST_AGE.save(true);
        Settings.HOME_TAB_SETTINGS.save(true);
        assertTrue(home().performLongClick());
        assertNull("the list comes first, not the settings", settingsScreen());
        AlertDialog list = shownList();
        assertNotNull(list);
        int last = PostAge.values().length;
        assertEquals(last + 1, list.getListView().getAdapter().getCount());
        assertEquals("Hushfacebook settings", String.valueOf(list.getListView().getAdapter().getItem(last)));
        pick(list, last);
        assertNotNull("the last row opened the settings", settingsScreen());
        assertEquals("the age stays", PostAge.TWELVE_HOURS, Settings.HIDE_POSTS_OLDER_THAN.get());
        assertEquals("Home isn't tapped", 0, facebooksTaps);
        assertNull("no toast", ShadowToast.getLatestToast());
        String line = statusLine();
        assertTrue(line, line != null && line.contains(HomeTabHold.OPENED + " 1"));
    }

    @Test
    public void withoutHidePostsByWordsTheHoldIsTheSettingsSwitchs() {
        PatchFamilyForTests.carry(PatchFamily.BOTTOM_TAB_BAR);
        Settings.HOME_TAB_POST_AGE.save(true);
        assertTrue(home().performLongClick());
        assertEquals("with the settings switch off, the press is Facebook's", 1, facebooksPresses);
        assertNull("no list showed", shownList());

        Settings.HOME_TAB_SETTINGS.save(true);
        assertTrue(home().performLongClick());
        assertEquals(1, facebooksPresses);
        assertNull("no list showed", shownList());
        assertNotNull("the settings opened as before", settingsScreen());
    }

    @Test
    public void outsideAnActivityThePressIsFacebooks() {
        Settings.HOME_TAB_POST_AGE.save(true);
        View loose = new View(main.get().getApplicationContext());
        assertFalse(ProfileTabHold.held(loose, new FeedTab()));
        assertNull("no list showed", shownList());
    }

    @Test
    public void pausedThePressIsFacebooks() {
        Settings.HOME_TAB_POST_AGE.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " took the press",
                    ProfileTabHold.held(home(), new FeedTab()));
            PauseForTests.resume();
        }
        assertNull("no list showed", shownList());
    }

    /** Every pick's toast fits two lines of the S22's width in every language Hushfacebook carries. */
    @Test
    public void everyPicksToastFitsTwoShortLinesInEveryLanguage() {
        for (PostAge age : PostAge.values()) {
            String label = HushfacebookPreferenceFragment.postAgeLabel(age);
            assertTrue(label, lines(String.format("Post age: %1$s", label)) <= 2);
            for (String language : LANGUAGES) {
                Map<String, String> table = L10nTablesForTests.of(language);
                String format = table.get("Post age: %1$s");
                String translated = table.get(label);
                assertNotNull(language + " has no toast", format);
                assertNotNull(language + " has no " + label, translated);
                String toast = String.format(format, translated);
                assertTrue(language + ": " + toast, lines(toast) <= 2);
            }
        }
    }

    /**
     * How many lines [text] takes wrapped to 28 columns: at spaces, and between letters in Thai,
     * Chinese, Japanese and Korean text or a word too long for a line. Those wide letters take two
     * columns and Thai's marks above and below a letter none.
     */
    static int lines(String text) {
        int lines = 1;
        int used = 0;
        for (String word : text.split(" ")) {
            int width = width(word);
            int needed = (used == 0 ? 0 : 1) + width;
            if (used + needed <= 28) {
                used += needed;
                continue;
            }
            if (!breaksBetweenLetters(word) && width <= 28) {
                lines++;
                used = width;
                continue;
            }
            if (used > 0) used++;
            for (int at = 0; at < word.length(); ) {
                int letter = word.codePointAt(at);
                int columns = columns(letter);
                if (used + columns > 28) {
                    lines++;
                    used = 0;
                }
                used += columns;
                at += Character.charCount(letter);
            }
        }
        return lines;
    }

    private static int width(String word) {
        int width = 0;
        for (int at = 0; at < word.length(); ) {
            int letter = word.codePointAt(at);
            width += columns(letter);
            at += Character.charCount(letter);
        }
        return width;
    }

    private static int columns(int letter) {
        if (Character.getType(letter) == Character.NON_SPACING_MARK) return 0;
        Character.UnicodeScript script = Character.UnicodeScript.of(letter);
        if (script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HANGUL
                || script == Character.UnicodeScript.HIRAGANA || script == Character.UnicodeScript.KATAKANA) return 2;
        return 1;
    }

    private static boolean breaksBetweenLetters(String word) {
        for (int at = 0; at < word.length(); ) {
            int letter = word.codePointAt(at);
            Character.UnicodeScript script = Character.UnicodeScript.of(letter);
            if (script == Character.UnicodeScript.THAI || script == Character.UnicodeScript.HAN
                    || script == Character.UnicodeScript.HIRAGANA || script == Character.UnicodeScript.KATAKANA) return true;
            at += Character.charCount(letter);
        }
        return false;
    }
}
