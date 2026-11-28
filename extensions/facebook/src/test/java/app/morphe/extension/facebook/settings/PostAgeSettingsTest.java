/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.os.Bundle;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.widget.TextView;

import org.json.JSONObject;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

import app.morphe.extension.facebook.feed.PostAge;
import app.morphe.extension.shared.SettingsContextRule;

/**
 * Hide posts older than's row (#627): a list right under Hide posts with more reactions than on the
 * News feed page, with Hide posts by words in the build, starting on Off. Its summary says what the
 * choice does, and each choice goes in a settings file as its file value and comes back only as one
 * this build offers.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@SuppressWarnings("deprecation")
public class PostAgeSettingsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final List<String> ENTRIES = Arrays.asList("Off", "12 hours", "1 day", "3 days", "1 week");

    @Before
    public void start() {
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.POST_WORDS);
    }

    @After
    public void restore() {
        PatchFamily.inBuildForTests = null;
        ScreenColors.shown = null;
        Settings.HIDE_POSTS_OLDER_THAN.resetToDefault();
        Settings.HIDE_POSTS_OVER_REACTIONS.resetToDefault();
    }

    @Test
    public void theRowFollowsTheReactionCeilingAndStartsOnOff() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            List<Preference> rows = rowsOf(page(controller));
            int ceiling = indexOfKey(rows, Settings.HIDE_POSTS_OVER_REACTIONS.key);
            assertTrue("Hide posts with more reactions than is missing", ceiling >= 0);
            assertEquals(ceiling + 1, indexOfKey(rows, Settings.HIDE_POSTS_OLDER_THAN.key));
            ValueRows.PostAgeRow row = (ValueRows.PostAgeRow) rows.get(ceiling + 1);
            assertEquals("Hide posts older than", String.valueOf(row.getTitle()));
            assertEquals("Hide posts older than", String.valueOf(row.getDialogTitle()));
            assertEquals(ENTRIES, texts(row.getEntries()));
            List<String> values = new ArrayList<>();
            for (PostAge age : PostAge.values()) values.add(age.name());
            assertEquals(values, texts(row.getEntryValues()));
            assertEquals(PostAge.OFF, Settings.HIDE_POSTS_OLDER_THAN.get());
            assertEquals("OFF", row.getValue());
            assertEquals("Posts stay however old they are.", String.valueOf(row.getSummary()));

            row.setValue("ONE_DAY");
            ShadowLooper.idleMainLooper();
            assertEquals(PostAge.ONE_DAY, Settings.HIDE_POSTS_OLDER_THAN.savedValue());
            assertEquals("Hides posts older than 1 day, going by when each one was posted. Ads stay.",
                    String.valueOf(row.getSummary()));
            row.setValue("TWELVE_HOURS");
            assertEquals("Hides posts older than 12 hours, going by when each one was posted. Ads stay.",
                    String.valueOf(row.getSummary()));
            row.setValue("OFF");
            assertEquals("Posts stay however old they are.", String.valueOf(row.getSummary()));
        }
        // A saved age shows on the row the page builds.
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.ONE_WEEK);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            List<Preference> rows = rowsOf(page(controller));
            Preference row = rows.get(indexOfKey(rows, Settings.HIDE_POSTS_OLDER_THAN.key));
            assertEquals("ONE_WEEK", ((ValueRows.PostAgeRow) row).getValue());
            assertEquals("Hides posts older than 1 week, going by when each one was posted. Ads stay.",
                    String.valueOf(row.getSummary()));
        }
    }

    @Test
    public void withoutHidePostsByWordsInTheBuildTheRowDoesntShow() {
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.FULL_POST_TEXT);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            assertEquals(-1, indexOfKey(rowsOf(page(controller)), Settings.HIDE_POSTS_OLDER_THAN.key));
        }
    }

    /** Each choice goes out as its file value and comes back as itself. */
    @Test
    public void eachChoiceRoundTripsThroughASettingsFile() throws Exception {
        assertEquals("hushfacebook_hide_posts_older_than", SettingsBackup.AGE.key);
        assertTrue(SettingsBackup.VALUES.contains(Settings.HIDE_POSTS_OLDER_THAN));
        for (PostAge age : PostAge.values()) {
            Settings.HIDE_POSTS_OLDER_THAN.save(age);
            String file = SettingsBackup.create();
            JSONObject settings = new JSONObject(file).getJSONObject("settings");
            assertEquals(age.fileValue, settings.get(SettingsBackup.AGE.key));
            Settings.HIDE_POSTS_OLDER_THAN.save(age == PostAge.THREE_DAYS ? PostAge.ONE_DAY : PostAge.THREE_DAYS);

            SettingsBackup.Snapshot snapshot = SettingsBackup.parse(file);
            assertEquals(age, snapshot.postAge);
            assertEquals(age, snapshot.postAgeChange());
            assertEquals(Collections.singletonMap(SettingsBackup.AGE, age), snapshot.changes());
            assertEquals(1, SettingsBackup.apply(snapshot));
            assertEquals(age, Settings.HIDE_POSTS_OLDER_THAN.savedValue());
            assertNull("the age is already the file's", SettingsBackup.parse(file).postAgeChange());
            assertEquals("a file read back is the file", file, SettingsBackup.create());
        }
    }

    /** A value this build doesn't offer refuses the whole file, and a file from before the age leaves it alone. */
    @Test
    public void onlyAChoiceThisBuildOffersComesBack() throws Exception {
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.THREE_DAYS);
        String file = SettingsBackup.create();
        for (Object refused : new Object[]{"ONE_DAY", "1 day", "1day", "24", "", 1, true, JSONObject.NULL}) {
            refuses(file, SettingsBackup.AGE.key, refused);
        }
        assertEquals("a refused file wrote something", PostAge.THREE_DAYS, Settings.HIDE_POSTS_OLDER_THAN.savedValue());

        JSONObject older = new JSONObject(file);
        older.getJSONObject("settings").remove(SettingsBackup.AGE.key);
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.ONE_WEEK);
        SettingsBackup.Snapshot snapshot = SettingsBackup.parse(older.toString());
        assertNull(snapshot.postAge);
        assertNull(snapshot.postAgeChange());
        SettingsBackup.apply(snapshot);
        assertEquals(PostAge.ONE_WEEK, Settings.HIDE_POSTS_OLDER_THAN.savedValue());

        // A preview kept across a rebuild keeps it, and only one this build offers comes back.
        Bundle state = SettingsBackup.parse(file).toBundle();
        assertEquals(PostAge.THREE_DAYS, SettingsBackup.Snapshot.fromBundle(state).postAge);
        state.putString("hide_posts_older_than", "THREE_DAYS");
        assertNull(SettingsBackup.Snapshot.fromBundle(state).postAge);
    }

    @Test
    public void theImportSentencesNameTheChoice() throws Exception {
        assertEquals("The feed won't hide posts for how old they are.",
                SettingsBackupPreference.postAgeSentence(PostAge.OFF));
        assertEquals("The feed will hide posts older than 12 hours.",
                SettingsBackupPreference.postAgeSentence(PostAge.TWELVE_HOURS));
        assertEquals("The feed will hide posts older than 3 days.",
                SettingsBackupPreference.postAgeSentence(PostAge.THREE_DAYS));

    }

    /** The import preview says what the feed will do with the file's age. */
    @Test
    public void thePreviewSaysWhatTheFeedWillDo() throws Exception {
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.ONE_DAY);
        String file = SettingsBackup.create();
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.OFF);
        PatchFamily.inBuildForTests = EnumSet.noneOf(PatchFamily.class);
        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup().visible();
        try {
            HushfacebookPreferenceFragment page = SettingsL10nTest.pageOf(SettingsL10nTest.show(controller.get()));
            page.pendingImport = SettingsBackup.parse(file).toBundle();
            SettingsBackupPreference.showPreview(page);
            assertNotNull(page.importPreview);
            TextView message = page.importPreview.findViewById(android.R.id.message);
            String shown = String.valueOf(message.getText());
            assertTrue(shown, shown.contains("The feed will hide posts older than 1 day."));
            page.importPreview.dismiss();
        } finally {
            controller.close();
            ShadowLooper.idleMainLooper();
        }
    }

    private static void refuses(String file, String key, Object refused) throws Exception {
        JSONObject hostile = new JSONObject(file);
        hostile.getJSONObject("settings").put(key, refused);
        try {
            SettingsBackup.parse(hostile.toString());
            fail("a file with " + key + " = " + refused + " was read");
        } catch (SettingsBackup.Rejected rejected) {
            assertEquals(key + " = " + refused, SettingsBackup.Reason.VALUE, rejected.reason);
        }
    }

    private static List<String> texts(CharSequence[] items) {
        List<String> texts = new ArrayList<>();
        for (CharSequence item : items) texts.add(String.valueOf(item));
        return texts;
    }

    private static HushfacebookPreferenceFragment page(ActivityController<Activity> controller) {
        HushfacebookPreferenceFragment page = (HushfacebookPreferenceFragment)
                controller.get().getFragmentManager().findFragmentById(android.R.id.content);
        if (page != null) return page;
        page = new HushfacebookPreferenceFragment();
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
