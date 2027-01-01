package io.github.ahahanoda.legacymail.ui;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import android.app.ListActivity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import io.github.ahahanoda.legacymail.R;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.Message;

public class InboxActivity extends ListActivity {
    private static final int PAGE = 20;
    private static final int MENU_REFRESH = 1;
    private static final int MENU_COMPOSE = 2;
    private static final int MENU_ACCOUNT = 3;

    private final List<Message> messages = new ArrayList<Message>();
    private int limit = PAGE;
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
            from.setText(shortName(m.from));
            subject.setText(m.subject.length() > 0 ? m.subject : "(件名なし)");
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
        if (Prefs.account(this).isComplete()) {
            refresh();
        } else {
            startActivityForResult(new Intent(this, AccountActivity.class), MENU_ACCOUNT);
        }
    }

    /** Replaces the shown list; also used by the device self test. */
    public void show(List<Message> list) {
        messages.clear();
        messages.addAll(list);
        more.setVisibility(list.size() >= limit ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    private void refresh() {
        final Account account = Prefs.account(this);
        if (!account.isComplete()) {
            return;
        }
        final int max = limit;
        new NetTask(this, "受信中...") {
            private List<Message> result;

            protected void work() throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(account, Prefs.trust(activity), this);
                    imap.login(account.login(), account.secret(), this);
                    result = imap.list(max);
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                show(result);
            }
        }.execute();
    }

    protected void onListItemClick(ListView list, View v, int position, long id) {
        if (position < messages.size()) {
            Message m = messages.get(position);
            m.seen = true;
            adapter.notifyDataSetChanged();
            startActivity(new Intent(this, ViewActivity.class).putExtra("uid", m.uid));
        }
    }

    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_REFRESH, 0, "更新").setIcon(android.R.drawable.ic_menu_rotate)
                .setAlphabeticShortcut('r');
        menu.add(0, MENU_COMPOSE, 1, "新規作成").setIcon(android.R.drawable.ic_menu_edit)
                .setAlphabeticShortcut('c');
        menu.add(0, MENU_ACCOUNT, 2, "アカウント設定").setIcon(android.R.drawable.ic_menu_preferences)
                .setAlphabeticShortcut('a');
        return true;
    }

    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_REFRESH) {
            refresh();
        } else if (item.getItemId() == MENU_COMPOSE) {
            startActivity(new Intent(this, ComposeActivity.class));
        } else {
            startActivityForResult(new Intent(this, AccountActivity.class), MENU_ACCOUNT);
        }
        return true;
    }

    protected void onActivityResult(int request, int result, Intent data) {
        if (request == MENU_ACCOUNT && result == RESULT_OK) {
            messages.clear();
            adapter.notifyDataSetChanged();
            limit = PAGE;
            refresh();
        }
    }
}
