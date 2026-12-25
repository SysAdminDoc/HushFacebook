/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import android.preference.Preference;
import android.preference.SwitchPreference;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.Utils;

/**
 * Keep a backup file: a folder picked once, and the settings file written there again a moment
 * after any change, under a name with both versions, until the folder can't be reached.
 */
@RunWith(RobolectricTestRunner.class)
@SuppressWarnings("deprecation")
public class BackupFileTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int GRANT = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final String SAVED = "Backup file saved in that folder.";
    private static final String LOST = "Hushfacebook can't reach the backup folder anymore, so Keep a backup file is off. "
            + "Turn it on to pick a folder again.";

    @Before
    public void start() {
        BackupFolderProvider.install();
        BackupFile.forgetForTests();
        ReleaseCheck.versionForTests = "0.31.0";
        ReleaseCheck.facebookForTests = "591.0.0.53.61";
        ShadowToast.reset();
    }

    @After
    public void restore() throws Exception {
        settle();
        BackupFile.forgetForTests();
        BackupFile.Stored.ON.resetToDefault();
        BackupFile.Stored.FOLDER.resetToDefault();
        Settings.HIDE_SUGGESTED_POSTS.resetToDefault();
        Settings.SEEN_SHARE_ITEMS.resetToDefault();
        ReleaseCheck.versionForTests = null;
        ReleaseCheck.facebookForTests = null;
        PatchFamily.inBuildForTests = null;
        for (android.content.UriPermission held : new ArrayList<>(resolver().getPersistedUriPermissions())) {
            resolver().releasePersistableUriPermission(held.getUri(), GRANT);
        }
    }

    private static ContentResolver resolver() {
        return RuntimeEnvironment.getApplication().getContentResolver();
    }

    private static final String NAME = "hushfacebook-settings-backup-0.31.0-facebook-591.0.0.53.61.json";

    /** Picks the test folder, as the picker answers with it granted. */
    private static void pickFolder() throws Exception {
        Intent answer = new Intent().setData(BackupFolderProvider.tree()).addFlags(GRANT
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        BackupFile.picked(RuntimeEnvironment.getApplication(), Activity.RESULT_OK, answer);
        settle();
    }

    private static void settle() throws Exception {
        for (int round = 0; round < 3; round++) {
            Utils.awaitBackgroundTasksForTests();
            ShadowLooper.idleMainLooper();
        }
    }

    /** Moves the main thread's clock on by [ms] and lets what that sets off finish. */
    private static void pass(long ms) throws Exception {
        ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS);
        settle();
    }

    @Test
    public void itIsOffUntilAFolderIsPickedAndWritesNothingMeanwhile() throws Exception {
        assertFalse(BackupFile.Stored.ON.savedValue());
        assertFalse(BackupFile.on());
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS * 2);
        assertEquals(0, BackupFolderProvider.names().length);

        // Backing out of the picker leaves it off, with nothing said.
        BackupFile.picked(RuntimeEnvironment.getApplication(), Activity.RESULT_CANCELED, null);
        settle();
        assertFalse(BackupFile.on());
        assertNull(ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void pickingAFolderTurnsItOnAndWritesTheFileThereAtOnce() throws Exception {
        pickFolder();
        assertTrue(BackupFile.on());
        assertEquals(BackupFolderProvider.tree().toString(), BackupFile.Stored.FOLDER.savedValue());
        assertEquals("the folder's grant is kept across restarts", 1, resolver().getPersistedUriPermissions().size());
        assertArrayEquals(new String[]{NAME}, BackupFolderProvider.names());
        assertEquals(SettingsBackup.create(), BackupFolderProvider.read(NAME));
        assertEquals(SAVED, ShadowToast.getTextOfLatestToast());
    }

    /** The file goes out WAIT_MS after the last change of a run of them, once. */
    @Test
    public void aChangeIsWrittenAMomentAfterTheLastOneOfARun() throws Exception {
        pickFolder();
        int writes = BackupFolderProvider.writes.get();
        String before = BackupFolderProvider.read(NAME);
        ShadowToast.reset();

        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS - 1000);
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS - 1);
        assertEquals("written before the wait was over", before, BackupFolderProvider.read(NAME));
        assertEquals(writes, BackupFolderProvider.writes.get());

        pass(1);
        assertEquals(writes + 1, BackupFolderProvider.writes.get());
        assertEquals(SettingsBackup.create(), BackupFolderProvider.read(NAME));
        assertFalse(before.equals(BackupFolderProvider.read(NAME)));
        assertEquals("the same file, written over", 1, BackupFolderProvider.names().length);
        assertEquals(1, BackupFolderProvider.created.get());
        assertNull("a write after a change is quiet", ShadowToast.getTextOfLatestToast());
    }

    /** A change a settings file doesn't carry, such as a list a hook keeps, leaves the file as it is. */
    @Test
    public void aChangeThatLeavesTheFileAsItIsWritesNothing() throws Exception {
        pickFolder();
        int writes = BackupFolderProvider.writes.get();
        Settings.SEEN_SHARE_ITEMS.save("copy_link");
        pass(BackupFile.WAIT_MS);
        assertEquals(writes, BackupFolderProvider.writes.get());
    }

    @Test
    public void theNameCarriesTheBundleAndTheFacebookVersion() throws Exception {
        assertEquals(NAME, BackupFile.fileName());
        ReleaseCheck.versionForTests = "0.31.0-dev.2";
        ReleaseCheck.facebookForTests = "591.0.0/53 61";
        assertEquals("hushfacebook-settings-backup-0.31.0-dev.2-facebook-591.0.0_53_61.json", BackupFile.fileName());
        ReleaseCheck.versionForTests = "";
        assertEquals("hushfacebook-settings-backup-unknown-facebook-591.0.0_53_61.json", BackupFile.fileName());

        // After an update the next write starts a file of its own, and the one before stays.
        ReleaseCheck.versionForTests = "0.31.0";
        ReleaseCheck.facebookForTests = "591.0.0.53.61";
        pickFolder();
        ReleaseCheck.facebookForTests = "592.0.0.40.10";
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS);
        assertArrayEquals(new String[]{NAME, "hushfacebook-settings-backup-0.31.0-facebook-592.0.0.40.10.json"},
                BackupFolderProvider.names());
    }

    /** Import settings reads the backup file like any export. */
    @Test
    public void importTakesTheBackupFileBack() throws Exception {
        pickFolder();
        boolean saved = Settings.HIDE_SUGGESTED_POSTS.savedValue();
        Settings.HIDE_SUGGESTED_POSTS.save(!saved);
        pass(BackupFile.WAIT_MS);
        String file = BackupFolderProvider.read(NAME);
        SettingsBackup.Snapshot read = SettingsBackup.parse(file);
        Settings.HIDE_SUGGESTED_POSTS.save(saved);
        SettingsBackup.apply(read);
        assertEquals(!saved, Settings.HIDE_SUGGESTED_POSTS.savedValue());
    }

    /** A grant taken back, in Android's settings or by the folder's app, turns the switch off and says so. */
    @Test
    public void aFolderThatCantBeReachedTurnsItOffWithAToast() throws Exception {
        pickFolder();
        ShadowToast.reset();
        resolver().releasePersistableUriPermission(BackupFolderProvider.tree(), GRANT);
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS);
        assertFalse(BackupFile.on());
        assertFalse(BackupFile.Stored.ON.savedValue());
        assertEquals("", BackupFile.Stored.FOLDER.savedValue());
        assertEquals(LOST, ShadowToast.getTextOfLatestToast());

        // Off, later changes write nothing and say nothing more.
        int writes = BackupFolderProvider.writes.get();
        ShadowToast.reset();
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS);
        assertEquals(writes, BackupFolderProvider.writes.get());
        assertNull(ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void aDeletedFolderTurnsItOffWithAToastToo() throws Exception {
        pickFolder();
        ShadowToast.reset();
        BackupFolderProvider.gone = true;
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS);
        assertFalse(BackupFile.on());
        assertEquals(LOST, ShadowToast.getTextOfLatestToast());
        assertEquals("the grant goes back with the switch", 0, resolver().getPersistedUriPermissions().size());
    }

    /** Any other failure keeps the switch on, and the next change tries again. */
    @Test
    public void aWriteThatFailsOtherwiseIsTriedAgainAfterTheNextChange() throws Exception {
        pickFolder();
        ShadowToast.reset();
        BackupFolderProvider.writeFailure = new IllegalStateException("busy");
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS);
        assertTrue(BackupFile.on());
        assertNull(ShadowToast.getTextOfLatestToast());

        BackupFolderProvider.writeFailure = null;
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS);
        assertEquals(SettingsBackup.create(), BackupFolderProvider.read(NAME));
    }

    @Test
    public void turningItOffGivesTheFolderBackAndStopsTheWrites() throws Exception {
        pickFolder();
        BackupFile.turnOff(RuntimeEnvironment.getApplication());
        assertFalse(BackupFile.on());
        assertEquals(0, resolver().getPersistedUriPermissions().size());
        int writes = BackupFolderProvider.writes.get();
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS);
        assertEquals(writes, BackupFolderProvider.writes.get());
    }

    /** A Facebook start with the switch on follows changes from then on, with no page opened. */
    @Test
    public void aStartWithTheSwitchOnFollowsChanges() throws Exception {
        pickFolder();
        BackupFile.forgetForTests();
        String before = BackupFolderProvider.read(NAME);
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS);
        assertEquals("nothing followed changes before the start", before, BackupFolderProvider.read(NAME));

        BackupFile.onFacebookStart();
        Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
        pass(BackupFile.WAIT_MS);
        assertEquals(SettingsBackup.create(), BackupFolderProvider.read(NAME));
    }

    /** The row follows Import settings on the main page, a switch whose tap asks for the folder first. */
    @Test
    public void theRowBesideExportAsksForAFolderAndTurnsOnOnceThereIsOne() throws Exception {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            HushfacebookPreferenceFragment page = SettingsL10nTest.pageOf(SettingsL10nTest.show(activity));
            Preference found = page.findPreference(BackupFile.ROW);
            assertTrue("no Keep a backup file row", found instanceof SwitchPreference);
            SettingsRows.BackupFileRow row = (SettingsRows.BackupFileRow) found;
            assertEquals("Keep a backup file", String.valueOf(row.getTitle()));
            assertFalse(row.isChecked());
            assertFalse("it stores nothing of its own", row.isPersistent());

            row.onClick();
            assertFalse("on before a folder was picked", row.isChecked());
            Intent opened = shadowOf(activity).getNextStartedActivity();
            assertNotNull("the tap opened nothing", opened);
            assertEquals(SettingsFileActivity.class.getName(), opened.getComponent().getClassName());
            Activity holding = Robolectric.buildActivity(SettingsFileActivity.class, opened).create().get();
            ShadowActivity.IntentForResult picker = shadowOf(holding).getNextStartedActivityForResult();
            assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE, picker.intent.getAction());
            shadowOf(holding).receiveResult(picker.intent, Activity.RESULT_OK,
                    new Intent().setData(BackupFolderProvider.tree()).addFlags(GRANT | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION));
            settle();
            assertTrue(row.isChecked());
            assertArrayEquals(new String[]{NAME}, BackupFolderProvider.names());

            // Its switch follows the folder: lost, the row on the page goes off too.
            resolver().releasePersistableUriPermission(BackupFolderProvider.tree(), GRANT);
            Settings.HIDE_SUGGESTED_POSTS.save(!Settings.HIDE_SUGGESTED_POSTS.savedValue());
            pass(BackupFile.WAIT_MS);
            assertFalse(row.isChecked());

            // A tap on it while on turns it off at once.
            pickFolder();
            while (shadowOf(activity).getNextStartedActivity() != null) {
                // The picker the holding screen opened is still on record; the tap below must add nothing.
            }
            assertTrue(row.isChecked());
            row.onClick();
            assertFalse(row.isChecked());
            assertFalse(BackupFile.on());
            assertNull("turning it off opened something", shadowOf(activity).getNextStartedActivity());
        }
    }
}
