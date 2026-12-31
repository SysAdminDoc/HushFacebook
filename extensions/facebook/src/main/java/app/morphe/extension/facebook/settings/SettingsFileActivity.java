/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

/**
 * Holds the file picker for Export settings and Import settings (#623), and the folder picker
 * for Keep a backup file. The picker used to answer
 * the settings page itself. When Android ended Facebook while the picker was up, which some phones
 * do to an app in the background within seconds, the page was gone when the answer came back: the
 * picker had already made the new file, nothing wrote to it, and it stayed at 0 bytes with no word
 * from Hushfacebook. Android brings this screen back with the answer instead, in a new process if
 * it has to, so an export is written either way and an import says what happened.
 *
 * <p>The patch declares it see-through, not reachable from other apps. It finishes as soon as the
 * picker answers, or for an export once the file is written: brought back in a new process, it's the
 * only screen Facebook has, and without it some phones end the process before the file is done.
 */
public final class SettingsFileActivity extends Activity {
    /**
     * Which row asked: {@link SettingsBackupPreference#EXPORT}, {@link SettingsBackupPreference#IMPORT}
     * or {@link SettingsBackupPreference#BACKUP_FOLDER}.
     */
    static final String EXTRA_ACTION = "hushfacebook_settings_file_action";

    /** The longest it stays for an export. Its app can take longer, and a screen nobody sees keeps every tap. */
    static final long HOLD_MS = 5_000;

    /** The intent that opens this screen for [action] from [context]. */
    static Intent open(Context context, int action) {
        return new Intent(context, SettingsFileActivity.class)
                .putExtra(EXTRA_ACTION, action)
                // Opening it is part of the settings screen, not the person leaving Facebook.
                .addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION | Intent.FLAG_ACTIVITY_NO_ANIMATION);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Brought back after Android ended Facebook: the picker is still up or its answer is on the
        // way, so it isn't asked for twice.
        if (savedInstanceState != null) return;
        int action = getIntent().getIntExtra(EXTRA_ACTION, 0);
        Intent picker = SettingsBackupPreference.picker(action);
        if (picker == null) {
            finish();
            return;
        }
        try {
            startActivityForResult(picker, action);
        } catch (ActivityNotFoundException missing) {
            Logger.printInfo(() -> "No file picker for the settings file");
            SettingsBackupPreference.noPicker();
            finish();
        } catch (RuntimeException error) {
            Logger.printInfo(() -> "Could not open the file picker: " + error.getClass().getSimpleName());
            SettingsBackupPreference.pickerFailed();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        try {
            SettingsBackupPreference.picked(getApplicationContext(), requestCode, resultCode, data);
        } catch (Throwable failure) {
            Logger.printException(() -> "Settings file: the picker's answer failed", failure);
        }
        if (requestCode == SettingsBackupPreference.EXPORT && SettingsBackupPreference.whenDone(this::finish)) {
            new Handler(Looper.getMainLooper()).postDelayed(this::finish, HOLD_MS);
            return;
        }
        finish();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }
}
