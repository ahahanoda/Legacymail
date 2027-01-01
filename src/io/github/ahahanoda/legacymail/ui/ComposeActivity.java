package io.github.ahahanoda.legacymail.ui;

import java.util.ArrayList;
import java.util.List;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.MultiAutoCompleteTextView;
import android.widget.Spinner;
import android.widget.Toast;
import io.github.ahahanoda.legacymail.R;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.Folder;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.Outgoing;
import io.github.ahahanoda.legacymail.mail.SmtpClient;

public class ComposeActivity extends Activity {
    private static final int MENU_SEND = 1;
    private static final int MENU_CC = 2;
    private static final int MENU_DRAFT = 3;
    private static final int MENU_DISCARD = 4;

    private List<Account> accounts;
    private int from;
    private String inReplyTo = "";
    private String references = "";
    private String initial;
    private boolean fromDraft;
    private boolean sending;

    private EditText edit(int id) {
        return (EditText) findViewById(id);
    }

    private String text(int id) {
        return edit(id).getText().toString();
    }

    private Account account() {
        return accounts.isEmpty() ? null : accounts.get(from);
    }

    private Outgoing outgoing() {
        Outgoing o = new Outgoing();
        o.to = text(R.id.to);
        o.cc = text(R.id.cc);
        o.bcc = text(R.id.bcc);
        o.subject = text(R.id.subject);
        o.body = text(R.id.body);
        o.inReplyTo = inReplyTo;
        o.references = references;
        return o;
    }

    private String content() {
        Outgoing o = outgoing();
        return o.to + "\n" + o.cc + "\n" + o.bcc + "\n" + o.subject + "\n" + o.body;
    }

