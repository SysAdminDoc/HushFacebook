/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.preference.Preference;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ListView;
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
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.ReopenSettingsAfterRestart;

/**
 * The green button: a change that waits on a restart puts it under the page on the cards' 18 dp
 * line, Restart Facebook steps aside meanwhile, and a tap restarts Facebook back onto the same page
 * in the same view.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w390dp-h844dp-night-xhdpi")
@SuppressWarnings("deprecation")
public class RestartNowTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    private ActivityController<Activity> controller;
    private SettingsDialog dialog;
    private HushfacebookPreferenceFragment page;

    @Before public void open() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PauseForTests.resume();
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

    @Test public void aChangeThatWaitsOnARestartShowsTheButtonUnderThePage() {
        AbstractPreferenceFragment.restartPending.add(Settings.MARKETPLACE_ONLY.key);
        page.navigation.navigate("");
        layout();
        assertEquals("the old restart row is still in the list", -1, position("action_restart_to_apply"));
        TextView bar = bar();
        assertEquals(View.VISIBLE, bar.getVisibility());
        View container = (View) bar.getParent().getParent();
        Rect barAt = inRoot(bar);
        Rect space = inRoot(container);
        assertEquals("the button's start isn't on the cards' line", dp(ScreenColors.CARD_SIDE_DP), barAt.left - space.left);
        assertEquals("the button's end isn't on the cards' line", dp(ScreenColors.CARD_SIDE_DP), space.right - barAt.right);
        View root = dialog.getView();
        assertEquals("the button doesn't sit at the bottom of the screen", dp(8),
                root.getHeight() - root.getPaddingBottom() - barAt.bottom);
        ViewGroup bars = (ViewGroup) bar.getParent();
        assertEquals("the last rows can't scroll clear of the button", bars.getHeight(), list().getPaddingBottom());
    }

    @Test public void restartFacebookStandsInWhileNothingWaits() {
        // Its row leads Pause, backup and diagnostics; HushGram's main page has none.
        page.navigation.navigate("");
        layout();
        assertEquals("Restart Facebook is on the main page", -1, position(SettingsNavigation.RESTART_NOW));
        page.navigation.navigate("Pause, backup and diagnostics");
        layout();
        assertTrue("no Restart Facebook with nothing waiting", position(SettingsNavigation.RESTART_NOW) >= 0);
        assertEquals(View.GONE, bar().getVisibility());
        // Only the 24 dp the page keeps under its last row, clear of the gesture bar.
        assertEquals("the list keeps room for a button that isn't there", dp(24), list().getPaddingBottom());

        AbstractPreferenceFragment.restartPending.add(Settings.MARKETPLACE_ONLY.key);
        page.navigation.navigate("");
        page.navigation.navigate("Pause, backup and diagnostics");
        layout();
        assertEquals("Restart Facebook and the button both show", -1, position(SettingsNavigation.RESTART_NOW));
        assertEquals(View.VISIBLE, bar().getVisibility());

        AbstractPreferenceFragment.restartPending.clear();
        page.navigation.navigate("");
        page.navigation.navigate("Pause, backup and diagnostics");
        layout();
        assertEquals(View.GONE, bar().getVisibility());
        assertTrue(position(SettingsNavigation.RESTART_NOW) >= 0);
    }

    @Test public void theButtonRestartsIntoTheListViewItWasOn() {
        List<Context> restarted = new ArrayList<>();
        ReopenSettingsAfterRestart.setRestarterForTests(restarted::add);
        page.navigation.showAsList(true);
        AbstractPreferenceFragment.restartPending.add(Settings.MARKETPLACE_ONLY.key);
        page.navigation.navigate("Downloads");
        assertTrue(bar().performClick());
        ShadowLooper.idleMainLooper();
        assertEquals(1, restarted.size());
        String state = ReopenSettingsAfterRestart.takeFresh(Setting.preferences.preferences,
                android.os.SystemClock.elapsedRealtime());
        assertNotNull("restart did not save where settings was", state);
        AbstractPreferenceFragment.restartPending.clear();
        dialog.dismissAllowingStateLoss();
        controller.get().getFragmentManager().executePendingTransactions();
        ShadowLooper.idleMainLooper();
        dialog = SettingsDialog.onPage(state);
        dialog.show(controller.get().getFragmentManager(), "hushfacebook_settings");
        controller.get().getFragmentManager().executePendingTransactions();
        ShadowLooper.idleMainLooper();
        page = SettingsL10nTest.pageOf(dialog);
        assertTrue("the restart came back in the other view", page.navigation.listMode());
        assertTrue(page.navigation.isExpanded("Downloads"));
    }

    private TextView bar() {
        TextView bar = dialog.getView().findViewWithTag(SettingsDialog.RESTART_BAR);
        assertNotNull("no green button", bar);
        return bar;
    }

    private void layout() {
        View root = dialog.getView();
        for (int pass = 0; pass < 2; pass++) {
            root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1688, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 780, 1688);
            ShadowLooper.idleMainLooper();
        }
    }

    private Rect inRoot(View view) {
        int[] at = new int[2];
        int[] root = new int[2];
        view.getLocationInWindow(at);
        dialog.getView().getLocationInWindow(root);
        int left = at[0] - root[0];
        int top = at[1] - root[1];
        return new Rect(left, top, left + view.getWidth(), top + view.getHeight());
    }

    private int position(String key) {
        for (int i = 0; i < list().getCount(); i++) {
            if (key.equals(((Preference) list().getItemAtPosition(i)).getKey())) return i;
        }
        return -1;
    }

    private ListView list() { return dialog.getView().findViewById(android.R.id.list); }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                controller.get().getResources().getDisplayMetrics()));
    }
}
