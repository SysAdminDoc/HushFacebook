/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.Switch;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.ReopenSettingsAfterRestart;

/**
 * The settings' shared Hush look: the logo beside the name, the notice under it with Got it,
 * categories in five groups on cards with colored tiles, a page of its own per category with its
 * icon beside its name, Reset to defaults with Undo, pill switches and the green button that
 * applies changes waiting on a restart.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w390dp-h844dp-night-xhdpi")
// Legacy graphics report every typeface as regular, so a bold one needs the native mode.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SuppressWarnings("deprecation")
public class SettingsThemeTest {
    private static final String NOTICE = "hushfacebook_risk_notice";
    private static final String GOT_IT = "hushfacebook_risk_notice_got_it";
    private static final String DISMISSED = "hushfacebook_risk_notice_dismissed";
    private static final String RESTART_BAR = "hushfacebook_restart_bar";
    private static final String UNDO_BAR = "hushfacebook_undo_bar";
    private static final String RESET = "action_reset_page";
    private static final String SUSPENDED = "hushfacebook_account_suspended";
    private static final String SUSPENDED_HELP = "action_suspended_help";
    private static final String LIST_TOGGLE = "action_view_list";
    private static final String GRID_TOGGLE = "action_view_grid";
    private static final String OWN_PAGE = "hushfacebook_settings_category_own_page";

    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    private ActivityController<Activity> controller;
    private SettingsDialog dialog;
    private HushfacebookPreferenceFragment page;

    @Before public void open() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PauseForTests.resume();
        // A setting keeps its value for the whole sandbox, and an earlier class may have turned
        // either look off: this class tests them as they come.
        Settings.CATEGORY_OWN_PAGE.resetToDefault();
        Settings.DESCRIPTIONS_BEHIND_INFO.resetToDefault();
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = SettingsL10nTest.pageOf(dialog);
    }

    @After public void close() {
        controller.close();
        PatchFamily.inBuildForTests = null;
        AbstractPreferenceFragment.restartPending.clear();
        ReopenSettingsAfterRestart.setRestarterForTests(null);
        PauseForTests.resume();
    }

    /** The main page's bar: Back, the logo and the name, plainly, with no header block under it. */
    @Test public void theBarLeadsWithTheLogoBesideTheName() {
        layout();
        View logo = root().findViewWithTag(SettingsHeader.ICON);
        TextView name = root().findViewWithTag(SettingsHeader.NAME);
        assertEquals(dp(SettingsHeader.LOGO_DP), logo.getWidth());
        assertEquals(dp(SettingsHeader.LOGO_DP), logo.getHeight());
        assertSame("the logo isn't in the pinned bar", root().getChildAt(0), logo.getParent());
        Rect logoAt = inRoot(logo);
        Rect nameAt = inRoot(name);
        assertTrue("the name isn't beside the logo",
                nameAt.top < logoAt.bottom && nameAt.bottom > logoAt.top && nameAt.left >= logoAt.right);
        assertEquals("Hushfacebook", name.getText().toString());
        assertEquals(View.VISIBLE, name.getVisibility());
        assertTrue("the name is over its size", name.getTextSize() <= sp(SettingsDialog.TITLE_SP) + 0.5f);
        assertTrue("the name is bold", name.getTypeface() == null || !name.getTypeface().isBold());
        assertEquals(ScreenColors.current().title, name.getCurrentTextColor());
        assertEquals(1, name.getMaxLines());
        assertEquals(android.text.TextUtils.TruncateAt.END, name.getEllipsize());
        View search = (View) findSearch(root()).getParent();
        assertTrue("the search isn't right under the bar", inRoot(search).top - logoAt.bottom < dp(24));
    }

    /**
     * Show them and Got it sit side by side at the card's bottom end while they fit, and stack when
     * they don't, so neither loses a line on a narrow screen or with large text.
     */
    @Test public void theNoticesLinksStackWhenTheyDontFitSideBySide() {
        layout();
        View notice = root().findViewWithTag(NOTICE);
        TextView show = notice.findViewWithTag("hushfacebook_risk_notice_show_them");
        TextView gotIt = notice.findViewWithTag("hushfacebook_risk_notice_got_it");
        assertNull("Turn them all off is still on the notice", notice.findViewWithTag("hushfacebook_risk_notice_turn_off"));
        for (int width : new int[] {354, 120, 354}) {
            // Twice: a second pass has to come to the same answer.
            for (int pass = 0; pass < 2; pass++) {
                notice.measure(View.MeasureSpec.makeMeasureSpec(dp(width), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                notice.layout(0, 0, notice.getMeasuredWidth(), notice.getMeasuredHeight());
            }
            String at = " at " + width + " dp";
            Rect showAt = inRoot(show);
            Rect gotItAt = inRoot(gotIt);
            for (TextView link : new TextView[] {show, gotIt}) {
                assertTrue(link.getText() + " loses a line" + at, link.getBottom() <= ((View) link.getParent()).getHeight()
                        && link.getLayout().getHeight() <= link.getHeight());
                assertTrue(link.getText() + " is under 48 dp" + at, link.getHeight() >= dp(48));
            }
            if (width == 354) {
                assertEquals("they don't share a line" + at, showAt.top, gotItAt.top);
                assertTrue("Show them isn't before Got it" + at, gotItAt.left >= showAt.right);
                assertTrue("Got it isn't at the card's end" + at, inRoot(notice).right - gotItAt.right <= dp(8));
                assertTrue("the links aren't under the words" + at,
                        showAt.top >= inRoot(notice.findViewWithTag(RiskNotice.TAG)).top + dp(40));
            } else {
                assertTrue("they don't stack" + at, gotItAt.top >= showAt.bottom);
            }
        }
    }

    @Test public void theNoticeSaysWhatWeKnowAndGotItTakesItAwayForGood() {
        layout();
        View notice = root().findViewWithTag(NOTICE);
        assertNotNull("no risk notice on the main page", notice);
        assertEquals(View.VISIBLE, notice.getVisibility());
        List<String> words = texts(notice);
        assertTrue(words.toString(), words.contains("About your account"));
        assertTrue(words.toString(), words.contains(
                "No Facebook bans reported so far, but Meta can see the switches with a red ! when they're on."));
        for (String word : words) assertFalse("the notice claims a ban: " + word, word.contains("could get banned"));
        View search = (View) findSearch(root()).getParent();
        assertTrue("the notice isn't under Search", inRoot(notice).top >= inRoot(search).bottom);

        TextView gotIt = root().findViewWithTag(GOT_IT);
        assertEquals("Got it", gotIt.getText().toString());
        assertEquals(sp(15), gotIt.getTextSize(), 0.5f);
        assertTrue(gotIt.getMinHeight() >= dp(48));
        assertEquals(Button.class.getName(), String.valueOf(gotIt.createAccessibilityNodeInfo().getClassName()));
        assertTrue(gotIt.performClick());
        ShadowLooper.idleMainLooper();
        assertEquals(View.GONE, notice.getVisibility());
        assertTrue(controller.get().getSharedPreferences(SettingsNavigation.VIEW_STORE, Context.MODE_PRIVATE)
                .getBoolean(DISMISSED, false));

        reopen();
        View again = root().findViewWithTag(NOTICE);
        assertTrue("the notice came back", again == null || again.getVisibility() != View.VISIBLE);
    }

    @Test public void theCategoriesSitInFiveGroupsOnCardsWithColoredTiles() {
        List<String> groups = new ArrayList<>();
        for (Preference row : rows()) {
            if (row instanceof CategoryGroups.Label) groups.add(String.valueOf(row.getTitle()));
            assertFalse("chips on the main page", row instanceof CategoryStrip);
        }
        assertEquals(Arrays.asList("Privacy", "Content", "Media and storage", "Look", "App"), groups);
        int privacy = position("hushfacebook_category_group_0");
        assertEquals("the privacy category isn't first", "section_Privacy", rows().get(privacy + 1).getKey());

        View feed = rowView("section_News feed");
        ImageView icon = feed.findViewById(android.R.id.icon);
        assertEquals(dp(ScreenColors.GLYPH_DP), icon.getLayoutParams().width);
        assertGlyph("News feed", ScreenColors.current().summary, feed);
        // The grid gives Notifications a red tile; that red isn't a warning, so its glyph stays grey.
        assertGlyph("Notifications", ScreenColors.current().summary, rowView("section_Notifications"));
        assertEquals(0, icon.getPaddingLeft());
        GradientDrawable card = card(rowView("section_Privacy"));
        assertEquals("the card's corners", dp(ScreenColors.CARD_RADIUS_DP), card.getCornerRadii()[0], 0.5f);
    }

    /** Pause, backup and diagnostics leads with the pause glyph, in the grey every category's glyph wears. */
    @Test public void thePauseCategoryLeadsWithThePauseGlyph() {
        assertGlyph("Pause", ScreenColors.current().summary, rowView("section_Pause, backup and diagnostics"));
        Preference pause = rows().get(position("section_Pause, backup and diagnostics"));
        // Each glyph is decoded once, so a row wearing it holds this very bitmap.
        android.graphics.Bitmap glyph = ((android.graphics.drawable.BitmapDrawable) SettingsIcons.icon(
                org.robolectric.RuntimeEnvironment.getApplication(), SettingsIcons.PAUSE, 0xFFFFFFFF)).getBitmap();
        assertTrue("the row doesn't wear the pause glyph",
                glyph == ((android.graphics.drawable.BitmapDrawable) pause.getIcon()).getBitmap());
    }

    /**
     * A row that can't be used yet dims its content, never its card's edge: the stroke straddles
     * the fill's edge, so a dimmed one let the black page through as a seam above and below it.
     */
    @Test public void aGreyedOutRowKeepsItsCardEdge() {
        ScreenColors colors = ScreenColors.current();
        int height = dp(64);
        int[] edge = new int[2];
        for (int pass = 0; pass < 2; pass++) {
            boolean enabled = pass == 0;
            android.widget.LinearLayout row = new android.widget.LinearLayout(controller.get());
            colors.paintSurface(row, new Preference(controller.get()), true, true, false);
            row.setEnabled(enabled);
            row.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            row.layout(0, 0, 780, height);
            android.graphics.Bitmap shot = android.graphics.Bitmap.createBitmap(780, height,
                    android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(shot);
            canvas.drawColor(colors.background);
            row.draw(canvas);
            // The card's left edge, halfway down: the outer half of its stroke.
            edge[pass] = shot.getPixel(dp(ScreenColors.CARD_SIDE_DP), height / 2);
            shot.recycle();
        }
        assertEquals("a greyed-out row's card edge isn't an enabled one's",
                Integer.toHexString(edge[0]), Integer.toHexString(edge[1]));
        assertFalse("no card edge drawn, so this proves nothing", edge[0] == colors.background);
    }

    /** The group names: quiet sentence-case labels over each card, a little in from the cards' edge. */
    @Test public void theGroupLabelsAreSentenceCaseOverTheCards() {
        for (int group = 0; group < 5; group++) {
            View label = rowView("hushfacebook_category_group_" + group);
            TextView title = label.findViewById(android.R.id.title);
            assertFalse("group " + group + " is in capitals", title.isAllCaps());
            assertEquals(sp(ScreenColors.LABEL_SP), title.getTextSize(), 0.5f);
            assertEquals(ScreenColors.current().summary, title.getCurrentTextColor());
            assertTrue("group " + group + " is bold", title.getTypeface() == null || !title.getTypeface().isBold());
            assertEquals("group " + group + " isn't on the labels' line",
                    dp(ScreenColors.CARD_SIDE_DP + 4), label.getPaddingStart());
        }
    }

    @Test public void theMainPageEndsWithReportTheViewsBackupSuspendedAndSupport() {
        List<String> keys = new ArrayList<>();
        for (Preference row : rows()) keys.add(row.getKey());
        int report = keys.indexOf(SettingsNavigation.REPORT);
        int list = keys.indexOf(LIST_TOGGLE);
        int grid = keys.indexOf(GRID_TOGGLE);
        int export = keys.indexOf(SettingsBackupPreference.keyFor(SettingsBackupPreference.EXPORT));
        int importing = keys.indexOf(SettingsBackupPreference.keyFor(SettingsBackupPreference.IMPORT));
        int suspended = keys.indexOf(SUSPENDED);
        int support = keys.indexOf(HushfacebookPages.SUPPORT);
        assertTrue(keys.toString(), report > position("section_About") && report < list && list < grid
                && grid < export && export < importing && importing < suspended && suspended < support);
        Preference supportRow = rows().get(support);
        assertEquals("Support Hushfacebook", String.valueOf(supportRow.getTitle()));
        assertNull("Support has a line under it", supportRow.getSummary());
        int grey = ScreenColors.current().summary;
        assertGlyph("Support", grey, rowView(HushfacebookPages.SUPPORT));
        assertGlyph("Report a problem", grey, rowView(SettingsNavigation.REPORT));
        assertGlyph("the list view", grey, rowView(LIST_TOGGLE));
        assertGlyph("the suspended row keeps its warning red", MetaSees.red(ScreenColors.current()), rowView(SUSPENDED));

        tap(SUSPENDED);
        int help = position(SUSPENDED_HELP);
        assertTrue("If your account gets suspended didn't open in place", help > position(SUSPENDED));
        assertEquals(app.morphe.extension.shared.L10n.isolate("facebook.com/help/103873106370583"),
                String.valueOf(rows().get(help).getSummary()));
        tap(SUSPENDED);
        assertEquals(-1, position(SUSPENDED_HELP));
    }

    /**
     * HushGram's rows end the main page, with one of Hushfacebook's own: Report a problem, the two
     * view switches on a card of their own, Export and Import and then Keep a backup file, which keeps
     * what Export writes up to date, Switches Meta can see on its own card where HushGram has its
     * Settings Meta can see, If your account gets suspended and Support. Restart Facebook, which
     * the green button stands in for while a change waits, and Switches that are on wait on
     * Pause, backup and diagnostics.
     */
    @Test public void onlyHushGramsRowsEndTheMainPageAndTheOthersMoveToThePausePage() {
        List<String> keys = new ArrayList<>();
        for (Preference row : rows()) keys.add(row.getKey());
        int report = keys.indexOf(SettingsNavigation.REPORT);
        int support = keys.indexOf(HushfacebookPages.SUPPORT);
        assertTrue(keys.toString(), report > 0 && support > report);
        assertEquals(Arrays.asList(SettingsNavigation.REPORT, LIST_TOGGLE, GRID_TOGGLE,
                SettingsBackupPreference.keyFor(SettingsBackupPreference.EXPORT),
                SettingsBackupPreference.keyFor(SettingsBackupPreference.IMPORT), BackupFile.ROW, MetaSeesScreen.ROW, SUSPENDED,
                HushfacebookPages.SUPPORT), keys.subList(report, support + 1));
        float round = dp(ScreenColors.CARD_RADIUS_DP);
        assertEquals("Report a problem has a card of its own", round, card(rowView(SettingsNavigation.REPORT)).getCornerRadii()[4], 0.5f);
        assertEquals("the view switches' card goes on past them", round, card(rowView(GRID_TOGGLE)).getCornerRadii()[4], 0.5f);
        float[] meta = card(rowView(MetaSeesScreen.ROW)).getCornerRadii();
        assertEquals("Switches Meta can see joins the card above", round, meta[0], 0.5f);
        assertEquals("Switches Meta can see joins the card below", round, meta[4], 0.5f);

        tap("section_Pause, backup and diagnostics");
        assertTrue("Restart Facebook isn't on Pause, backup and diagnostics", position(SettingsNavigation.RESTART_NOW) >= 0);
        assertTrue("Switches that are on isn't on Pause, backup and diagnostics", position(FavoriteSwitchesScreen.ROW) >= 0);
    }

    @Test public void quickSetupsAreGone() {
        for (String name : new String[]{"app.morphe.extension.facebook.settings.QuickSetupKeys",
                "app.morphe.extension.shared.settings.preference.QuickSetups"}) {
            try {
                Class.forName(name);
                fail(name + " is still built");
            } catch (ClassNotFoundException expected) {
                // Gone.
            }
        }
        assertFalse(titlesIn(page.getPreferenceScreen()).contains("Quick setups"));
    }

    @Test public void aCategoryOpensOnAPageOfItsOwn() {
        Setting<?> ownPage = Setting.getSettingFromPath(OWN_PAGE);
        assertNotNull("no Categories on their own page switch", ownPage);
        assertEquals(Boolean.TRUE, ownPage.defaultValue);
        tap("section_Downloads");
        layout();
        for (Preference row : rows()) {
            assertFalse("another category's row on the page: " + row.getKey(),
                    row.getKey() != null && row.getKey().startsWith("section_"));
        }
        assertTrue("the tabs aren't over the page", rows().get(0) instanceof CategoryStrip);
        assertEquals(RESET, rows().get(rows().size() - 1).getKey());

        View notice = root().findViewWithTag(NOTICE);
        assertTrue(notice == null || notice.getVisibility() != View.VISIBLE);
        // The bar names the page, with no logo, and keeps the search behind its button.
        TextView name = root().findViewWithTag(SettingsHeader.NAME);
        assertEquals("Downloads", name.getText().toString());
        assertEquals(View.VISIBLE, name.getVisibility());
        assertTrue(name.isAccessibilityHeading());
        assertEquals(View.GONE, root().findViewWithTag(SettingsHeader.ICON).getVisibility());
        View box = (View) findSearch(root()).getParent();
        assertEquals("the search box takes room on a page", View.GONE, box.getVisibility());
        View searchButton = barButton("Search settings");
        assertNotNull("no search button in the bar", searchButton);
        assertEquals(View.VISIBLE, searchButton.getVisibility());
        assertTrue(searchButton.performClick());
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, box.getVisibility());
        assertEquals(View.GONE, searchButton.getVisibility());

        // The first Back folds the search and stays on the page, the next one comes home.
        assertTrue(SettingsL10nTest.backOf(dialog).performClick());
        ShadowLooper.idleMainLooper();
        assertEquals(View.GONE, box.getVisibility());
        assertEquals("Downloads", name.getText().toString());
        assertTrue(SettingsL10nTest.backOf(dialog).performClick());
        ShadowLooper.idleMainLooper();
        assertTrue("Back didn't come home", position("section_Downloads") >= 0);
    }

    @Test public void resetToDefaultsPutsThePageBackAndUndoReturnsIt() {
        Settings.HIDE_SPONSORED_POSTS.save(false);
        try {
            page.navigation.navigate("News feed");
            assertEquals("Reset to defaults", String.valueOf(rows().get(position(RESET)).getTitle()));
            tap(RESET);
            assertTrue(Settings.HIDE_SPONSORED_POSTS.get());
            View undoBar = root().findViewWithTag(UNDO_BAR);
            assertNotNull(undoBar);
            assertEquals(View.VISIBLE, undoBar.getVisibility());
            View undo = withText(undoBar, "Undo");
            assertNotNull(undo);
            assertTrue(undo.performClick());
            ShadowLooper.idleMainLooper();
            assertFalse(Settings.HIDE_SPONSORED_POSTS.get());
            assertEquals(View.GONE, undoBar.getVisibility());
        } finally {
            // Undo leaves it off, and a setting keeps its value for the whole sandbox: a later
            // class (SettingsNavigationTest's paused page) read the switch as changed by the pause.
            Settings.HIDE_SPONSORED_POSTS.resetToDefault();
        }
    }

    /**
     * The account card acts on the red ! switches (#691): Show them opens Switches Meta can see, whose
     * Turn them all off turns every one that's on off at once, with no question, leaves the rest alone
     * and puts them back with Undo.
     */
    @Test public void theNoticeShowsTheSwitchesMetaCanSeeAndTurnsThemAllOffWithUndo() {
        Settings.HIDE_READ_RECEIPTS.save(true);
        Settings.APPEAR_OFFLINE.save(true);
        Settings.HIDE_SPONSORED_POSTS.save(false);
        try {
            layout();
            View notice = root().findViewWithTag(NOTICE);
            TextView show = notice.findViewWithTag("hushfacebook_risk_notice_show_them");
            assertNotNull("no Show them on the notice", show);
            assertEquals("Show them", show.getText().toString());
            assertTrue(show.getMinHeight() >= dp(48));
            android.app.AlertDialog list = openMetaList(show);
            assertEquals("Switches Meta can see",
                    String.valueOf(org.robolectric.Shadows.shadowOf(list).getTitle()));
            android.widget.Button turnOff = list.getButton(android.app.AlertDialog.BUTTON_NEUTRAL);
            assertNotNull("no Turn them all off on the list", turnOff);
            assertEquals("Turn them all off", turnOff.getText().toString());
            assertTrue(turnOff.performClick());
            ShadowLooper.idleMainLooper();
            assertFalse(Settings.HIDE_READ_RECEIPTS.get());
            assertFalse(Settings.APPEAR_OFFLINE.get());
            for (String key : MetaSees.KEYS) {
                for (app.morphe.extension.shared.settings.BooleanSetting setting : SettingsBackup.ALLOWLIST) {
                    if (setting.key.equals(key)) assertFalse(key + " is still on", setting.get());
                }
            }
            assertFalse("a switch Meta can't see was turned", Settings.HIDE_SPONSORED_POSTS.get());
            View undoBar = root().findViewWithTag(UNDO_BAR);
            assertEquals(View.VISIBLE, undoBar.getVisibility());
            assertNotNull(withText(undoBar, "Switches Meta can see are off."));

            assertTrue(openMetaList(show).getButton(android.app.AlertDialog.BUTTON_NEUTRAL).performClick());
            ShadowLooper.idleMainLooper();
            assertEquals("None of them are on.", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());

            Settings.HIDE_READ_RECEIPTS.save(true);
            Settings.APPEAR_OFFLINE.save(true);
            assertTrue(openMetaList(show).getButton(android.app.AlertDialog.BUTTON_NEUTRAL).performClick());
            ShadowLooper.idleMainLooper();
            View undo = withText(undoBar, "Undo");
            assertTrue(undo.performClick());
            ShadowLooper.idleMainLooper();
            assertTrue(Settings.HIDE_READ_RECEIPTS.get());
            assertTrue(Settings.APPEAR_OFFLINE.get());
            assertEquals(View.GONE, undoBar.getVisibility());
        } finally {
            for (String key : MetaSees.KEYS) {
                for (app.morphe.extension.shared.settings.BooleanSetting setting : SettingsBackup.ALLOWLIST) {
                    if (setting.key.equals(key)) setting.resetToDefault();
                }
            }
            Settings.HIDE_SPONSORED_POSTS.resetToDefault();
        }
    }

    /** Switches Meta can see, opened from the notice's Show them. */
    private static android.app.AlertDialog openMetaList(TextView show) {
        assertTrue(show.performClick());
        ShadowLooper.idleMainLooper();
        android.app.AlertDialog list = (android.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("Show them opened nothing", list);
        return list;
    }

    @Test public void aWaitingChangeShowsTheGreenButtonUnderThePage() {
        List<Context> restarted = new ArrayList<>();
        ReopenSettingsAfterRestart.setRestarterForTests(restarted::add);
        AbstractPreferenceFragment.restartPending.add(Settings.MARKETPLACE_ONLY.key);
        page.navigation.navigate("Downloads");
        layout();
        assertEquals("the old restart row is still in the list", -1, position("action_restart_to_apply"));
        TextView bar = root().findViewWithTag(RESTART_BAR);
        assertNotNull(bar);
        assertEquals(View.VISIBLE, bar.getVisibility());
        assertEquals("Tap to apply changes", bar.getText().toString());
        assertEquals(Gravity.CENTER, bar.getGravity() & Gravity.CENTER);
        assertTrue(bar.getTypeface().isBold());
        assertEquals(sp(15), bar.getTextSize(), 0.5f);
        assertEquals(0xFFFFFFFF, bar.getCurrentTextColor());
        assertTrue(bar.getMinHeight() >= dp(56));
        Drawable surface = ((RippleDrawable) bar.getBackground()).getDrawable(0);
        assertEquals(0xFF2E7D32, ((GradientDrawable) surface).getColor().getDefaultColor());
        assertEquals(dp(ScreenColors.CARD_RADIUS_DP), ((GradientDrawable) surface).getCornerRadius(), 0.5f);
        assertEquals(Button.class.getName(), String.valueOf(bar.createAccessibilityNodeInfo().getClassName()));
        Drawable[] ends = bar.getCompoundDrawablesRelative();
        assertEquals("the chevron isn't as wide as the tile", ends[0].getBounds().width(), ends[2].getBounds().width());

        assertTrue(bar.performClick());
        ShadowLooper.idleMainLooper();
        assertEquals(1, restarted.size());
        String state = ReopenSettingsAfterRestart.takeFresh(Setting.preferences.preferences,
                android.os.SystemClock.elapsedRealtime());
        assertNotNull(state);
        AbstractPreferenceFragment.restartPending.clear();
        dialog.dismissAllowingStateLoss();
        controller.get().getFragmentManager().executePendingTransactions();
        ShadowLooper.idleMainLooper();
        dialog = SettingsDialog.onPage(state);
        dialog.show(controller.get().getFragmentManager(), "hushfacebook_settings");
        controller.get().getFragmentManager().executePendingTransactions();
        ShadowLooper.idleMainLooper();
        page = SettingsL10nTest.pageOf(dialog);
        assertTrue("the restart didn't land on Downloads", page.navigation.isExpanded("Downloads"));
        assertEquals(-1, position("section_Downloads"));
        TextView gone = root().findViewWithTag(RESTART_BAR);
        assertEquals("the button stayed with nothing waiting", View.GONE, gone.getVisibility());
    }

    @Test public void switchesArePillsAndDescriptionsSitBehindTheQuestionMark() {
        assertEquals(Boolean.TRUE, Settings.DESCRIPTIONS_BEHIND_INFO.defaultValue);
        page.navigation.navigate("News feed");
        View row = rowView(Settings.HIDE_SPONSORED_POSTS.key);
        Switch toggle = row.findViewById(android.R.id.switch_widget);
        assertEquals(dp(52), toggle.getSwitchMinWidth());
        assertEquals(dp(52), toggle.getTrackDrawable().getIntrinsicWidth());
        assertEquals(dp(32), toggle.getTrackDrawable().getIntrinsicHeight());
        int[] on = {android.R.attr.state_enabled, android.R.attr.state_checked};
        assertEquals(ScreenColors.SWITCH_ON, toggle.getTrackTintList().getColorForState(on, 0));
        assertEquals(0xFFFFFFFF, toggle.getThumbTintList().getColorForState(on, 0));
        TextView title = row.findViewById(android.R.id.title);
        assertNotNull("no ? beside the switch", title.getCompoundDrawablesRelative()[2]);
        assertEquals("the description still shows", View.GONE, row.findViewById(android.R.id.summary).getVisibility());
    }

    @Test public void thePinnedChipsEndInAHairline() {
        page.navigation.navigate("Downloads");
        View pinned = ((ViewGroup) list().getParent()).findViewWithTag(CategoryStrip.PINNED_TAG);
        assertNotNull(pinned);
        assertTrue(pinned.getBackground() instanceof LayerDrawable);
        LayerDrawable layers = (LayerDrawable) pinned.getBackground();
        assertEquals(2, layers.getNumberOfLayers());
    }

    @Test public void withOwnPagesOffASectionOpensInPlace() {
        Setting<?> ownPage = Setting.getSettingFromPath(OWN_PAGE);
        assertNotNull(ownPage);
        ((app.morphe.extension.shared.settings.BooleanSetting) ownPage).save(false);
        reopen();
        tap("section_Downloads");
        assertTrue(position("section_Downloads") >= 0);
        assertTrue(page.navigation.isExpanded("Downloads"));
        assertTrue(position("section_News feed") >= 0);
    }

    private void reopen() {
        dialog.dismissAllowingStateLoss();
        controller.get().getFragmentManager().executePendingTransactions();
        ShadowLooper.idleMainLooper();
        dialog = SettingsL10nTest.show(controller.get());
        page = SettingsL10nTest.pageOf(dialog);
        layout();
    }

    private ViewGroup root() { return (ViewGroup) dialog.getView(); }

    private ListView list() { return dialog.getView().findViewById(android.R.id.list); }

    private void layout() {
        View root = root();
        for (int pass = 0; pass < 2; pass++) {
            root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1688, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 780, 1688);
            ShadowLooper.idleMainLooper();
        }
    }

    private List<Preference> rows() {
        List<Preference> rows = new ArrayList<>();
        for (int i = 0; i < list().getCount(); i++) rows.add((Preference) list().getItemAtPosition(i));
        return rows;
    }

    private int position(String key) {
        List<Preference> rows = rows();
        for (int i = 0; i < rows.size(); i++) if (key.equals(rows.get(i).getKey())) return i;
        return -1;
    }

    private View rowView(String key) {
        int at = position(key);
        assertTrue("no row " + key, at >= 0);
        return list().getAdapter().getView(at, null, list());
    }

    private void tap(String key) {
        int at = position(key);
        assertTrue("no row " + key, at >= 0);
        View row = list().getAdapter().getView(at, null, list());
        assertTrue(list().performItemClick(row, at, list().getAdapter().getItemId(at)));
        ShadowLooper.idleMainLooper();
    }

    /** [row]'s glyph has no tile and is drawn in [color]. */
    private static void assertGlyph(String what, int color, View row) {
        ImageView icon = row.findViewById(android.R.id.icon);
        assertNull(what + " has a tile behind its glyph", icon.getBackground());
        assertEquals(what, new android.graphics.PorterDuffColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN),
                icon.getColorFilter());
    }

    private static GradientDrawable card(View row) {
        Drawable background = row.getBackground();
        if (background instanceof RippleDrawable) background = ((RippleDrawable) background).getDrawable(0);
        assertTrue(String.valueOf(background), background instanceof InsetDrawable);
        return (GradientDrawable) ((InsetDrawable) background).getDrawable();
    }

    private Rect inRoot(View view) {
        Rect rect = new Rect(0, 0, view.getWidth(), view.getHeight());
        root().offsetDescendantRectToMyCoords(view, rect);
        return rect;
    }

    private static List<String> texts(View view) {
        List<String> found = new ArrayList<>();
        if (view instanceof TextView) found.add(((TextView) view).getText().toString());
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) found.addAll(texts(group.getChildAt(i)));
        }
        return found;
    }

    private static View withText(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = withText(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** The bar's button a screen reader calls [label], or null. */
    private View barButton(String label) {
        ViewGroup bar = (ViewGroup) root().getChildAt(0);
        for (int i = 0; i < bar.getChildCount(); i++) {
            View child = bar.getChildAt(i);
            if (label.contentEquals(String.valueOf(child.getContentDescription()))) return child;
        }
        return null;
    }

    private static List<String> titlesIn(PreferenceGroup group) {
        List<String> titles = new ArrayList<>();
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference row = group.getPreference(i);
            titles.add(String.valueOf(row.getTitle()));
            if (row instanceof PreferenceGroup) titles.addAll(titlesIn((PreferenceGroup) row));
        }
        return titles;
    }

    private static EditText findSearch(View view) {
        if (view instanceof EditText) return (EditText) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText found = findSearch(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                controller.get().getResources().getDisplayMetrics()));
    }

    private float sp(int value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                controller.get().getResources().getDisplayMetrics());
    }
}
