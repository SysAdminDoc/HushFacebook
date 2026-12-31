/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;

import androidx.annotation.Nullable;

import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Keep a backup file: one settings file in a folder the person picked once, saved again
 * {@link #WAIT_MS} after the last setting change, so an uninstall, a new signing key or a move
 * to another install method doesn't take the settings with it. The file is what Export settings
 * writes, so Import settings reads it like any export. Its name carries this Hushfacebook's and
 * this Facebook's version ({@link #fileName}); after an update a new file starts beside the old
 * one, which stays as the backup of the versions before.
 *
 * <p>The folder is a document tree Android's picker granted, kept across restarts. When that
 * grant is gone, or the folder is, the switch goes off and a toast says so: a backup that has
 * stopped being written must not look as if it still is. A write that fails for another reason
 * is tried again after the next change.
 *
 * <p>What's written is read on the main thread, where a reset or an import is never halfway,
 * and written on a worker, one write at a time. A change that doesn't change the file (a
 * counter, a list a hook keeps) writes nothing.
 */
public final class BackupFile {
    /** The row's key. It saves into {@link Stored}, not a setting of its own. */
    static final String ROW = "action_backup_file";

    /** How long after the last change the file is written, so a run of taps writes once. */
    static final long WAIT_MS = 3_000L;

    /** Where the file lives, for a file picker: the same type as an export. */
    private static final String MIME_TYPE = SettingsBackupPreference.MIME_TYPE;

    /**
     * The switch and its folder. Neither is in a settings file or in Settings: a folder grant
     * belongs to this phone, and a file turning the switch on elsewhere would point at a folder
     * nobody picked there. Both keep working while Hushfacebook is paused, which changes nothing
     * about Facebook.
     */
    static final class Stored {
        static final BooleanSetting ON = new BooleanSetting("hushfacebook_backup_file", false, false, false);
        static final StringSetting FOLDER = new StringSetting("hushfacebook_backup_folder", "", false, false);

        static {
            Setting.keepWhenPaused(ON, FOLDER);
        }
    }

    /** What a write came to. */
    enum Outcome {
        WRITTEN,
        /** The grant or the folder is gone. */
        LOST,
        /** Anything else, tried again after the next change. */
        FAILED
    }

    @Nullable
    private static Handler main;
    private static boolean listening;
    /** A write is on the worker. Main thread only, like the fields below. */
    static boolean writing;
    /** A change came while a write was on the worker. */
    private static boolean again;
    /** The first write after the switch went on says how it went. */
    private static boolean announce;
    /** The last file written and where, so a change that leaves it the same writes nothing. */
    @Nullable
    private static String lastText;
    @Nullable
    private static String lastPlace;

    /** The row on the page now, which follows the switch when it goes off by itself. */
    private static WeakReference<SettingsRows.BackupFileRow> row = new WeakReference<>(null);

    private static final SharedPreferences.OnSharedPreferenceChangeListener CHANGED = (prefs, key) -> {
        if (Stored.ON.key.equals(key) || Stored.FOLDER.key.equals(key)) return;
        changed();
    };

    private static final Runnable WRITE = BackupFile::writeNow;

    private BackupFile() {
    }

    /** Whether a write of the file is on the worker, for a close that should wait for it. Main thread only. */
    public static boolean running() {
        return writing;
    }

    static boolean on() {
        return Stored.ON.savedValue() && !Stored.FOLDER.savedValue().isEmpty();
    }

    /** Called once per Facebook start, in the main process: with the switch on, changes are followed. */
    static void onFacebookStart() {
        try {
            if (on()) listen();
        } catch (Throwable failure) {
            Logger.printException(() -> "Backup file: could not start", failure);
        }
    }

    private static Handler main() {
        Handler handler = main;
        if (handler == null) main = handler = new Handler(Looper.getMainLooper());
        return handler;
    }

    private static void listen() {
        if (listening) return;
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(CHANGED);
        listening = true;
    }

    /** A setting changed: the file is written {@link #WAIT_MS} after the last of a run of changes. */
    static void changed() {
        if (!on()) return;
        Handler handler = main();
        handler.removeCallbacks(WRITE);
        handler.postDelayed(WRITE, WAIT_MS);
    }