    private static String signature(Account a) {
        return a == null || a.signature.trim().length() == 0 ? "" : "\n\n-- \n" + a.signature;
    }

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.compose);
        accounts = Prefs.accounts(this);
        Intent i = getIntent();
        Account current = Prefs.current(this);
        int wanted = i.getIntExtra("account", current == null ? 0 : current.id);
        for (int j = 0; j < accounts.size(); j++) {
            if (accounts.get(j).id == wanted) {
                from = j;
            }
        }
        setUpCompletion(R.id.to);
        setUpCompletion(R.id.cc);
        setUpCompletion(R.id.bcc);

        Outgoing o = fromIntent(i);
        Outgoing draft = account() == null ? null : Prefs.draft(this, account().id);
        if (o == null && draft != null) {
            fromDraft = true;
            fill(draft);
            Toast.makeText(this, "下書きを開きました", Toast.LENGTH_SHORT).show();
        } else {
            if (o == null) {
                o = new Outgoing();
            }
            // Signature goes above quoted text.
            o.body = signature(account()) + o.body;
            fill(o);
        }
        setUpFrom();
        if (text(R.id.to).length() > 0) {
            edit(R.id.body).requestFocus();
            edit(R.id.body).setSelection(0);
        }
        initial = content();
        findViewById(R.id.send).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                send();
            }
        });
    }

    /** Reply and forward extras, mailto: links and shared text; null for a blank message. */
    private static Outgoing fromIntent(Intent i) {
        Outgoing o = new Outgoing();
        boolean any = false;
        if (i.getData() != null && "mailto".equals(i.getData().getScheme())) {
            String s = i.getData().getEncodedSchemeSpecificPart();
            int q = s.indexOf('?');
            o.to = Uri.decode(q < 0 ? s : s.substring(0, q));
            if (q >= 0) {
                for (String pair : s.substring(q + 1).split("&")) {
                    int eq = pair.indexOf('=');
                    String value = eq < 0 ? "" : Uri.decode(pair.substring(eq + 1));
                    if (pair.startsWith("subject=")) {
                        o.subject = value;
                    } else if (pair.startsWith("body=")) {
                        o.body = "\n" + value;
                    } else if (pair.startsWith("cc=")) {
                        o.cc = value;
                    }
                }
            }
            return o;
        }
        String[] shared = i.getStringArrayExtra(Intent.EXTRA_EMAIL);
        for (int j = 0; shared != null && j < shared.length; j++) {
            o.to += (j > 0 ? ", " : "") + shared[j];
            any = true;
        }
        String[][] keys = {{"to", null}, {"cc", null}, {"subject", Intent.EXTRA_SUBJECT}, {"body", Intent.EXTRA_TEXT}};
        String[] values = new String[keys.length];
        for (int j = 0; j < keys.length; j++) {
            values[j] = i.getStringExtra(keys[j][0]);
            if (values[j] == null && keys[j][1] != null) {
                values[j] = i.getStringExtra(keys[j][1]);
            }
            any |= values[j] != null;
        }
        if (!any) {
            return null;
        }
        o.to = values[0] != null ? values[0] : o.to;
        o.cc = values[1] != null ? values[1] : "";
        o.subject = values[2] != null ? values[2] : "";
        o.body = values[3] != null ? values[3] : "";
        o.inReplyTo = i.getStringExtra("inReplyTo") != null ? i.getStringExtra("inReplyTo") : "";
        o.references = i.getStringExtra("references") != null ? i.getStringExtra("references") : "";
        return o;
    }

    private void fill(Outgoing o) {
        edit(R.id.to).setText(o.to);
        edit(R.id.cc).setText(o.cc);
        edit(R.id.bcc).setText(o.bcc);
        edit(R.id.subject).setText(o.subject);
        edit(R.id.body).setText(o.body);
        inReplyTo = o.inReplyTo;
        references = o.references;
        if (o.cc.length() > 0 || o.bcc.length() > 0) {
            showCc();
        }
    }

    private void showCc() {
        findViewById(R.id.cc).setVisibility(View.VISIBLE);
        findViewById(R.id.bcc).setVisibility(View.VISIBLE);
    }

    private void setUpCompletion(int id) {
        MultiAutoCompleteTextView v = (MultiAutoCompleteTextView) findViewById(id);
        v.setTokenizer(new MultiAutoCompleteTextView.CommaTokenizer());
        v.setThreshold(2);
        v.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_dropdown_item_1line,
                Prefs.history(this)));
    }

    private void setUpFrom() {
        Spinner spinner = (Spinner) findViewById(R.id.from);
        if (accounts.size() < 2) {
            spinner.setVisibility(View.GONE);
            return;
        }
        String[] names = new String[accounts.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = accounts.get(i).email;
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(from);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == from) {
                    return;
                }
                String old = signature(account());
                from = position;
                String body = text(R.id.body);
                String now = signature(account());
                int at = old.length() > 0 ? body.indexOf(old) : -1;
                if (at >= 0) {
                    edit(R.id.body).setText(body.substring(0, at) + now + body.substring(at + old.length()));
                } else if (old.length() == 0) {
                    edit(R.id.body).setText(now + body);
                }
            }

            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void send() {
        if (sending) {
            return;
        }
        final Account account = account();
        if (account == null || !account.isComplete()) {
            Toast.makeText(this, "先にアカウントを設定してください", Toast.LENGTH_LONG).show();
            return;
        }
        final Outgoing message = outgoing();
        sending = true;
        new NetTask(this, "送信中...") {
            private volatile boolean delivered;
            private String warning;

            protected void work() throws Exception {
                SmtpClient smtp = new SmtpClient(newConnection());
                String sent;
                try {
                    smtp.connect(account, Prefs.trust(activity, account), this);
                    smtp.login(account.login(), account.secret(), this);
                    sent = smtp.send(account, message, this);
                    delivered = true;
                } finally {
                    smtp.quit();
                }
                if (account.saveSent) {
                    // A failure here must not look like a failed send, or it gets sent twice.
                    try {
                        storeCopy(sent);
                    } catch (Exception e) {
                        warning = "送信済みフォルダに保存できませんでした: " + e.getMessage();
                    }
                }
            }

            private void storeCopy(String sent) throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(account, Prefs.trust(activity, account), this);
                    imap.login(account.login(), account.secret(), this);
                    Folder folder = Folder.find(imap.folders(), Folder.SENT);
                    if (folder == null) {
                        throw new java.io.IOException("送信済みフォルダがありません");
                    }
                    imap.append(folder.name, sent);
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                done(warning != null ? "送信しました。" + warning : "送信しました");
            }

            private void done(String note) {
                List<String> used = SmtpClient.addresses(message.to + "," + message.cc + "," + message.bcc);
                Prefs.remember(activity, used);
                if (fromDraft) {
                    Prefs.clearDraft(activity, account.id);
                }
                Toast.makeText(activity, note, Toast.LENGTH_LONG).show();
                finish();
            }

            protected void failed(String error) {
                sending = false;
                super.failed(error);
            }

            protected void onCancelled() {
                sending = false;
                if (delivered) {
                    done("送信しました");
                } else {
                    Toast.makeText(activity, "中止しました (送信済みの可能性もあります)", Toast.LENGTH_LONG)
                            .show();
                }
            }
        }.execute();
    }

    private void discard() {
        if (fromDraft && account() != null) {
            Prefs.clearDraft(this, account().id);
        }
        finish();
    }

    private void saveDraft() {
        if (account() == null) {
            return;
        }
        Prefs.saveDraft(this, account().id, outgoing());
        fromDraft = true;
        initial = content();
        Toast.makeText(this, "下書きを保存しました", Toast.LENGTH_SHORT).show();
    }

    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_SEND, 0, "送信").setIcon(android.R.drawable.ic_menu_send).setAlphabeticShortcut('s');
        menu.add(0, MENU_CC, 1, "Cc/Bcc").setIcon(android.R.drawable.ic_menu_add).setAlphabeticShortcut('b');
        menu.add(0, MENU_DRAFT, 2, "下書き保存").setIcon(android.R.drawable.ic_menu_save)
                .setAlphabeticShortcut('d');
        menu.add(0, MENU_DISCARD, 3, "破棄").setIcon(android.R.drawable.ic_menu_delete);
        return true;
    }

    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_SEND) {
            send();
        } else if (item.getItemId() == MENU_CC) {
            showCc();
            findViewById(R.id.cc).requestFocus();
        } else if (item.getItemId() == MENU_DISCARD) {
            discard();
        } else {
            saveDraft();
        }
        return true;
    }

    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // Alt+Enter sends from a hardware keyboard.
        if (keyCode == KeyEvent.KEYCODE_ENTER && event.isAltPressed()) {
            send();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && !content().equals(initial)) {
            boolean overwrites = !fromDraft && account() != null && Prefs.draft(this, account().id) != null;
            new AlertDialog.Builder(this)
                    .setMessage(overwrites ? "書きかけのメールがあります。保存すると以前の下書きは上書きされます。"
                            : "書きかけのメールがあります")
                    .setPositiveButton("下書き保存", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int which) {
                            saveDraft();
                            finish();
                        }
                    }).setNeutralButton("破棄", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int which) {
                            discard();
                        }
                    }).setNegativeButton("戻る", null).show();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
