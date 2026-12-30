package com.ysk.hackuracast;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Minimal zero-dependency ContentProvider for sharing sanitized Hackura diagnostic ZIP exports
 * safely via content:// URIs on Android 10–17 without FileUriExposedException.
 * Strictly restricted to .zip files inside getExternalFilesDir("diag-exports").
 */
public final class DiagExportProvider extends ContentProvider {
    static final String AUTHORITY = "com.ysk.hackuracast.diagexport";

    static Uri uriForExport(String fileName) {
        return new Uri.Builder()
            .scheme("content")
            .authority(AUTHORITY)
            .appendPath(fileName)
            .build();
    }

    static File exportsDir(Context c) {
        File dir = c.getApplicationContext().getExternalFilesDir("diag-exports");
        if (dir != null && !dir.isDirectory()) dir.mkdirs();
        return dir;
    }

    private File resolveSafeFile(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) throw new FileNotFoundException("No context");
        String seg = uri.getLastPathSegment();
        if (seg == null || seg.isEmpty() || !seg.endsWith(".zip")
                || seg.contains("/") || seg.contains("\\") || seg.contains("..")) {
            throw new FileNotFoundException("Invalid export file name");
        }
        File dir = exportsDir(ctx);
        if (dir == null) throw new FileNotFoundException("No exports dir");
        File target = new File(dir, seg);
        try {
            String baseCanon = dir.getCanonicalPath();
            String tgtCanon = target.getCanonicalPath();
            if (!tgtCanon.startsWith(baseCanon + File.separator) || !target.isFile()) {
                throw new FileNotFoundException("Export not found");
            }
            return target;
        } catch (IOException e) {
            throw new FileNotFoundException("Canonical resolution failed");
        }
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "application/zip"; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && !mode.contains("r")) {
            throw new SecurityException("DiagExportProvider is strictly read-only");
        }
        return ParcelFileDescriptor.open(resolveSafeFile(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File f = resolveSafeFile(uri);
            String[] cols = (projection != null && projection.length > 0)
                ? projection
                : new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
            MatrixCursor mc = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
                else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
            }
            mc.addRow(row);
            return mc;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
}
