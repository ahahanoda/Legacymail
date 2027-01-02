package io.github.ahahanoda.legacymail.ui;

import java.util.ArrayList;
import java.util.List;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.Folder;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.net.L;

/** Delete and flag changes, shared by the list and the message screen. */
final class MessageAction {
    private MessageAction() {
    }

    /** Runs the change on the server; on success records it and calls done. */
    static void run(Activity activity, final Account account, final String folder, final long validity,
            final long uid, final int type, final Runnable done) {
        new NetTask(activity, type == Changes.REMOVED ? L.t("Deleting...", "削除中...") : L.t("Saving...", "変更中...")) {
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
        String question = inTrash
                ? L.t("Delete permanently? This cannot be undone.", "完全に削除しますか? 元に戻せません。")
                : L.t("Move to Trash?", "ゴミ箱に移動しますか?");
        new AlertDialog.Builder(activity).setMessage(question + "\n\n" + subject)
                .setPositiveButton(L.t("Delete", "削除"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        run(activity, account, folder, validity, uid, Changes.REMOVED, done);
                    }
                }).setNegativeButton(L.t("Cancel", "キャンセル"), null).show();
    }

    /**
     * Moves messages to a special folder, or, with a null target, to one the
     * user picks. Calls done once they have moved.
     */
    static void move(final Activity activity, final Account account, final String folder, final long validity,
            final long[] uids, final String special, final Runnable done) {
        new NetTask(activity, L.t("Working...", "処理中...")) {
            private List<Folder> folders;
            private boolean moved;

            protected void work() throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(account, Prefs.trust(activity, account), this);
                    imap.login(account.login(), account.secret(), this);
                    folders = imap.folders();
                    if (special != null) {
                        Folder target = Folder.find(folders, special);
                        if (target == null) {
                            throw new java.io.IOException(
                                    L.t("The server has no folder for this", "対応するフォルダがサーバーにありません"));
                        }
                        imap.move(folder, validity, uids, target.name);
                        moved = true;
                    }
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                if (moved) {
                    finished(activity, account, folder, uids, done);
                } else {
                    pick(activity, account, folder, validity, uids, folders, done);
                }
            }
        }.execute();
    }

    private static void finished(Activity activity, Account account, String folder, long[] uids, Runnable done) {
        for (int i = 0; i < uids.length; i++) {
            Changes.add(account.id, folder, uids[i], Changes.REMOVED);
        }
        android.widget.Toast.makeText(activity, L.t("Moved", "移動しました"), android.widget.Toast.LENGTH_SHORT)
                .show();
        done.run();
    }

    private static void pick(final Activity activity, final Account account, final String folder,
            final long validity, final long[] uids, List<Folder> all, final Runnable done) {
        final List<Folder> others = new ArrayList<Folder>();
        for (Folder f : all) {
            if (!f.name.equals(folder)) {
                others.add(f);
            }
        }
        CharSequence[] items = new CharSequence[others.size()];
        for (int i = 0; i < items.length; i++) {
            items[i] = others.get(i).title;
        }
        new AlertDialog.Builder(activity).setTitle(L.t("Move to", "移動先"))
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        final String target = others.get(which).name;
                        new NetTask(activity, L.t("Moving...", "移動中...")) {
                            protected void work() throws Exception {
                                ImapClient imap = new ImapClient(newConnection());
                                try {
                                    imap.connect(account, Prefs.trust(activity, account), this);
                                    imap.login(account.login(), account.secret(), this);
                                    imap.move(folder, validity, uids, target);
                                } finally {
                                    imap.logout();
                                }
                            }

                            protected void succeeded() {
                                finished(activity, account, folder, uids, done);
                            }
                        }.execute();
                    }
                }).show();
    }
}
