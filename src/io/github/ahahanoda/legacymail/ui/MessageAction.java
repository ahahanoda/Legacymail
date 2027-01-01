package io.github.ahahanoda.legacymail.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.ImapClient;

/** Delete and flag changes, shared by the list and the message screen. */
final class MessageAction {
    private MessageAction() {
    }

    /** Runs the change on the server; on success records it and calls done. */
    static void run(Activity activity, final Account account, final String folder, final long validity,
            final long uid, final int type, final Runnable done) {
        new NetTask(activity, type == Changes.REMOVED ? "削除中..." : "変更中...") {
            protected void work() throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(account, Prefs.trust(activity, account), this);
                    imap.login(account.login(), account.secret(), this);
                    if (type == Changes.REMOVED) {
                        imap.delete(folder, validity, uid);
                    } else {
                        String flag = type == Changes.SEEN || type == Changes.UNSEEN ? "\\Seen" : "\\Flagged";
                        imap.setFlag(folder, validity, uid, flag, type == Changes.SEEN || type == Changes.FLAG);
                    }
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                Changes.add(account.id, folder, uid, type);
                done.run();
            }
        }.execute();
    }

    static void confirmDelete(final Activity activity, final Account account, final String folder,
            final long validity, final long uid, boolean inTrash, String subject, final Runnable done) {
        String question = inTrash ? "完全に削除しますか? 元に戻せません。" : "ゴミ箱に移動しますか?";
        new AlertDialog.Builder(activity).setMessage(question + "\n\n" + subject)
                .setPositiveButton("削除", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        run(activity, account, folder, validity, uid, Changes.REMOVED, done);
                    }
                }).setNegativeButton("キャンセル", null).show();
    }
}
