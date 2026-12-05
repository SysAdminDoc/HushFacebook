/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.*;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.preference.Preference;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import java.util.EnumSet;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.PauseForTests;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowLooper;

/**
 * The red "!" and the red last line on a switch whose hook changes what Facebook sends to Meta,
 * and on no switch that only changes what this phone shows.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w390dp-h844dp-night-xhdpi")
@SuppressWarnings("deprecation")
public class MetaSeesTest {
    private static final String LINE = "Meta can see this.";
    /** Material's error tone 60, the red the dark looks use. */
    private static final int DARK_RED = 0xFFFF5449;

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
        PauseForTests.resume();
    }

    @Test public void aSwitchMetaCanSeeLeadsWithTheRedMarkAndEndsWithTheRedLine() {
        // With the description under the name, so the red line follows it.
        Settings.DESCRIPTIONS_BEHIND_INFO.save(false);
        try {
            redMarkAndLine();
        } finally {
            Settings.DESCRIPTIONS_BEHIND_INFO.resetToDefault();
        }
    }

    private void redMarkAndLine() {
        page.navigation.navigate("Stories");
        String key = Settings.VIEW_STORIES_ANONYMOUSLY.key;
        CharSequence own = page.findPreference(key).getSummary();
        View row = rowView(key);
        int red = ScreenColors.current().light ? ScreenColors.current().error : DARK_RED;

        ImageView icon = row.findViewById(android.R.id.icon);
        Drawable mark = icon.getDrawable();
        assertNotNull(mark);
        assertEquals("the red ! in the icon's place", "Bang", mark.getClass().getSimpleName());
        assertNull("no tint over it", icon.getImageTintList());

        TextView summary = row.findViewById(android.R.id.summary);
        assertEquals(View.VISIBLE, summary.getVisibility());
        assertEquals(own + "\n" + LINE, summary.getText().toString());
        Spanned text = (Spanned) summary.getText();
        ForegroundColorSpan[] spans = text.getSpans(0, text.length(), ForegroundColorSpan.class);
        assertEquals(1, spans.length);
        assertEquals("only the last line is red", own.length() + 1, text.getSpanStart(spans[0]));
        assertEquals(text.length(), text.getSpanEnd(spans[0]));
        assertEquals(red, spans[0].getForegroundColor());
        // The row's own summary stays its own, so a search for its words finds what it found before.
        assertEquals(String.valueOf(own), String.valueOf(page.findPreference(key).getSummary()));
    }

    @Test public void aSwitchThatOnlyChangesThisPhoneGetsNeither() {
        page.navigation.navigate("News feed");
        String key = Settings.HIDE_FEED_REELS.key;
        View row = rowView(key);
        ImageView icon = row.findViewById(android.R.id.icon);
        assertNotEquals("Bang", icon.getDrawable().getClass().getSimpleName());
        TextView summary = row.findViewById(android.R.id.summary);
        assertEquals(String.valueOf(page.findPreference(key).getSummary()), summary.getText().toString());
        assertFalse(summary.getText().toString().contains(LINE));
    }

    /** With descriptions behind the "i", a marked switch keeps its red line in view and only the description goes. */
    @Test public void theRedLineStaysWhenTheDescriptionGoesBehindTheInfoMark() {
        Settings.DESCRIPTIONS_BEHIND_INFO.save(true);
        try {
            page.navigation.navigate("Stories");
            View row = rowView(Settings.VIEW_STORIES_ANONYMOUSLY.key);
            TextView summary = row.findViewById(android.R.id.summary);
            assertEquals("the red line went behind the i too", View.VISIBLE, summary.getVisibility());
            assertEquals(LINE, summary.getText().toString());
            TextView title = row.findViewById(android.R.id.title);
            assertNotNull("no info mark after the name", title.getCompoundDrawablesRelative()[2]);
        } finally {
            Settings.DESCRIPTIONS_BEHIND_INFO.resetToDefault();
        }
    }

    /** A search for "suspended" lists no marked switch: the line is painted, not part of the row. */
    @Test public void aSearchForSuspendedLeavesTheMarkedSwitchesOut() {
        page.navigation.search("suspended");
        ShadowLooper.idleMainLooper();
        for (int i = 0; i < list().getCount(); i++) {
            assertNotEquals(Settings.VIEW_STORIES_ANONYMOUSLY.key, item(i).getKey());
        }
    }

    private View rowView(String key) {
        for (int i = 0; i < list().getCount(); i++) {
            if (!key.equals(item(i).getKey())) continue;
            View row = list().getAdapter().getView(i, null, list());
            row.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            row.layout(0, 0, 780, row.getMeasuredHeight());
            return row;
        }
        throw new AssertionError("no visible row " + key);
    }

    private ListView list() { return dialog.getView().findViewById(android.R.id.list); }

    private Preference item(int position) { return (Preference) list().getItemAtPosition(position); }
}
