package io.github.ahahanoda.legacymail.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.util.Linkify;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;
import io.github.ahahanoda.legacymail.R;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.Folder;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.Message;
import io.github.ahahanoda.legacymail.mail.SmtpClient;

public class ViewActivity extends Activity {
    private static final int MENU_REPLY = 1;
    private static final int MENU_REPLY_ALL = 2;
    private static final int MENU_FORWARD = 3;
    private static final int MENU_DELETE = 4;
    private static final int MENU_UNREAD = 5;
    private static final int MENU_FLAG = 6;

    private Message message;
    private Account account;
    private String folder;
    private long validity;
    private long[] uids;
    private int index;

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.view);
        click(R.id.reply, MENU_REPLY);
        click(R.id.reply_all, MENU_REPLY_ALL);
        click(R.id.delete, MENU_DELETE);
        findViewById(R.id.newer).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                load(index - 1);
            }
        });
        findViewById(R.id.older).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                load(index + 1);
            }
        });
        Intent i = getIntent();
        account = Prefs.account(this, i.getIntExtra("account", 0));
        folder = i.getStringExtra("folder");
        validity = i.getLongExtra("validity", 0);
        uids = i.getLongArrayExtra("uids");
        index = i.getIntExtra("index", 0);
        enable();
        if (account != null && uids != null) {
            load(index);
        }
    }

    private void click(int view, final int action) {
        findViewById(view).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                act(action);
            }
        });
    }

    private void enable() {
        boolean loaded = message != null;
        findViewById(R.id.reply).setEnabled(loaded);
        findViewById(R.id.reply_all).setEnabled(loaded);
        findViewById(R.id.delete).setEnabled(loaded && account != null);
        findViewById(R.id.newer).setEnabled(uids != null && index > 0);
        findViewById(R.id.older).setEnabled(uids != null && index < uids.length - 1);
    }

    /** Loads the message at a position of the list this was opened from. */
    private void load(final int position) {
        if (position < 0 || position >= uids.length) {
            return;
        }
        final long uid = uids[position];
        new NetTask(this, "読み込み中...") {
            private Message result;

            protected void work() throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(account, Prefs.trust(activity, account), this);
                    imap.login(account.login(), account.secret(), this);
                    result = imap.read(folder, validity, uid);
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                index = position;
                Changes.add(account.id, folder, uid, Changes.SEEN);
                show(result);
                ((ScrollView) findViewById(R.id.scroll)).scrollTo(0, 0);
            }
        }.execute();
    }

    public void show(Message m) {
        message = m;
        ((TextView) findViewById(R.id.subject_text)).setText(
                (m.flagged ? "★ " : "") + (m.subject.length() > 0 ? m.subject : "(件名なし)"));
        StringBuilder h = new StringBuilder();
        h.append("差出人: ").append(m.from).append('\n');
        h.append("宛先: ").append(m.to).append('\n');
        if (m.cc.length() > 0) {
            h.append("Cc: ").append(m.cc).append('\n');
        }
        h.append("日付: ").append(m.dateText);
        for (String a : m.attachments) {
            h.append("\n添付: ").append(a);
        }
        ((TextView) findViewById(R.id.header_text)).setText(h);
        TextView body = (TextView) findViewById(R.id.body_text);
        body.setText(m.body);
        // Link detection is slow on long texts on old hardware.
        if (m.body.length() < 12000) {
            Linkify.addLinks(body, Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES);
        }
        enable();
    }

    private String quoted() {
        StringBuilder quote = new StringBuilder();
        String body = message.body.length() > 4000 ? message.body.substring(0, 4000) : message.body;
        String[] lines = body.split("\n");
        for (int i = 0; i < lines.length; i++) {
            quote.append("> ").append(lines[i]).append('\n');
        }
        return quote.toString();
    }

    private static String join(java.util.List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            sb.append(sb.length() > 0 ? ", " : "").append(s);
        }
        return sb.toString();
    }

    private void reply(boolean all) {
        String subject = message.subject.regionMatches(true, 0, "Re:", 0, 3) ? message.subject
                : "Re: " + message.subject;
        String own = account == null ? "" : account.email;
        java.util.List<String> to = SmtpClient.addresses(message.replyTo.length() > 0 ? message.replyTo
                : message.from);
        java.util.List<String> cc = new java.util.ArrayList<String>();
        // Answering one's own sent mail goes to the original recipients.
        if (to.size() == 1 && to.get(0).equalsIgnoreCase(own)) {
            to = SmtpClient.addresses(message.to);
        }
        if (all) {
            java.util.List<String> others = SmtpClient.addresses(message.to + ", " + message.cc);
            for (String s : others) {
                if (!s.equalsIgnoreCase(own) && !to.contains(s)) {
                    cc.add(s);
                }
            }
        }
        Intent i = compose(subject, "\n\n" + message.from + " wrote:\n" + quoted());
        i.putExtra("to", join(to));
        i.putExtra("cc", join(cc));
        i.putExtra("inReplyTo", message.messageId);
        i.putExtra("references", message.references);
        startActivity(i);
    }

    private void forward() {
        String subject = message.subject.regionMatches(true, 0, "Fwd:", 0, 4) ? message.subject
                : "Fwd: " + message.subject;
        String body = "\n\n---------- 転送されたメッセージ ----------\n差出人: " + message.from + "\n日付: "
                + message.dateText + "\n件名: " + message.subject + "\n宛先: " + message.to + "\n\n"
                + (message.body.length() > 12000 ? message.body.substring(0, 12000) : message.body);
        if (!message.attachments.isEmpty()) {
            android.widget.Toast.makeText(this, "添付ファイルは転送されません", android.widget.Toast.LENGTH_LONG)
                    .show();
        }
        startActivity(compose(subject, body));
    }

    private Intent compose(String subject, String body) {
        Intent i = new Intent(this, ComposeActivity.class);
        if (account != null) {
            i.putExtra("account", account.id);
        }
        i.putExtra("subject", subject);
        i.putExtra("body", body);
        return i;
    }

    private void act(int action) {
        if (message == null) {
            return;
        }
        if (action == MENU_REPLY || action == MENU_REPLY_ALL) {
            reply(action == MENU_REPLY_ALL);
        } else if (action == MENU_FORWARD) {
            forward();
        } else if (account == null) {
            return;
        } else if (action == MENU_DELETE) {
            boolean inTrash = Folder.TRASH.equals(getIntent().getStringExtra("special"));
            MessageAction.confirmDelete(this, account, folder, validity, message.uid, inTrash, message.subject,
                    new Runnable() {
                        public void run() {
                            finish();
                        }
                    });
        } else if (action == MENU_UNREAD) {
            MessageAction.run(this, account, folder, validity, message.uid, Changes.UNSEEN, new Runnable() {
                public void run() {
                    finish();
                }
            });
        } else if (action == MENU_FLAG) {
            final Message m = message;
            MessageAction.run(this, account, folder, validity, m.uid, m.flagged ? Changes.UNFLAG : Changes.FLAG,
                    new Runnable() {
                        public void run() {
                            m.flagged = !m.flagged;
                            show(m);
                        }
                    });
        }
    }

    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_REPLY, 0, "返信").setIcon(android.R.drawable.ic_menu_send).setAlphabeticShortcut('r');
        menu.add(0, MENU_REPLY_ALL, 1, "全員に返信").setIcon(android.R.drawable.ic_menu_revert)
                .setAlphabeticShortcut('a');
        menu.add(0, MENU_FORWARD, 2, "転送").setIcon(android.R.drawable.ic_menu_share).setAlphabeticShortcut('f');
        menu.add(0, MENU_DELETE, 3, "削除").setIcon(android.R.drawable.ic_menu_delete).setAlphabeticShortcut('d');
        menu.add(0, MENU_UNREAD, 4, "未読にする").setIcon(android.R.drawable.ic_menu_view)
                .setAlphabeticShortcut('u');
        menu.add(0, MENU_FLAG, 5, "スター").setIcon(android.R.drawable.star_off).setAlphabeticShortcut('s');
        return true;
    }

    public boolean onOptionsItemSelected(MenuItem item) {
        act(item.getItemId());
        return true;
    }
}
