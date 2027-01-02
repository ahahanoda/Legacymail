package io.github.ahahanoda.legacymail.ui;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import android.app.AlertDialog;
import android.app.ListActivity;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.ContextMenu;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import io.github.ahahanoda.legacymail.R;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.Folder;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.MailCache;
import io.github.ahahanoda.legacymail.mail.Message;
import io.github.ahahanoda.legacymail.net.L;

/** The message list of one folder of the selected account. */
public class InboxActivity extends ListActivity {
    private static final int MENU_REFRESH = 1;
    private static final int MENU_COMPOSE = 2;
    private static final int MENU_FOLDERS = 3;
    private static final int MENU_SEARCH = 4;
    private static final int MENU_ACCOUNT = 5;
    private static final int MENU_LOGOUT = 6;
    private static final int MENU_SETTINGS = 7;
    private static final int MENU_READ_ALL = 8;
    private static final int MENU_BULK = 9;
    private static final int MENU_EMPTY = 20;
    private static final int MENU_ABOUT = 21;
    private static final int ITEM_DELETE = 10;
    private static final int ITEM_SEEN = 11;
    private static final int ITEM_FLAG = 12;
    private static final int ITEM_MOVE = 13;

    private final List<Message> messages = new ArrayList<Message>();
    private Account account;
    /** Settings of the shown account, to notice that they were edited. */
    private String shownKey;
    private String folder = "INBOX";
    private String folderTitle = inboxTitle();
    private String folderSpecial;
    private long uidValidity;
    private String query;
    private int limit = 20;
    private boolean askedForAccount;
    private Button more;

    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount() {
            return messages.size();
        }

        public Object getItem(int position) {
            return messages.get(position);
        }

        public long getItemId(int position) {
            return messages.get(position).uid;
        }

