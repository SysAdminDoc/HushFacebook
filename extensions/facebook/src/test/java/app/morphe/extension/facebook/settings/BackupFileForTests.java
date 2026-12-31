/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

/** Keep a backup file as another package's test sees it. */
public final class BackupFileForTests {
    private BackupFileForTests() {
    }

    /** Stands a write of the backup file in, or ends it. */
    public static void writing(boolean writing) {
        BackupFile.writing = writing;
    }
}
