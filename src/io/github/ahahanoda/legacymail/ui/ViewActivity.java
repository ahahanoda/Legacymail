package io.github.ahahanoda.legacymail.ui;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;
import io.github.ahahanoda.legacymail.R;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.Message;

public class ViewActivity extends Activity {
    private Message message;

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.view);
        findViewById(R.id.reply).setVisibility(View.INVISIBLE);
        findViewById(R.id.reply).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                reply();
            }
        });
        final long uid = getIntent().getLongExtra("uid", 0);
        if (uid == 0) {
            return;
        }
        final Account account = Prefs.account(this);
        new NetTask(this, "読み込み中...") {
            private Message result;

            protected void work() throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(account, Prefs.trust(activity), this);
                    imap.login(account.login(), account.secret(), this);
                    result = imap.read(uid);
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                show(result);
            }
        }.execute();
    }

    public void show(Message m) {
        message = m;
        ((TextView) findViewById(R.id.subject_text)).setText(m.subject.length() > 0 ? m.subject : "(件名なし)");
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
        ((TextView) findViewById(R.id.body_text)).setText(m.body);
        findViewById(R.id.reply).setVisibility(View.VISIBLE);
    }

    private void reply() {
        if (message == null) {
            return;
        }
        String subject = message.subject.regionMatches(true, 0, "Re:", 0, 3) ? message.subject
                : "Re: " + message.subject;
        StringBuilder quote = new StringBuilder("\n\n").append(message.from).append(" wrote:\n");
        String body = message.body.length() > 4000 ? message.body.substring(0, 4000) : message.body;
        String[] lines = body.split("\n");
        for (int i = 0; i < lines.length; i++) {
            quote.append("> ").append(lines[i]).append('\n');
        }
        Intent i = new Intent(this, ComposeActivity.class);
        i.putExtra("to", message.replyTo.length() > 0 ? message.replyTo : message.from);
        i.putExtra("subject", subject);
        i.putExtra("body", quote.toString());
        i.putExtra("inReplyTo", message.messageId);
        i.putExtra("references", message.references);
        startActivity(i);
    }

    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, "返信").setIcon(android.R.drawable.ic_menu_send).setAlphabeticShortcut('r');
        return true;
    }

    public boolean onOptionsItemSelected(MenuItem item) {
        reply();
        return true;
    }
}