        public View getView(int position, View view, ViewGroup parent) {
            if (view == null) {
                view = getLayoutInflater().inflate(R.layout.row, parent, false);
            }
            Message m = messages.get(position);
            TextView from = (TextView) view.findViewById(R.id.row_from);
            TextView subject = (TextView) view.findViewById(R.id.row_subject);
            Typeface face = m.seen ? Typeface.DEFAULT : Typeface.DEFAULT_BOLD;
            from.setTypeface(face);
            subject.setTypeface(face);
            boolean outgoing = Folder.SENT.equals(folderSpecial) || Folder.DRAFTS.equals(folderSpecial);
            from.setText(outgoing ? "→ " + shortName(m.to) : shortName(m.from));
            String title = m.subject.length() > 0 ? m.subject : L.t("(no subject)", "(件名なし)");
            subject.setText(m.flagged ? "★ " + title : title);
            ((TextView) view.findViewById(R.id.row_date)).setText(shortDate(m.date));
            return view;
        }
    };

    private static String inboxTitle() {
        return L.t("Inbox", "受信トレイ");
    }

    static String shortName(String from) {
        int lt = from.indexOf('<');
        String name = lt > 0 ? from.substring(0, lt).trim().replace("\"", "") : from;
        return name.length() > 0 ? name : from;
    }

    static String shortDate(long time) {
        if (time == 0) {
            return "";
        }
        Date d = new Date(time);
        Date now = new Date();
        String pattern = d.getYear() != now.getYear() ? "yyyy/M/d"
                : d.getMonth() == now.getMonth() && d.getDate() == now.getDate() ? "H:mm" : "M/d";
        return new SimpleDateFormat(pattern, Locale.US).format(d);
    }

    private static String key(Account a) {
        return a.id + "|" + a.email + "|" + a.login() + "|" + a.password + "|" + a.imapHost + ":" + a.imapPort
                + "|" + a.skipVerify;
    }

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.inbox);
        more = new Button(this);
        more.setText(L.t("Load more", "さらに読み込む"));
        more.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                limit += Settings.pageSize(InboxActivity.this);
                refresh();
            }
        });
        more.setVisibility(View.GONE);
        getListView().addFooterView(more);
        setListAdapter(adapter);
        registerForContextMenu(getListView());
        findViewById(R.id.account_button).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                chooseAccount();
            }
        });
        findViewById(R.id.refresh_button).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                refresh();
            }
        });
        findViewById(R.id.compose_button).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                compose();
            }
        });
    }

    protected void onResume() {
        super.onResume();
        if (account != null) {
            Notifier.cancel(this, account.id);
        }
        // Alarms are lost when the application is updated or stopped.
        Notifier.schedule(this);
        sync();
    }

    /** A notification was tapped while this screen already existed. */
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }

    /** Follows account switches and edits, and changes made on the message screen. */
    private void sync() {
        int notified = getIntent().getIntExtra("account", 0);
        if (notified > 0) {
            getIntent().removeExtra("account");
            if (Prefs.account(this, notified) != null) {
                Prefs.setCurrent(this, notified);
                shownKey = null; // show the inbox with the new mail
            }
        }
        Account now = Prefs.current(this);
        if (now == null) {
            account = null;
            shownKey = null;
            messages.clear();
            adapter.notifyDataSetChanged();
            updateTitle();
            if (!askedForAccount) {
                askedForAccount = true;
                editAccount(0);
            }
            return;
        }
        boolean changed = !key(now).equals(shownKey);
        account = now;
        if (changed) {
            shownKey = key(now);
            Changes.take();
            openFolder("INBOX", inboxTitle(), null);
        } else {
            applyChanges();
        }
    }

    private void openFolder(String name, String title, String special) {
        folder = name;
        folderTitle = title;
        folderSpecial = special;
        query = null;
        limit = Settings.pageSize(this);
        showCached();
        refresh();
    }

    private void showCached() {
        MailCache cache = Prefs.cache(this, account.id, folder);
        uidValidity = cache.uidValidity;
        show(cache.messages);
    }

    private void updateTitle() {
        ((Button) findViewById(R.id.account_button)).setText(account == null ? L.t("Add account", "アカウントを追加")
                : account.email + " ▼");
        ((TextView) findViewById(R.id.folder_title)).setText(
                query != null ? L.t("Search: ", "検索: ") + query + " (" + folderTitle + ")" : folderTitle);
    }

    /** Replaces the shown list; also used by the device self test. */
    public void show(List<Message> list) {
        messages.clear();
        messages.addAll(list);
        more.setVisibility(list.size() >= limit ? View.VISIBLE : View.GONE);
        updateTitle();
        adapter.notifyDataSetChanged();
    }

    private void saveCache() {
        if (account != null && query == null) {
            MailCache cache = new MailCache();
            cache.uidValidity = uidValidity;
            cache.messages.addAll(messages);
            Prefs.saveCache(this, account.id, folder, cache);
        }
    }

    private void applyChanges() {
        boolean any = false;
        for (Changes.Change c : Changes.take()) {
            if (account == null || c.account != account.id || !c.folder.equals(folder)) {
                continue;
            }
            for (int i = 0; i < messages.size(); i++) {
                Message m = messages.get(i);
                if (m.uid != c.uid) {
                    continue;
                }
                any = true;
                if (c.type == Changes.REMOVED) {
                    messages.remove(i);
                } else if (c.type == Changes.SEEN || c.type == Changes.UNSEEN) {
                    m.seen = c.type == Changes.SEEN;
                } else {
                    m.flagged = c.type == Changes.FLAG;
                }
                break;
            }
        }
        if (any) {
            adapter.notifyDataSetChanged();
            saveCache();
        }
    }

    private void refresh() {
        if (account == null) {
            editAccount(0);
            return;
        }
        final Account a = account;
        final String box = folder;
        final String q = query;
        final int max = limit;
        new NetTask(this, q == null ? L.t("Receiving...", "受信中...") : L.t("Searching...", "検索中...")) {
            private List<Message> result;
            private long validity;

            protected void work() throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(a, Prefs.trust(activity, a), this);
                    imap.login(a.login(), a.secret(), this);
                    result = q == null ? imap.list(box, max) : imap.search(box, q, max);
                    validity = imap.uidValidity();
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                uidValidity = validity;
                show(result);
                saveCache();
            }
        }.execute();
    }

    private void compose() {
        if (account == null) {
            editAccount(0);
        } else {
            startActivity(new Intent(this, ComposeActivity.class));
        }
    }

    private void editAccount(int id) {
        startActivity(new Intent(this, AccountActivity.class).putExtra("id", id));
    }

    private void chooseAccount() {
        final List<Account> all = Prefs.accounts(this);
        if (all.isEmpty()) {
            editAccount(0);
            return;
        }
        CharSequence[] items = new CharSequence[all.size() + 1];
        for (int i = 0; i < all.size(); i++) {
            boolean selected = account != null && all.get(i).id == account.id;
            items[i] = (selected ? "✓ " : "　 ") + all.get(i).email;
        }
        items[all.size()] = L.t("＋ Add account", "＋ アカウントを追加");
        new AlertDialog.Builder(this).setTitle(L.t("Accounts", "アカウント")).setItems(items, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface d, int which) {
                if (which == all.size()) {
                    editAccount(0);
                } else {
                    Prefs.setCurrent(InboxActivity.this, all.get(which).id);
                    sync();
                }
            }
        }).show();
    }

    private void logout() {
        if (account == null) {
            return;
        }
        final Account a = account;
        new AlertDialog.Builder(this).setTitle(L.t("Log out", "ログアウト"))
                .setMessage(a.email + L.t(": removes its settings, password, draft and cached lists from this "
                        + "device. Mail on the server is not deleted.",
                        " の設定、パスワード、下書き、保存した一覧をこの端末から削除します。サーバー上のメールは消えません。"))
                .setPositiveButton(L.t("Log out", "ログアウト"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        Prefs.remove(InboxActivity.this, a.id);
                        askedForAccount = false;
                        sync();
                    }
                }).setNegativeButton(L.t("Cancel", "キャンセル"), null).show();
    }

    private void chooseFolder() {
        if (account == null) {
            return;
        }
        final Account a = account;
        new NetTask(this, L.t("Fetching folders...", "フォルダを取得中...")) {
            private List<Folder> folders;

            protected void work() throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(a, Prefs.trust(activity, a), this);
                    imap.login(a.login(), a.secret(), this);
                    folders = imap.folders();
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                CharSequence[] items = new CharSequence[folders.size()];
                for (int i = 0; i < items.length; i++) {
                    items[i] = folders.get(i).title;
                }
                new AlertDialog.Builder(activity).setTitle(L.t("Folders", "フォルダ"))
                        .setItems(items, new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int which) {
                                Folder f = folders.get(which);
                                openFolder(f.name, f.title, f.special);
                            }
                        }).show();
            }
        }.execute();
    }

    private void askSearch() {
        if (account == null) {
            return;
        }
        final EditText text = new EditText(this);
        text.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle(L.t("Search ", "検索: ") + folderTitle).setView(text)
                .setPositiveButton(L.t("Search", "検索"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        String q = text.getText().toString().trim();
                        if (q.length() > 0) {
                            query = q;
                            limit = Settings.pageSize(InboxActivity.this);
                            show(new ArrayList<Message>());
                            refresh();
                        }
                    }
                }).setNegativeButton(L.t("Cancel", "キャンセル"), null).show();
    }

    /** The search key of hardware keyboards. */
    public boolean onSearchRequested() {
        askSearch();
        return true;
    }

    protected void onListItemClick(ListView list, View v, int position, long id) {
        if (position < messages.size()) {
            open(position);
        }
    }

    private void open(int position) {
        long[] uids = new long[messages.size()];
        for (int i = 0; i < uids.length; i++) {
            uids[i] = messages.get(i).uid;
        }
        Intent i = new Intent(this, ViewActivity.class);
        i.putExtra("account", account.id);
        i.putExtra("folder", folder);
        i.putExtra("special", folderSpecial);
        i.putExtra("validity", uidValidity);
        i.putExtra("uids", uids);
        i.putExtra("index", position);
        startActivity(i);
    }

    private void act(Message m, int item) {
        Runnable done = new Runnable() {
            public void run() {
                applyChanges();
            }
        };
        if (item == ITEM_DELETE) {
            MessageAction.confirmDelete(this, account, folder, uidValidity, m.uid,
                    Folder.TRASH.equals(folderSpecial), m.subject, done);
        } else if (item == ITEM_MOVE) {
            MessageAction.move(this, account, folder, uidValidity, new long[] {m.uid}, null, done);
        } else {
            int type = item == ITEM_SEEN ? (m.seen ? Changes.UNSEEN : Changes.SEEN)
                    : (m.flagged ? Changes.UNFLAG : Changes.FLAG);
            MessageAction.run(this, account, folder, uidValidity, m.uid, type, done);
        }
    }

    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenu.ContextMenuInfo info) {
        int position = ((AdapterView.AdapterContextMenuInfo) info).position;
        if (position < messages.size()) {
            Message m = messages.get(position);
            menu.add(0, ITEM_DELETE, 0, L.t("Delete", "削除"));
            menu.add(0, ITEM_SEEN, 1, m.seen ? L.t("Mark unread", "未読にする") : L.t("Mark read", "既読にする"));
            menu.add(0, ITEM_FLAG, 2, m.flagged ? L.t("Remove star", "スターを外す") : L.t("Add star", "スターを付ける"));
            menu.add(0, ITEM_MOVE, 3, L.t("Move to folder", "フォルダへ移動"));
        }
    }

    public boolean onContextItemSelected(MenuItem item) {
        int position = ((AdapterView.AdapterContextMenuInfo) item.getMenuInfo()).position;
        if (position < messages.size()) {
            act(messages.get(position), item.getItemId());
        }
        return true;
    }

    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && query != null) {
            query = null;
            limit = Settings.pageSize(this);
            showCached();
            return true;
        }
        int selected = getSelectedItemPosition();
        if (keyCode == KeyEvent.KEYCODE_DEL && selected >= 0 && selected < messages.size()) {
            act(messages.get(selected), ITEM_DELETE);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private interface Work {
        void on(ImapClient imap) throws Exception;
    }

    /** Runs a change to the shown folder, then reloads the list. */
    private void change(String title, final Work work) {
        final Account a = account;
        new NetTask(this, title) {
            protected void work() throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(a, Prefs.trust(activity, a), this);
                    imap.login(a.login(), a.secret(), this);
                    work.on(imap);
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                refresh();
            }
        }.execute();
    }

    private void confirm(String question, String action, final Runnable run) {
        new AlertDialog.Builder(this).setMessage(question)
                .setPositiveButton(action, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        run.run();
                    }
                }).setNegativeButton(L.t("Cancel", "キャンセル"), null).show();
    }

    private void markAllRead() {
        final String box = folder;
        confirm(L.t("Mark every message in this folder as read?", "このフォルダのメールをすべて既読にしますか?"),
                L.t("Mark read", "既読にする"), new Runnable() {
                    public void run() {
                        change(L.t("Saving...", "変更中..."), new Work() {
                            public void on(ImapClient imap) throws Exception {
                                imap.markAllRead(box);
                            }
                        });
                    }
                });
    }

    private void emptyTrash() {
        confirm(L.t("Permanently delete everything in the Trash?", "ゴミ箱のメールをすべて完全に削除しますか?"),
                L.t("Delete", "削除"), new Runnable() {
                    public void run() {
                        change(L.t("Deleting...", "削除中..."), new Work() {
                            public void on(ImapClient imap) throws Exception {
                                imap.emptyTrash();
                            }
                        });
                    }
                });
    }

    /** Ticks several messages, then applies one action to all of them. */
    private void selectSeveral() {
        if (messages.isEmpty()) {
            return;
        }
        final List<Message> shown = new ArrayList<Message>(messages);
        CharSequence[] items = new CharSequence[shown.size()];
        for (int i = 0; i < items.length; i++) {
            Message m = shown.get(i);
            items[i] = shortName(m.from) + ": " + m.subject;
        }
        final boolean[] ticked = new boolean[items.length];
        new AlertDialog.Builder(this).setTitle(L.t("Select messages", "メールを選択"))
                .setMultiChoiceItems(items, ticked, new DialogInterface.OnMultiChoiceClickListener() {
                    public void onClick(DialogInterface d, int which, boolean checked) {
                        ticked[which] = checked;
                    }
                }).setPositiveButton(L.t("Next", "次へ"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        int n = 0;
                        for (int i = 0; i < ticked.length; i++) {
                            n += ticked[i] ? 1 : 0;
                        }
                        if (n == 0) {
                            return;
                        }
                        long[] uids = new long[n];
                        for (int i = 0, j = 0; i < ticked.length; i++) {
                            if (ticked[i]) {
                                uids[j++] = shown.get(i).uid;
                            }
                        }
                        actOnSeveral(uids);
                    }
                }).setNegativeButton(L.t("Cancel", "キャンセル"), null).show();
    }

    private void actOnSeveral(final long[] uids) {
        final String box = folder;
        final long validity = uidValidity;
        CharSequence[] actions = {L.t("Mark read", "既読にする"), L.t("Mark unread", "未読にする"),
            L.t("Add star", "スターを付ける"), L.t("Move to folder", "フォルダへ移動"), L.t("Delete", "削除")};
        new AlertDialog.Builder(this).setTitle(uids.length + L.t(" selected", "件を選択中"))
                .setItems(actions, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, final int which) {
                        if (which == 3) {
                            MessageAction.move(InboxActivity.this, account, box, validity, uids, null,
                                    new Runnable() {
                                        public void run() {
                                            applyChanges();
                                        }
                                    });
                            return;
                        }
                        final Runnable run = new Runnable() {
                            public void run() {
                                change(L.t("Working...", "処理中..."), new Work() {
                                    public void on(ImapClient imap) throws Exception {
                                        if (which == 4) {
                                            imap.delete(box, validity, uids);
                                        } else {
                                            imap.setFlags(box, validity, uids,
                                                    which == 2 ? "\\Flagged" : "\\Seen", which != 1);
                                        }
                                    }
                                });
                            }
                        };
                        if (which == 4) {
                            confirm(Folder.TRASH.equals(folderSpecial)
                                    ? L.t("Delete permanently? This cannot be undone.",
                                            "完全に削除しますか? 元に戻せません。")
                                    : L.t("Move to Trash?", "ゴミ箱に移動しますか?"), L.t("Delete", "削除"), run);
                        } else {
                            run.run();
                        }
                    }
                }).show();
    }

    private static void item(Menu menu, int id, int order, String title, int icon, char key) {
        MenuItem item = menu.add(0, id, order, title);
        if (icon != 0) {
            item.setIcon(icon);
        }
        if (key != 0) {
            item.setAlphabeticShortcut(key);
        }
    }

    public boolean onCreateOptionsMenu(Menu menu) {
        item(menu, MENU_REFRESH, 0, L.t("Refresh", "更新"), android.R.drawable.ic_menu_rotate, 'r');
        item(menu, MENU_COMPOSE, 1, L.t("Write", "新規作成"), android.R.drawable.ic_menu_edit, 'c');
        item(menu, MENU_FOLDERS, 2, L.t("Folders", "フォルダ"), android.R.drawable.ic_menu_agenda, 'f');
        item(menu, MENU_SEARCH, 3, L.t("Search", "検索"), android.R.drawable.ic_menu_search, 's');
        item(menu, MENU_SETTINGS, 4, L.t("Settings", "設定"), android.R.drawable.ic_menu_preferences, 'p');
        item(menu, MENU_ACCOUNT, 5, L.t("Account settings", "アカウント設定"), 0, 'a');
        item(menu, MENU_BULK, 6, L.t("Select several", "複数選択"), 0, 'm');
        item(menu, MENU_READ_ALL, 7, L.t("Mark all read", "すべて既読"), 0, (char) 0);
        item(menu, MENU_EMPTY, 8, L.t("Empty Trash", "ゴミ箱を空にする"), 0, (char) 0);
        item(menu, MENU_LOGOUT, 9, L.t("Log out", "ログアウト"), 0, (char) 0);
        item(menu, MENU_ABOUT, 10, L.t("About", "このアプリについて"), 0, (char) 0);
        return true;
    }

    public boolean onPrepareOptionsMenu(Menu menu) {
        menu.findItem(MENU_EMPTY).setVisible(account != null && Folder.TRASH.equals(folderSpecial));
        menu.findItem(MENU_BULK).setVisible(account != null);
        menu.findItem(MENU_READ_ALL).setVisible(account != null);
        return true;
    }

    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
        case MENU_REFRESH:
            refresh();
            break;
        case MENU_COMPOSE:
            compose();
            break;
        case MENU_FOLDERS:
            chooseFolder();
            break;
        case MENU_SEARCH:
            askSearch();
            break;
        case MENU_SETTINGS:
            startActivity(new Intent(this, SettingsActivity.class));
            break;
        case MENU_ACCOUNT:
            editAccount(account == null ? 0 : account.id);
            break;
        case MENU_BULK:
            selectSeveral();
            break;
        case MENU_READ_ALL:
            markAllRead();
            break;
        case MENU_EMPTY:
            emptyTrash();
            break;
        case MENU_LOGOUT:
            logout();
            break;
        case MENU_ABOUT:
            About.show(this);
            break;
        default:
            return false;
        }
        return true;
    }
}
