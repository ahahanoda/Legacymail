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

/** The message list of one folder of the selected account. */
public class InboxActivity extends ListActivity {
    private static final int PAGE = 20;
    private static final int MENU_REFRESH = 1;
    private static final int MENU_COMPOSE = 2;
    private static final int MENU_FOLDERS = 3;
    private static final int MENU_SEARCH = 4;
    private static final int MENU_ACCOUNT = 5;
    private static final int MENU_LOGOUT = 6;
    private static final int ITEM_DELETE = 10;
    private static final int ITEM_SEEN = 11;
    private static final int ITEM_FLAG = 12;

    private final List<Message> messages = new ArrayList<Message>();
    private Account account;
    /** Settings of the shown account, to notice that they were edited. */
    private String shownKey;
    private String folder = "INBOX";
    private String folderTitle = "受信トレイ";
    private String folderSpecial;
    private long uidValidity;
    private String query;
    private int limit = PAGE;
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
            String title = m.subject.length() > 0 ? m.subject : "(件名なし)";
            subject.setText(m.flagged ? "★ " + title : title);
            ((TextView) view.findViewById(R.id.row_date)).setText(shortDate(m.date));
            return view;
        }
    };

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
        more.setText("さらに読み込む");
        more.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                limit += PAGE;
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
        sync();
    }

    /** Follows account switches and edits, and changes made on the message screen. */
    private void sync() {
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
            openFolder("INBOX", "受信トレイ", null);
        } else {
            applyChanges();
        }
    }

    private void openFolder(String name, String title, String special) {
        folder = name;
        folderTitle = title;
        folderSpecial = special;
        query = null;
        limit = PAGE;
        showCached();
        refresh();
    }

    private void showCached() {
        MailCache cache = Prefs.cache(this, account.id, folder);
        uidValidity = cache.uidValidity;
        show(cache.messages);
    }

    private void updateTitle() {
        ((Button) findViewById(R.id.account_button)).setText(account == null ? "アカウントを追加"
                : account.email + " ▼");
        ((TextView) findViewById(R.id.folder_title)).setText(
                query != null ? "検索: " + query + " (" + folderTitle + ")" : folderTitle);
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
        new NetTask(this, q == null ? "受信中..." : "検索中...") {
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
        items[all.size()] = "＋ アカウントを追加";
        new AlertDialog.Builder(this).setTitle("アカウント").setItems(items, new DialogInterface.OnClickListener() {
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
        new AlertDialog.Builder(this).setTitle("ログアウト")
                .setMessage(a.email + " の設定、パスワード、下書き、保存した一覧をこの端末から削除します。"
                        + "サーバー上のメールは消えません。")
                .setPositiveButton("ログアウト", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        Prefs.remove(InboxActivity.this, a.id);
                        askedForAccount = false;
                        sync();
                    }
                }).setNegativeButton("キャンセル", null).show();
    }

    private void chooseFolder() {
        if (account == null) {
            return;
        }
        final Account a = account;
        new NetTask(this, "フォルダを取得中...") {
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
                new AlertDialog.Builder(activity).setTitle("フォルダ")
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
        new AlertDialog.Builder(this).setTitle(folderTitle + "を検索").setView(text)
                .setPositiveButton("検索", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        String q = text.getText().toString().trim();
                        if (q.length() > 0) {
                            query = q;
                            limit = PAGE;
                            show(new ArrayList<Message>());
                            refresh();
                        }
                    }
                }).setNegativeButton("キャンセル", null).show();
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
            menu.add(0, ITEM_DELETE, 0, "削除");
            menu.add(0, ITEM_SEEN, 1, m.seen ? "未読にする" : "既読にする");
            menu.add(0, ITEM_FLAG, 2, m.flagged ? "スターを外す" : "スターを付ける");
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
            limit = PAGE;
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

    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_REFRESH, 0, "更新").setIcon(android.R.drawable.ic_menu_rotate)
                .setAlphabeticShortcut('r');
        menu.add(0, MENU_COMPOSE, 1, "新規作成").setIcon(android.R.drawable.ic_menu_edit)
                .setAlphabeticShortcut('c');
        menu.add(0, MENU_FOLDERS, 2, "フォルダ").setIcon(android.R.drawable.ic_menu_agenda)
                .setAlphabeticShortcut('f');
        menu.add(0, MENU_SEARCH, 3, "検索").setIcon(android.R.drawable.ic_menu_search)
                .setAlphabeticShortcut('s');
        menu.add(0, MENU_ACCOUNT, 4, "アカウント設定").setIcon(android.R.drawable.ic_menu_preferences)
                .setAlphabeticShortcut('a');
        menu.add(0, MENU_LOGOUT, 5, "ログアウト").setIcon(android.R.drawable.ic_menu_close_clear_cancel);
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
        case MENU_ACCOUNT:
            editAccount(account == null ? 0 : account.id);
            break;
        case MENU_LOGOUT:
            logout();
            break;
        default:
            return false;
        }
        return true;
    }
}
