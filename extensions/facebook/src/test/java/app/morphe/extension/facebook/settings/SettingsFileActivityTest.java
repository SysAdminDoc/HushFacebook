/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.UriPermission;
import android.net.Uri;
import android.os.Bundle;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;

/**
 * The screen that holds the settings file picker (#623). Android can end Facebook while the
 * picker is up and bring this screen back with the picker's answer in a new process, so the
 * answer has to be written from here, with no settings page around, and never asked for twice.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SettingsFileActivityTest {
    private static final String AUTHORITY = "settings-file-test";

    @Before
    public void startClean() {
        Utils.setContext(RuntimeEnvironment.getApplication());
        for (BooleanSetting setting : SettingsBackup.ALLOWLIST) setting.resetToDefault();
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        ShadowToast.reset();
        SettingsFileProvider.install(AUTHORITY);
    }

    @After
    public void restore() throws Exception {
        Utils.awaitBackgroundTasksForTests();
        ShadowLooper.idleMainLooper();
        for (BooleanSetting setting : SettingsBackup.ALLOWLIST) setting.resetToDefault();
        PatchFamily.inBuildForTests = null;
    }

    /**
     * The settings page hands every picker's answer to the backup rows first, so a code shared
     * with the font or picture pickers sends that picker's answer to the wrong row (the emoji
     * font file's went to Keep a backup file's folder).
     */
    @Test
    public void everyPickerThePageAnswersHasItsOwnRequestCode() {
        int[] codes = {
                SettingsBackupPreference.EXPORT,
                SettingsBackupPreference.IMPORT,
                SettingsBackupPreference.BACKUP_FOLDER,
                FontFilePreference.PICK_FONT,
                FontFilePreference.PICK_EMOJI_FONT,
                HeaderPicturePreference.PICK_PICTURE,
                HeaderPicturePreference.PICK_FEED_PICTURE,
        };
        assertEquals("request codes shared by two pickers", codes.length,
                java.util.Arrays.stream(codes).distinct().count());
    }

    private static Intent opened(int action) {
        return SettingsFileActivity.open(RuntimeEnvironment.getApplication(), action);
    }

    @Test
    public void exportOpensTheSavePickerWithTheSuggestedName() {
        Intent open = opened(SettingsBackupPreference.EXPORT);
        assertTrue("opening the picker isn't the person leaving Facebook",
                (open.getFlags() & Intent.FLAG_ACTIVITY_NO_USER_ACTION) != 0);
        Activity screen = Robolectric.buildActivity(SettingsFileActivity.class, open).create().get();
        ShadowActivity.IntentForResult picker = shadowOf(screen).getNextStartedActivityForResult();
        assertNotNull("export opened no picker", picker);
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, picker.intent.getAction());
        assertEquals(SettingsBackupPreference.MIME_TYPE, picker.intent.getType());
        assertTrue(picker.intent.getStringExtra(Intent.EXTRA_TITLE).startsWith("hushfacebook-settings-"));
        assertEquals(SettingsBackupPreference.EXPORT, picker.requestCode);
    }

    @Test
    public void importOpensTheOpenPicker() {
        Activity screen = Robolectric.buildActivity(SettingsFileActivity.class, opened(SettingsBackupPreference.IMPORT))
                .create().get();
        ShadowActivity.IntentForResult picker = shadowOf(screen).getNextStartedActivityForResult();
        assertNotNull("import opened no picker", picker);
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.intent.getAction());
        assertEquals(SettingsBackupPreference.IMPORT, picker.requestCode);
    }

    @Test
    public void aScreenBroughtBackDoesNotOpenASecondPicker() {
        Activity screen = Robolectric.buildActivity(SettingsFileActivity.class, opened(SettingsBackupPreference.EXPORT))
                .create(new Bundle()).get();
        assertNull("a screen Android brought back asked for the file again",
                shadowOf(screen).getNextStartedActivityForResult());
    }

    @Test
    public void anUnknownRowOpensNothingAndCloses() {
        Activity screen = Robolectric.buildActivity(SettingsFileActivity.class, opened(0)).create().get();
        assertNull(shadowOf(screen).getNextStartedActivityForResult());
        assertTrue(screen.isFinishing());
    }

    /**
     * The bug: Facebook ended while the picker was up, so no settings page exists when the answer
     * comes, and the file the picker made stayed empty. Here the brought-back screen writes it.
     */
    @Test
    public void anExportAnsweredAfterFacebookWasEndedStillWritesTheFile() throws Exception {
        Uri uri = SettingsFileProvider.put(AUTHORITY, "export.json", new byte[0]);
        SettingsFileActivity screen = Robolectric.buildActivity(SettingsFileActivity.class,
                opened(SettingsBackupPreference.EXPORT)).create(new Bundle()).get();
        screen.onActivityResult(SettingsBackupPreference.EXPORT, Activity.RESULT_OK, new Intent().setData(uri));
        Utils.awaitBackgroundTasksForTests();
        ShadowLooper.idleMainLooper();
        byte[] written = SettingsFileProvider.get(uri);
        assertTrue("the export left the file empty", written.length > 0);
        assertEquals(SettingsBackup.savedNow().file(), new String(written, StandardCharsets.UTF_8));
        assertEquals("Settings exported.", ShadowToast.getTextOfLatestToast());
        assertTrue(screen.isFinishing());
    }

    /**
     * Brought back after Facebook was ended, this is the only screen Facebook has, and some phones
     * end an app with none within seconds (#623). So it stays until the file is written.
     */
    @Test
    public void theScreenStaysUntilTheFileIsWritten() throws Exception {
        Uri uri = SettingsFileProvider.put(AUTHORITY, "export.json", new byte[0]);
        SettingsFileProvider.stall = new CountDownLatch(1);
        SettingsFileActivity screen = Robolectric.buildActivity(SettingsFileActivity.class,
                opened(SettingsBackupPreference.EXPORT)).create(new Bundle()).get();
        screen.onActivityResult(SettingsBackupPreference.EXPORT, Activity.RESULT_OK, new Intent().setData(uri));
        ShadowLooper.idleMainLooper();
        assertFalse("the screen went with the file still empty", screen.isFinishing());

        SettingsFileProvider.stall.countDown();
        Utils.awaitBackgroundTasksForTests();
        ShadowLooper.idleMainLooper();
        assertTrue("the screen stayed after the file was done", screen.isFinishing());
        assertTrue(SettingsFileProvider.get(uri).length > 0);
    }

    /**
     * Android ties the picker's grant to the screen its answer comes to, and a slow app can outlast
     * that screen (#623). While the worker still has the file to open, Facebook holds a grant of its
     * own, and gives it back when the file is done. A close waits for it too.
     */
    @Test
    public void theGrantOutlivesTheScreenUntilTheFileIsWritten() throws Exception {
        ContentResolver resolver = RuntimeEnvironment.getApplication().getContentResolver();
        Uri uri = SettingsFileProvider.put(AUTHORITY, "export.json", new byte[0]);
        SettingsFileProvider.stall = new CountDownLatch(1);
        SettingsFileActivity screen = Robolectric.buildActivity(SettingsFileActivity.class,
                opened(SettingsBackupPreference.EXPORT)).create(new Bundle()).get();
        screen.onActivityResult(SettingsBackupPreference.EXPORT, Activity.RESULT_OK, new Intent().setData(uri));
        ShadowLooper.idleMainLooper(SettingsFileActivity.HOLD_MS, TimeUnit.MILLISECONDS);
        assertTrue("a slow app kept the unseen screen up", screen.isFinishing());
        List<UriPermission> held = new ArrayList<>(resolver.getPersistedUriPermissions());
        assertEquals("the grant went with the screen", 1, held.size());
        assertEquals(uri, held.get(0).getUri());
        assertTrue(held.get(0).isWritePermission() && held.get(0).isReadPermission());
        assertTrue("a close wouldn't wait for the file", SettingsBackupPreference.running());

        SettingsFileProvider.stall.countDown();
        Utils.awaitBackgroundTasksForTests();
        ShadowLooper.idleMainLooper();
        assertEquals("Settings exported.", ShadowToast.getTextOfLatestToast());
        assertTrue("the grant stayed after the export", resolver.getPersistedUriPermissions().isEmpty());
        assertFalse(SettingsBackupPreference.running());
    }

    @Test
    public void aCancelledPickerWritesNothingAndSaysNothing() {
        Activity screen = Robolectric.buildActivity(SettingsFileActivity.class, opened(SettingsBackupPreference.EXPORT))
                .create().get();
        ShadowActivity.IntentForResult picker = shadowOf(screen).getNextStartedActivityForResult();
        shadowOf(screen).receiveResult(picker.intent, Activity.RESULT_CANCELED, null);
        ShadowLooper.idleMainLooper();
        assertNull(ShadowToast.getTextOfLatestToast());
        assertTrue(screen.isFinishing());
    }

    /** An import needs the settings page for its preview; with none left it says to pick the file again. */
    @Test
    public void anImportAnsweredWithNoSettingsPageLeftSaysToTryAgain() throws Exception {
        SettingsBackupPreference.forgetPageForTests();
        SettingsFileActivity screen = Robolectric.buildActivity(SettingsFileActivity.class,
                opened(SettingsBackupPreference.IMPORT)).create(new Bundle()).get();
        Uri uri = SettingsFileProvider.put(AUTHORITY, "import.json", SettingsBackup.savedNow().file().getBytes(StandardCharsets.UTF_8));
        screen.onActivityResult(SettingsBackupPreference.IMPORT, Activity.RESULT_OK, new Intent().setData(uri));
        ShadowLooper.idleMainLooper();
        assertEquals("Facebook was closed. Import the file again.", ShadowToast.getTextOfLatestToast());
        assertTrue(screen.isFinishing());
    }

    /** With nothing on the phone to answer the picker, the screen says so and closes. */
    @Test
    public void aPhoneWithNoFilePickerSaysSoAndCloses() {
        org.robolectric.shadows.ShadowApplication application = shadowOf(RuntimeEnvironment.getApplication());
        application.checkActivities(true);
        try {
            Activity screen = Robolectric.buildActivity(SettingsFileActivity.class, opened(SettingsBackupPreference.EXPORT))
                    .create().get();
            ShadowLooper.idleMainLooper();
            assertEquals("This phone has no file picker.",
                    ShadowToast.getTextOfLatestToast());
            assertTrue(screen.isFinishing());
        } finally {
            application.checkActivities(false);
        }
    }
}
