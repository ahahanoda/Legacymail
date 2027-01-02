package io.github.ahahanoda.legacymail.ui;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.Attachment;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.Upload;
import io.github.ahahanoda.legacymail.net.L;

/** Fetching attachments, to the SD card or for forwarding. */
final class Downloads {
    interface Done {
        void uploads(List<Upload> files);
    }

    private Downloads() {
    }

    static void save(final Activity activity, final Account account, final String folder, final long validity,
            final long uid, final Attachment attachment) {
        new NetTask(activity, L.t("Downloading ", "ダウンロード中: ") + attachment) {
            private File saved;

            protected void work() throws Exception {
                File target = Files.download(attachment.name);
                fetch(activity, this, account, folder, validity, uid, attachment, target);
                saved = target;
            }

            protected void succeeded() {
                offerOpen(activity, saved, attachment.type);
            }
        }.execute();
    }

    private static void fetch(Activity activity, NetTask task, Account account, String folder, long validity,
            long uid, Attachment attachment, File target) throws Exception {
        ImapClient imap = new ImapClient(task.newConnection());
        OutputStream out = new BufferedOutputStream(new FileOutputStream(target));
        boolean ok = false;
        try {
            imap.connect(account, Prefs.trust(activity, account), task);
            imap.login(account.login(), account.secret(), task);
            imap.download(folder, validity, uid, attachment, out);
            out.flush();
            ok = true;
        } finally {
            try {
                out.close();
            } finally {
                imap.logout();
                if (!ok) {
                    target.delete(); // never leave half a file behind
                }
            }
        }
    }

    private static void offerOpen(final Activity activity, final File file, String type) {
        final String mime = Files.type(file.getName(), type);
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity)
                .setMessage(L.t("Saved to ", "保存しました: ") + file).setNegativeButton("OK", null);
        // Installing a program received by mail is left to a deliberate act in a file manager.
        if (!file.getName().toLowerCase(java.util.Locale.US).endsWith(".apk")) {
            dialog.setPositiveButton(L.t("Open", "開く"), new DialogInterface.OnClickListener() {
                public void onClick(DialogInterface d, int which) {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(Uri.fromFile(file), mime);
                    try {
                        activity.startActivity(i);
                    } catch (RuntimeException e) {
                        android.widget.Toast.makeText(activity,
                                L.t("No app can open this file", "このファイルを開けるアプリがありません"),
                                android.widget.Toast.LENGTH_LONG).show();
                    }
                }
            });
        }
        dialog.show();
    }

    /** Copies a message's attachments into private storage so they can be sent on. */
    static void forForwarding(final Activity activity, final Account account, final String folder,
            final long validity, final long uid, final List<Attachment> attachments, final Done done) {
        new NetTask(activity, L.t("Fetching attachments...", "添付ファイルを取得中...")) {
            private final List<Upload> files = new ArrayList<Upload>();

            protected void work() throws Exception {
                long total = 0;
                for (Attachment a : attachments) {
                    total += a.size;
                }
                if (total > Files.MAX_UPLOAD) {
                    throw new java.io.IOException(
                            L.t("Attachments are limited to 10 MB in total", "添付は合計10MBまでです"));
                }
                for (Attachment a : attachments) {
                    File target = Files.temporary(activity);
                    fetch(activity, this, account, folder, validity, uid, a, target);
                    files.add(new Upload(target, a.name, a.type));
                }
            }

            protected void succeeded() {
                done.uploads(files);
            }
        }.execute();
    }
}
