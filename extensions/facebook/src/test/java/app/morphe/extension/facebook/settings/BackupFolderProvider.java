/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;

import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The app behind a folder Android's folder picker granted: it lists the folder, makes a document
 * in it and opens one, through the calls DocumentsContract makes, and can lose the folder.
 */
public final class BackupFolderProvider extends ContentProvider {
    static final String AUTHORITY = "backup-folder-test";
    private static final String ROOT = "root";

    /** The folder was deleted: listing it answers nothing, as a documents app does. */
    static volatile boolean gone;
    /** Every open for writing throws this, when set. */
    static volatile RuntimeException writeFailure;
    /** Documents made, and opens for writing. */
    static final AtomicInteger created = new AtomicInteger();
    static final AtomicInteger writes = new AtomicInteger();

    private static File folder;

    /** Registers the app and empties the folder. */
    static void install() {
        gone = false;
        writeFailure = null;
        created.set(0);
        writes.set(0);
        folder = new File(RuntimeEnvironment.getApplication().getCacheDir(), "backup-folder-" + System.nanoTime());
        if (!folder.mkdirs()) throw new IllegalStateException("No folder for the test files");
        Robolectric.setupContentProvider(BackupFolderProvider.class, AUTHORITY);
    }

    /** The folder as the picker hands it over. */
    static Uri tree() {
        return DocumentsContract.buildTreeDocumentUri(AUTHORITY, ROOT);
    }

    /** The names in the folder. */
    static String[] names() {
        String[] names = folder.list();
        java.util.Arrays.sort(names);
        return names;
    }

    /** What the file called [name] holds, or null when there's no such file. */
    static String read(String name) throws IOException {
        File file = new File(folder, name);
        return file.exists() ? new String(Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8) : null;
    }

    /** A file already in the folder. */
    static void put(String name, String text) throws IOException {
        try (FileOutputStream out = new FileOutputStream(new File(folder, name))) {
            out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        if (gone) return null;
        MatrixCursor rows = new MatrixCursor(projection);
        for (String name : names()) {
            Object[] row = new Object[projection.length];
            for (int i = 0; i < projection.length; i++) {
                row[i] = name; // A document's id is its name here.
            }
            rows.addRow(row);
        }
        return rows;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (!"android:createDocument".equals(method)) return super.call(method, arg, extras);
        if (gone) throw new IllegalArgumentException("No such folder");
        String name = extras.getString(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
        try {
            if (!new File(folder, name).createNewFile()) throw new IllegalStateException("Made twice: " + name);
        } catch (IOException failed) {
            throw new IllegalStateException(failed);
        }
        created.incrementAndGet();
        Bundle out = new Bundle();
        out.putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(tree(), name));
        return out;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = new File(folder, DocumentsContract.getDocumentId(uri));
        if (mode.startsWith("r")) return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
        RuntimeException failure = writeFailure;
        if (failure != null) throw failure;
        writes.incrementAndGet();
        int flags = ParcelFileDescriptor.MODE_WRITE_ONLY | ParcelFileDescriptor.MODE_CREATE;
        if ("wt".equals(mode)) flags |= ParcelFileDescriptor.MODE_TRUNCATE;
        return ParcelFileDescriptor.open(file, flags);
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "application/json"; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
}
