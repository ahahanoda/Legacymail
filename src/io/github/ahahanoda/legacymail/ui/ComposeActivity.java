package io.github.ahahanoda.legacymail.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;
import io.github.ahahanoda.legacymail.R;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.SmtpClient;

public class ComposeActivity extends Activity {
    private String initial;
    private boolean sending;

    private EditText edit(int id) {
        return (EditText) findViewById(id);
    }

    private String content() {
        return edit(R.id.to).getText() + "\n" + edit(R.id.subject).getText() + "\n" + edit(R.id.body).getText();
    }

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.compose);
        Intent i = getIntent();
        edit(R.id.to).setText(i.getStringExtra("to"));
        edit(R.id.subject).setText(i.getStringExtra("subject"));
        edit(R.id.body).setText(i.getStringExtra("body"));
        if (i.getStringExtra("to") != null) {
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

    private void send() {
        if (sending) {
            return;
        }
        final Account account = Prefs.account(this);
        if (!account.isComplete()) {
            Toast.makeText(this, "先にアカウントを設定してください", Toast.LENGTH_LONG).show();
            return;
        }
        final String to = edit(R.id.to).getText().toString();
        final String subject = edit(R.id.subject).getText().toString();
        final String body = edit(R.id.body).getText().toString();
        final String inReplyTo = getIntent().getStringExtra("inReplyTo");
        final String references = getIntent().getStringExtra("references");
        sending = true;
        new NetTask(this, "送信中...") {
            protected void work() throws Exception {
                SmtpClient smtp = new SmtpClient(newConnection());
                try {
                    smtp.connect(account, Prefs.trust(activity), this);
                    smtp.login(account.login(), account.secret(), this);
                    smtp.send(account, to, subject, body, inReplyTo, references, this);
                } finally {
                    smtp.quit();
                }
            }

            protected void succeeded() {
                Toast.makeText(activity, "送信しました", Toast.LENGTH_SHORT).show();
                finish();
            }

            protected void failed(String error) {
                sending = false;
                super.failed(error);
            }

            protected void onCancelled() {
                sending = false;
                Toast.makeText(activity, "中止しました (送信済みの可能性もあります)", Toast.LENGTH_LONG).show();
            }
        }.execute();
    }

    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, "送信").setIcon(android.R.drawable.ic_menu_send).setAlphabeticShortcut('s');
        return true;
    }

    public boolean onOptionsItemSelected(MenuItem item) {
        send();
        return true;
    }

    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // Alt+Enter sends from a hardware keyboard.
        if (keyCode == KeyEvent.KEYCODE_ENTER && event.isAltPressed()) {
            send();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && !content().equals(initial)) {
            new AlertDialog.Builder(this).setMessage("書きかけのメールを破棄しますか?")
                    .setPositiveButton("破棄", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int which) {
                            finish();
                        }
                    }).setNegativeButton("戻る", null).show();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
