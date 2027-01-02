package io.github.ahahanoda.legacymail.ui;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import io.github.ahahanoda.legacymail.mail.Upload;
import io.github.ahahanoda.legacymail.net.L;

/** Attachments on the device: copies waiting to be sent, and saved downloads. */
final class Files {
    static final long MAX_UPLOAD = 10 * 1024 * 1024;

    private Files() {
    }

    static File outbox(Context c) {
        return c.getDir("outbox", Context.MODE_PRIVATE);
    }

    /** A new private file; nothing is created yet. */
    static File temporary(Context c) {
        return new File(outbox(c), System.currentTimeMillis() + "-" + (int) (Math.random() * 1000000));
    }

    static String type(String name, String fallback) {
        int dot = name.lastIndexOf('.');
        String t = dot < 0 ? null : MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(java.util.Locale.US));
        return t != null ? t : fallback != null ? fallback : "application/octet-stream";
    }

    /**
     * Copies a picked or shared file, as permission to read it may not last. A
     * file: link is only followed into shared storage, so that another app
     * cannot make us attach our own stored passwords.
     */
    static Upload importUri(Context c, Uri uri, long room) throws IOException {
        String name = null;
        String type = null;
        InputStream in;
        if ("content".equals(uri.getScheme())) {
            type = c.getContentResolver().getType(uri);
            Cursor cursor = c.getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null,
                    null, null);
            if (cursor != null) {
                try {
                    if (cursor.moveToFirst() && cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME) >= 0) {
                        name = cursor.getString(cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME));
                    }
                } finally {
                    cursor.close();
                }
            }
            in = c.getContentResolver().openInputStream(uri);
        } else if ("file".equals(uri.getScheme())) {
            File f = new File(uri.getPath()).getCanonicalFile();
            String shared = Environment.getExternalStorageDirectory().getCanonicalPath() + "/";
            if (!f.getPath().startsWith(shared)) {
                throw new IOException(L.t("This file cannot be attached", "このファイルは添付できません"));
            }
            name = f.getName();
            in = new FileInputStream(f);
        } else {
            throw new IOException(L.t("This file cannot be attached", "このファイルは添付できません"));
        }
        if (name == null) {
            name = uri.getLastPathSegment() == null ? "file" : uri.getLastPathSegment();
            String ext = type == null ? null : type.substring(type.indexOf('/') + 1);
            if (name.indexOf('.') < 0 && ext != null && ext.matches("[a-z0-9]{1,5}")) {
                name += "." + (ext.equals("jpeg") ? "jpg" : ext);
            }
        }
        File target = temporary(c);
        OutputStream out = new FileOutputStream(target);
        boolean ok = false;
        try {
            byte[] buf = new byte[4096];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > room) {
                    throw new IOException(L.t("Attachments are limited to 10 MB in total", "添付は合計10MBまでです"));
                }
                out.write(buf, 0, n);
            }
            ok = true;
        } finally {
            in.close();
            out.close();
            if (!ok) {
                target.delete();
            }
        }
        return new Upload(target, name, type(name, type));
    }

    /** A name from the network must not choose the directory or hide the file. */
    static File download(String name) throws IOException {
        if (!Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) {
            throw new IOException(L.t("No SD card available", "SDカードが使えません"));
        }
        File dir = new File(Environment.getExternalStorageDirectory(), "Legacymail");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException(L.t("Cannot create ", "作成できません: ") + dir);
        }
        String safe = name.replaceAll("[\\x00-\\x1f/\\\\:*?\"<>|]", "_").trim();
        while (safe.startsWith(".")) {
            safe = safe.substring(1);
        }
        if (safe.length() == 0) {
            safe = "file";
        }
        int dot = safe.lastIndexOf('.');
        String stem = dot > 0 ? safe.substring(0, dot) : safe;
        String ext = dot > 0 ? safe.substring(dot) : "";
        if (stem.length() > 60) {
            stem = stem.substring(0, 60);
        }
        if (ext.length() > 12) {
            ext = ext.substring(0, 12);
        }
        File f = new File(dir, stem + ext);
        for (int i = 2; f.exists(); i++) {
            f = new File(dir, stem + "-" + i + ext);
        }
        return f;
    }
}
