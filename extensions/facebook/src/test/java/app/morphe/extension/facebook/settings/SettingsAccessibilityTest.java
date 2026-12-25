/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.SwitchPreference;
import android.util.TypedValue;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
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
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * What a screen reader and a finger get from the settings screen: headings to jump between,
 * switches that say they're switches and whether they're on, a double tap that does what a tap
 * does, text that wraps in full at any size, and nothing to tap smaller than 48 dp.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@SuppressWarnings("deprecation")
public class SettingsAccessibilityTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup();

    @Before
    public void everyPatchIn() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
    }

    @After
    public void restore() {
        PatchFamily.inBuildForTests = null;
        HushfacebookPreferenceFragment.failNextInitialization = null;
        PauseForTests.resume();
        Settings.HIDE_SPONSORED_POSTS.resetToDefault();
        controller.close();
    }

    @Test
    public void everySectionTitleAndInlineHeadingIsAHeadingAndNothingElseIs() {
        int headings = 0;
        int inline = 0;
        for (View row : rows(SettingsL10nTest.show(controller.get()))) {
            boolean section = item(row) instanceof PreferenceCategory;
            boolean subheading = item(row) instanceof SettingsRows.Subheading;
            assertEquals(item(row) + " heading", section || subheading, node(row).isHeading());
            if (section) headings++;
            if (subheading) {
                inline++;
                assertFalse(item(row) + " can be tapped", node(row).isClickable());
            }
        }
        assertTrue("no section on the screen", headings >= 5);
        assertTrue("no inline heading on the screen", inline >= 1);
    }

    @Test
    public void aSwitchRowSaysItIsASwitchAndWhetherItIsOn() {
        View row = rowFor(SettingsL10nTest.show(controller.get()), Settings.HIDE_SPONSORED_POSTS.key);
        AccessibilityNodeInfo info = node(row);
        assertEquals(Switch.class.getName(), String.valueOf(info.getClassName()));
        assertTrue(info.isCheckable());
        assertTrue("the switch is on by default", info.isChecked());
        View knob = row.findViewById(android.R.id.switch_widget);
        assertNotNull(knob);
        assertEquals("a second unlabeled switch under the row", View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                knob.getImportantForAccessibility());
        assertTrue("a double tap would do nothing", info.getActionList().contains(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK));
        assertTrue(info.isClickable());
        // The row's own delegate replaces the list's, so it has to keep what the list says of a
        // row: which item of the list it is.
        assertNotNull("the list's item info is gone", info.getCollectionItemInfo());
    }

    /**
     * The click event is what a screen reader answers a double tap with, so it has to carry the
     * role and the state the tap left, both ways.
     */
    @Test
    public void theClickEventCarriesTheStateTheTapLeft() {
        View row = rowFor(SettingsL10nTest.show(controller.get()), Settings.HIDE_SPONSORED_POSTS.key);
        SwitchPreference toggle = (SwitchPreference) item(row);
        for (boolean on : new boolean[]{true, false, true}) {
            toggle.setChecked(on);
            android.view.accessibility.AccessibilityEvent event = android.view.accessibility.AccessibilityEvent.obtain(
                    android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED);
            row.onInitializeAccessibilityEvent(event);
            assertEquals(Switch.class.getName(), String.valueOf(event.getClassName()));
            assertEquals("the event says " + event.isChecked() + " for a switch that's " + on, on, event.isChecked());
        }
    }

    /** The recovery page's rows wrap too: its title is the longest line on it in most languages. */
    @Test
    public void theRecoveryPageWrapsItsWholeTitle() {
        HushfacebookPreferenceFragment.failNextInitialization = new IllegalStateException("injected");
        List<View> rows = rows(SettingsL10nTest.show(controller.get()));
        assertEquals("the recovery page has a message and two actions", 3, rows.size());
        for (View row : rows) {
            TextView title = row.findViewById(android.R.id.title);
            assertEquals(item(row).getKey() + " title lines", Integer.MAX_VALUE, title.getMaxLines());
        }
    }

    /**
     * With a font file picked, Font file and the way back to the phone's font are both buttons a
     * double tap reaches. Without one, the way back isn't on the page at all.
     */
    @Test
    public void withAFontPickedBothFontRowsAreButtons() {
        Settings.FONT_SOURCE.save("Inter.ttf");
        try {
            SettingsDialog dialog = SettingsL10nTest.show(controller.get());
            for (String key : new String[]{FontFilePreference.CHOOSE_KEY, FontFilePreference.PHONE_FONT_KEY}) {
                AccessibilityNodeInfo info = node(rowFor(dialog, key));
                assertEquals(key + " role", Button.class.getName(), String.valueOf(info.getClassName()));
                assertTrue(key + " can't be double tapped", info.getActionList().contains(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK));
            }
        } finally {
            Settings.FONT_SOURCE.resetToDefault();
        }
    }

    /** A double tap goes through the list as a tap does, and the row then reads the new state. */
    @Test
    public void aDoubleTapTurnsTheSwitchAndTheRowSaysSo() {
        SettingsDialog dialog = SettingsL10nTest.show(controller.get());
        View row = rowFor(dialog, Settings.HIDE_SPONSORED_POSTS.key);
        assertTrue(Settings.HIDE_SPONSORED_POSTS.get());

        assertTrue("the list took no click", row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        ShadowLooper.idleMainLooper();
        assertFalse("the double tap didn't turn the switch off", Settings.HIDE_SPONSORED_POSTS.get());
        assertFalse(node(rowFor(dialog, Settings.HIDE_SPONSORED_POSTS.key)).isChecked());
    }

    @Test
    public void aRowATapActsOnIsAButtonAndARowOfTextIsNot() {
        SettingsDialog dialog = SettingsL10nTest.show(controller.get());
        for (View row : rows(dialog)) {
            Preference preference = item(row);
            AccessibilityNodeInfo info = node(row);
            if (preference instanceof PreferenceCategory || preference instanceof SwitchPreference) continue;
            if (preference.isSelectable()) {
                assertEquals(preference.getTitle() + " role", Button.class.getName(), String.valueOf(info.getClassName()));
                assertEquals(preference.getTitle() + " click availability", preference.isEnabled(),
                        info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK));
                assertEquals(preference.getTitle() + " enabled state", preference.isEnabled(), info.isEnabled());
            } else {
                assertNotEquals(preference.getTitle() + " is only text", Button.class.getName(),
                        String.valueOf(info.getClassName()));
            }
        }
    }

    @Test
    public void thePausedCardIsAButtonThatTurnsHushfacebookBackOn() {
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        SettingsDialog dialog = SettingsL10nTest.show(controller.get());
        View card = rows(dialog).get(0);
        assertEquals(Button.class.getName(), String.valueOf(node(card).getClassName()));
        assertTrue(card.performAccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, null));
        ShadowLooper.idleMainLooper();
        assertTrue(String.valueOf(item(card).getSummary()), String.valueOf(item(card).getSummary())
                .contains("turns back on"));
    }

    /**
     * Android draws a row's title on one line and cuts its summary at ten lines, which at 200%
     * text cut the ends off the longest summaries on this screen.
     */
    @Test
    public void everyRowWrapsItsWholeText() {
        for (View row : rows(SettingsL10nTest.show(controller.get()))) {
            TextView title = row.findViewById(android.R.id.title);
            assertNotNull(item(row) + " has no title view", title);
            assertEquals(item(row) + " title lines", Integer.MAX_VALUE, title.getMaxLines());
            TextView summary = row.findViewById(android.R.id.summary);
            if (summary != null && summary.getVisibility() == View.VISIBLE) {
                assertEquals(item(row) + " summary lines", Integer.MAX_VALUE, summary.getMaxLines());
            }
        }
    }

    @Test
    public void nothingToTapIsSmallerThan48dp() {
        SettingsDialog dialog = SettingsL10nTest.show(controller.get());
        int floor = dp(48);
        for (View row : rows(dialog)) {
            if (!node(row).isClickable()) continue;
            assertTrue(item(row).getTitle() + " is " + row.getMinimumHeight() + " px tall at least",
                    row.getMinimumHeight() >= floor);
        }
        android.widget.ImageButton back = SettingsL10nTest.backOf(dialog);
        assertTrue("the back arrow's width floor is " + back.getMinimumWidth(), back.getMinimumWidth() >= floor);
        assertTrue("the back arrow's height floor is " + back.getMinimumHeight(), back.getMinimumHeight() >= floor);
        back.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        assertTrue("the back arrow measures " + back.getMeasuredWidth() + " by " + back.getMeasuredHeight(),
                back.getMeasuredWidth() >= floor && back.getMeasuredHeight() >= floor);
    }

    @Test
    public void theTitleIsAHeadingAndBackIsANamedButton() {
        SettingsDialog dialog = SettingsL10nTest.show(controller.get());
        android.widget.ImageButton back = SettingsL10nTest.backOf(dialog);
        AccessibilityNodeInfo info = node(back);
        assertEquals(Button.class.getName(), String.valueOf(info.getClassName()));
        assertEquals("Back", String.valueOf(info.getContentDescription()));
        assertTrue(info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK));
        assertNotNull("the back icon is missing", back.getDrawable());

        List<View> views = new ArrayList<>();
        views.add(dialog.getView());
        TextView title = null;
        TextView eyebrow = null;
        for (int index = 0; index < views.size(); index++) {
            View view = views.get(index);
            if (view instanceof TextView) {
                TextView text = (TextView) view;
                // The bar's, which comes before the header's name, the page's own heading under it.
                if (title == null && "Hushfacebook".contentEquals(text.getText())) title = text;
                if ("Settings".contentEquals(text.getText())) eyebrow = text;
            }
            if (view instanceof android.view.ViewGroup) {
                android.view.ViewGroup group = (android.view.ViewGroup) view;
                for (int child = 0; child < group.getChildCount(); child++) views.add(group.getChildAt(child));
            }
        }
        assertNotNull("the screen's title is missing", title);
        assertEquals("Hushfacebook", String.valueOf(title.getText()));
        assertTrue("the screen's title isn't a heading", node(title).isHeading());
        assertNull("the compact toolbar must not repeat a Settings eyebrow", eyebrow);
        assertTrue("Back and the title share one toolbar", back.getParent() == title.getParent());
    }

    @Test
    @Config(qualifiers = "ar-rXB-ldrtl")
    public void inARightToLeftLanguageTheWayBackPointsRight() {
        android.widget.ImageButton back = SettingsL10nTest.backOf(SettingsL10nTest.show(controller.get()));
        android.graphics.drawable.Drawable arrow = back.getDrawable();
        assertNotNull(arrow);
        assertTrue("the original Material arrow must mirror", arrow.isAutoMirrored());
        assertEquals(View.LAYOUT_DIRECTION_RTL, arrow.getLayoutDirection());
    }

    /** Every row the list draws, laid out tall enough that none is left off. */
    private static List<View> rows(SettingsDialog dialog) {
        ListView list = dialog.getView().findViewById(android.R.id.list);
        assertNotNull("no list in the dialog", list);
        HushfacebookPreferenceFragment page = (HushfacebookPreferenceFragment) dialog.getChildFragmentManager()
                .findFragmentById(SettingsDialog.CONTAINER_ID);
        // Verify every preference row independently of the category shell.
        list.setAdapter(page.getPreferenceScreen().getRootAdapter());
        list.setOnItemClickListener(page.getPreferenceScreen());
        // Tall enough for every row at 400 px, so a page that grows doesn't push rows off the end.
        int height = Math.max(80000, list.getAdapter().getCount() * 400);
        list.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 1080, height);
        List<View> rows = new ArrayList<>();
        for (int index = 0; index < list.getChildCount(); index++) {
            View row = list.getChildAt(index);
            row.setTag(list.getItemAtPosition(index));
            rows.add(row);
        }
        assertEquals("the list left rows off", list.getAdapter().getCount(), rows.size());
        return rows;
    }

    private static View rowFor(SettingsDialog dialog, String key) {
        for (View row : rows(dialog)) {
            if (key.equals(item(row).getKey())) return row;
        }
        throw new AssertionError("no row keyed " + key);
    }

    private static Preference item(View row) {
        return (Preference) row.getTag();
    }

    private static AccessibilityNodeInfo node(View view) {
        return view.createAccessibilityNodeInfo();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                controller.get().getResources().getDisplayMetrics()));
    }
}
