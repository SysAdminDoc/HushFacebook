/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.SwitchPreference;
import android.text.InputType;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import app.morphe.extension.shared.SettingsContextRule;

/**
 * Audio delay (#696) sits under Sound on Video and audio, a switch that starts off with the Sound
 * delay row right under it. The row takes a minus sign, keeps what it's given the way the delay
 * reads it, and says which way the sound moves.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@SuppressWarnings("deprecation")
public class SoundDelayRowTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.SKIP_SILENCE, PatchFamily.AUDIO_DELAY);
    }

    @After
    public void restore() {
        PatchFamily.inBuildForTests = null;
        ScreenColors.shown = null;
        Settings.AUDIO_DELAY.resetToDefault();
        Settings.AUDIO_DELAY_MS.resetToDefault();
    }

    @Test
    public void theSwitchAndItsRowFollowSkipSilentPartsAndStartOff() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            List<Preference> rows = rowsOf(page(controller));
            int silence = indexOfKey(rows, Settings.SKIP_SILENT_PARTS.key);
            int delay = indexOfKey(rows, Settings.AUDIO_DELAY.key);
            assertTrue("Skip silent parts is missing", silence >= 0);
            assertEquals(silence + 1, delay);
            SwitchPreference toggle = (SwitchPreference) rows.get(delay);
            assertEquals("Audio delay", String.valueOf(toggle.getTitle()));
            assertFalse(toggle.isChecked());
            assertFalse(Settings.AUDIO_DELAY.defaultValue);

            Preference row = rows.get(delay + 1);
            assertEquals(Settings.AUDIO_DELAY_MS.key, row.getKey());
            assertEquals("Sound delay", String.valueOf(row.getTitle()));
            assertEquals("The sound plays with the picture.", String.valueOf(row.getSummary()));
        }
    }

    @Test
    public void aBuildWithoutTheHookHasNeitherRow() {
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.SKIP_SILENCE);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            List<Preference> rows = rowsOf(page(controller));
            assertTrue(indexOfKey(rows, Settings.SKIP_SILENT_PARTS.key) >= 0);
            assertEquals(-1, indexOfKey(rows, Settings.AUDIO_DELAY.key));
            assertEquals(-1, indexOfKey(rows, Settings.AUDIO_DELAY_MS.key));
        }
    }

    @Test
    public void theRowTakesAMinusSignAndKeepsWhatTheDelayReads() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            ValueRows.PercentRow row = HushfacebookPreferenceFragment.audioDelayRow(controller.get());
            int type = row.getEditText().getInputType();
            assertEquals(InputType.TYPE_CLASS_NUMBER, type & InputType.TYPE_MASK_CLASS);
            assertTrue("no minus sign", (type & InputType.TYPE_NUMBER_FLAG_SIGNED) != 0);

            Preference.OnPreferenceChangeListener typing = row.getOnPreferenceChangeListener();
            assertTrue(typing.onPreferenceChange(row, "250"));
            assertTrue(typing.onPreferenceChange(row, "-250"));
            assertTrue(typing.onPreferenceChange(row, ""));
            String[][] kept = {{"-080", "-80"}, {"0040", "40"}, {"1500", "1000"}, {"-9999", "-1000"},
                    {"-0", "0"}, {"-", ""}, {"+5", ""}, {"5-", ""}};
            for (String[] typed : kept) {
                assertFalse("'" + typed[0] + "' saved as typed", typing.onPreferenceChange(row, typed[0]));
                assertEquals("'" + typed[0] + "'", typed[1], row.getText());
            }
        }
    }

    @Test
    public void theSummarySaysWhichWayTheSoundMoves() {
        assertEquals("The sound plays 250 ms after the picture.", HushfacebookPreferenceFragment.audioDelaySummary("250"));
        assertEquals("The sound plays 80 ms before the picture.", HushfacebookPreferenceFragment.audioDelaySummary("-80"));
        assertEquals("The sound plays 1000 ms after the picture.", HushfacebookPreferenceFragment.audioDelaySummary("4000"));
        assertEquals("The sound plays with the picture.", HushfacebookPreferenceFragment.audioDelaySummary(""));
        assertEquals("The sound plays with the picture.", HushfacebookPreferenceFragment.audioDelaySummary("0"));
        assertEquals("The sound plays with the picture.", HushfacebookPreferenceFragment.audioDelaySummary("x"));
    }

    private static HushfacebookPreferenceFragment page(ActivityController<Activity> controller) {
        HushfacebookPreferenceFragment page = new HushfacebookPreferenceFragment();
        controller.get().getFragmentManager().beginTransaction().add(android.R.id.content, page).commitNow();
        return page;
    }

    private static List<Preference> rowsOf(HushfacebookPreferenceFragment page) {
        List<Preference> rows = new ArrayList<>();
        collect(page.getPreferenceScreen(), rows);
        return rows;
    }

    private static void collect(PreferenceGroup group, List<Preference> rows) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference row = group.getPreference(i);
            if (row instanceof PreferenceGroup) collect((PreferenceGroup) row, rows);
            else rows.add(row);
        }
    }

    private static int indexOfKey(List<Preference> rows, String key) {
        for (int i = 0; i < rows.size(); i++) {
            if (key.equals(rows.get(i).getKey())) return i;
        }
        return -1;
    }
}