    static void showing(SettingsRows.BackupFileRow shown) {
        row = new WeakReference<>(shown);
    }

    /** The file's name: one per Hushfacebook and Facebook version, so an update never writes over the file from before it. */
    static String fileName() {
        return "hushfacebook-settings-backup-" + namePart(ReleaseCheck.runningVersion())
                + "-facebook-" + namePart(ReleaseCheck.runningFacebook()) + ".json";
    }

    private static String namePart(@Nullable String version) {
        if (version == null || version.trim().isEmpty()) return "unknown";
        return version.trim().replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /** The folder picker, which grants a folder this app keeps across restarts. */
    static Intent picker() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
    }

    /** The folder picker's answer. A folder kept turns the switch on and writes the file at once. */
    static void picked(Context context, int result, @Nullable Intent data) {
        Uri tree = result == Activity.RESULT_OK && data != null ? data.getData() : null;
        if (tree == null) return; // Cancelled: the switch stays off.
        ContentResolver resolver = context.getContentResolver();
        try {
            resolver.takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (RuntimeException refused) {
            Logger.printInfo(() -> "Backup file: the folder can't be kept: " + refused.getClass().getSimpleName());
            Utils.showToastLong(L10n.t("That folder can't be kept. Pick another one."));
            return;
        }
        String before = Stored.FOLDER.savedValue();
        if (!before.isEmpty() && !before.equals(tree.toString())) release(resolver, before);
        Stored.FOLDER.save(tree.toString());
        Stored.ON.save(true);
        SettingsRows.BackupFileRow shown = row.get();
        if (shown != null) shown.setChecked(true);
        listen();
        lastText = null;
        announce = true;
        Logger.printInfo(() -> "Backup file: a folder was picked");
        writeNow();
    }

    /** The switch turned off on the page: the folder's grant goes too. */
    static void turnOff(Context context) {
        String folder = Stored.FOLDER.savedValue();
        Stored.ON.save(false);
        Stored.FOLDER.save("");
        main().removeCallbacks(WRITE);
        lastText = null;
        if (!folder.isEmpty()) release(context.getContentResolver(), folder);
    }

    private static void release(ContentResolver resolver, String folder) {
        try {
            resolver.releasePersistableUriPermission(Uri.parse(folder),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (RuntimeException notHeld) {
            Logger.printInfo(() -> "Backup file: no grant to give back");
        }
    }

    /** Reads the file on this, the main thread, and writes it on a worker unless it's what's there already. */
    static void writeNow() {
        if (!on()) return;
        Context context = Utils.getContext();
        if (context == null) return;
        if (writing) {
            again = true;
            return;
        }
        String folder = Stored.FOLDER.savedValue();
        String name = fileName();
        String text;
        try {
            text = SettingsBackup.savedNow().file();
        } catch (Exception error) {
            Logger.printInfo(() -> "Backup file: could not be made: " + error.getClass().getSimpleName());
            return;
        }
        String place = folder + "/" + name;
        if (text.equals(lastText) && place.equals(lastPlace)) return;
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ContentResolver resolver = context.getContentResolver();
        writing = true;
        boolean accepted = Utils.runOnBackgroundThread(() -> {
            Outcome outcome;
            try {
                outcome = write(resolver, Uri.parse(folder), name, bytes);
            } catch (SecurityException | IllegalArgumentException | FileNotFoundException gone) {
                Logger.printInfo(() -> "Backup file: the folder is gone: " + gone.getClass().getSimpleName());
                outcome = Outcome.LOST;
            } catch (Throwable error) {
                Logger.printInfo(() -> "Backup file: the write failed: " + error.getClass().getSimpleName());
                outcome = Outcome.FAILED;
            }
            Outcome result = outcome;
            Utils.runOnMainThread(() -> finished(result, folder, place, text));
        });
        if (!accepted) writing = false;
    }

    private static void finished(Outcome outcome, String folder, String place, String text) {
        writing = false;
        boolean said = announce;
        announce = false;
        // A folder picked again while this write ran has an answer of its own coming.
        if (!folder.equals(Stored.FOLDER.savedValue())) return;
        switch (outcome) {
            case WRITTEN:
                lastText = text;
                lastPlace = place;
                Logger.printInfo(() -> "Backup file: written, " + text.length() + " chars");
                if (said) Utils.showToastLong(L10n.t("Backup file saved in that folder."));
                break;
            case LOST:
                lost();
                return;
            default:
                if (said) Utils.showToastLong(L10n.t("Backup not saved. Retried on the next change."));
                break;
        }
        if (again) {
            again = false;
            changed();
        }
    }

    /** The folder can't be reached: the switch goes off, the row with it, and a toast says so. */
    private static void lost() {
        Context context = Utils.getContext();
        String folder = Stored.FOLDER.savedValue();
        Stored.ON.save(false);
        Stored.FOLDER.save("");
        again = false;
        lastText = null;
        main().removeCallbacks(WRITE);
        if (context != null && !folder.isEmpty()) release(context.getContentResolver(), folder);
        SettingsRows.BackupFileRow shown = row.get();
        if (shown != null) shown.setChecked(false);
        Utils.showToastLong(L10n.t("Can't reach the backup folder. Backups are off."));
    }

    /**
     * Writes [bytes] to the file called [name] in [tree], making it the first time. A grant this
     * app no longer holds, or a folder its app can't list, is {@link Outcome#LOST}.
     */
    static Outcome write(ContentResolver resolver, Uri tree, String name, byte[] bytes) throws IOException {
        if (!granted(resolver, tree)) return Outcome.LOST;
        String folderId = DocumentsContract.getTreeDocumentId(tree);
        Uri file = find(resolver, tree, folderId, name);
        if (file == null) {
            Uri folder = DocumentsContract.buildDocumentUriUsingTree(tree, folderId);
            file = DocumentsContract.createDocument(resolver, folder, MIME_TYPE, name);
            if (file == null) return Outcome.FAILED;
        }
        AssetFileDescriptor held;
        try {
            held = resolver.openAssetFileDescriptor(file, "wt", null);
        } catch (IllegalArgumentException | UnsupportedOperationException refused) {
            held = resolver.openAssetFileDescriptor(file, "w", null);
        }
        if (held == null) return Outcome.FAILED;
        try (AssetFileDescriptor open = held; OutputStream stream = open.createOutputStream()) {
            stream.write(bytes);
            stream.flush();
            // "w" keeps the old bytes past the new end, which would leave a file that doesn't import.
            if (stream instanceof FileOutputStream) {
                try {
                    ((FileOutputStream) stream).getChannel().truncate(bytes.length);
                } catch (IOException notAFile) {
                    // A pipe can't be cut, and one can't hold old bytes either.
                }
            }
        }
        return Outcome.WRITTEN;
    }

    private static boolean granted(ContentResolver resolver, Uri tree) {
        for (UriPermission permission : resolver.getPersistedUriPermissions()) {
            if (permission.getUri().equals(tree) && permission.isWritePermission()) return true;
        }
        return false;
    }

    /** The document called [name] in the folder, or null when there's none. A folder that can't be listed is gone. */
    @Nullable
    private static Uri find(ContentResolver resolver, Uri tree, String folderId, String name) throws FileNotFoundException {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId);
        String[] columns = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME};
        try (Cursor rows = resolver.query(children, columns, null, null, null)) {
            // A documents app answers a folder it can't find with no rows at all.
            if (rows == null) throw new FileNotFoundException("The folder can't be listed");
            while (rows.moveToNext()) {
                if (name.equals(rows.getString(1))) {
                    return DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0));
                }
            }
        }
        return null;
    }

    /** Forgets every write, as a new process starts with none. For tests. */
    static void forgetForTests() {
        if (main != null) main.removeCallbacks(WRITE);
        if (listening) Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(CHANGED);
        listening = false;
        writing = false;
        again = false;
        announce = false;
        lastText = null;
        lastPlace = null;
        row = new WeakReference<>(null);
    }
}
