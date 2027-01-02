package io.github.ahahanoda.legacymail.ui;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import io.github.ahahanoda.legacymail.R;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.SmtpClient;
import io.github.ahahanoda.legacymail.net.L;
import io.github.ahahanoda.legacymail.net.Trust;

public class AccountActivity extends Activity {
    private final String[] presets = {"Gmail", "Yahoo! JAPAN", "Yahoo.com", L.t("Custom", "カスタム")};
    private static final String[][] HOSTS = {
        {"imap.gmail.com", "smtp.gmail.com"},
        {"imap.mail.yahoo.co.jp", "smtp.mail.yahoo.co.jp"},
        {"imap.mail.yahoo.com", "smtp.mail.yahoo.com"},
    };

    private int preset;
    /** 0 until a new account is first stored. */
    private int id;

    private EditText edit(int id) {
        return (EditText) findViewById(id);
    }

    private CheckBox check(int id) {
        return (CheckBox) findViewById(id);
    }

    private String text(int id) {
        return edit(id).getText().toString().trim();
    }

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.account);
        Account stored = Prefs.account(this, getIntent().getIntExtra("id", 0));
        Account a = stored != null ? stored : new Account();
        id = a.id;
        edit(R.id.name).setText(a.name);
        edit(R.id.signature).setText(a.signature);
        check(R.id.save_sent).setChecked(a.saveSent);
        edit(R.id.email).setText(a.email);
        edit(R.id.user).setText(a.user);
        edit(R.id.password).setText(a.password);
        edit(R.id.imap_host).setText(a.imapHost);
        edit(R.id.imap_port).setText(String.valueOf(a.imapPort));
        edit(R.id.smtp_host).setText(a.smtpHost);
        edit(R.id.smtp_port).setText(String.valueOf(a.smtpPort));
        check(R.id.starttls).setChecked(a.smtpStartTls);
        check(R.id.skip_verify).setChecked(a.skipVerify);

        preset = HOSTS.length;
        for (int i = 0; i < HOSTS.length; i++) {
            if (HOSTS[i][0].equals(a.imapHost)) {
                preset = i;
            }
        }
        Spinner spinner = (Spinner) findViewById(R.id.preset);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item,
                presets);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(preset);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                // Also fires once on layout; do not overwrite the stored values then.
                if (position != preset && position < HOSTS.length) {
                    edit(R.id.imap_host).setText(HOSTS[position][0]);
                    edit(R.id.imap_port).setText("993");
                    edit(R.id.smtp_host).setText(HOSTS[position][1]);
                    edit(R.id.smtp_port).setText("465");
                    check(R.id.starttls).setChecked(false);
                    check(R.id.save_sent).setChecked(position == 1);
                }
                preset = position;
            }

            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        check(R.id.starttls).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                edit(R.id.smtp_port).setText(check(R.id.starttls).isChecked() ? "587" : "465");
            }
        });
        check(R.id.skip_verify).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (check(R.id.skip_verify).isChecked()) {
                    warnUnsafe();
                }
            }
        });
        findViewById(R.id.save).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (save()) {
                    finish();
                }
            }
        });
        findViewById(R.id.test).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (save()) {
                    findViewById(R.id.logout).setVisibility(View.VISIBLE);
                    test();
                }
            }
        });
        findViewById(R.id.logout).setVisibility(id == 0 ? View.GONE : View.VISIBLE);
        findViewById(R.id.logout).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                confirmLogout();
            }
        });
        findViewById(R.id.cert_add).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                addCertificate();
            }
        });
        findViewById(R.id.cert_clear).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                File[] files = Prefs.customCertDir(AccountActivity.this).listFiles();
                for (int i = 0; files != null && i < files.length; i++) {
                    files[i].delete();
                }
                Prefs.resetTrust();
                toast(L.t("Added certificates removed", "追加した証明書を削除しました"));
            }
        });
    }

    private void warnUnsafe() {
        new AlertDialog.Builder(this).setTitle(L.t("Unsafe", "危険な設定"))
                .setMessage(L.t("Without certificate checks, anyone on the network can read your password and "
                        + "mail. Only for testing.", "証明書を確認しないと、同じネットワーク上の第三者にパスワードや"
                        + "メールを盗み見られる可能性があります。テスト以外では使わないでください。"))
                .setCancelable(false)
                .setPositiveButton(L.t("Turn off again", "やめる"), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int which) {
                        check(R.id.skip_verify).setChecked(false);
                    }
                }).setNegativeButton(L.t("Use anyway", "それでも使う"), null).show();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private static int port(String s) {
        try {
            int p = Integer.parseInt(s);
            return p > 0 && p < 65536 ? p : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private boolean save() {
        Account a = new Account();
        a.id = id;
        a.name = text(R.id.name);
        a.signature = edit(R.id.signature).getText().toString();
        a.saveSent = check(R.id.save_sent).isChecked();
        a.skipVerify = check(R.id.skip_verify).isChecked();
        a.email = text(R.id.email);
        a.user = text(R.id.user);
        a.password = edit(R.id.password).getText().toString();
        a.imapHost = text(R.id.imap_host);
        a.imapPort = port(text(R.id.imap_port));
        a.smtpHost = text(R.id.smtp_host);
        a.smtpPort = port(text(R.id.smtp_port));
        a.smtpStartTls = check(R.id.starttls).isChecked();
        if (!a.isComplete() || a.imapPort == 0 || a.smtpPort == 0) {
            toast(L.t("Enter email address, password, servers and ports",
                    "メールアドレス・パスワード・サーバー・ポートを入力してください"));
            return false;
        }
        Prefs.save(this, a);
        id = a.id;
        return true;
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this).setTitle(L.t("Log out", "ログアウト"))
                .setMessage(L.t("This removes the account settings and password from this device. "
                        + "Mail on the server is not deleted.",
                        "このアカウントの設定とパスワードを端末から削除します。サーバー上のメールは消えません。"))
                .setPositiveButton(L.t("Log out", "ログアウト"), new android.content.DialogInterface.OnClickListener() {
                    public void onClick(android.content.DialogInterface d, int which) {
                        Prefs.remove(AccountActivity.this, id);
                        finish();
                    }
                }).setNegativeButton(L.t("Cancel", "キャンセル"), null).show();
    }

    private void addCertificate() {
        File source = new File(text(R.id.cert_path));
        try {
            if (!source.isFile() || source.length() > 512 * 1024) {
                throw new java.io.IOException(L.t("No such file, or it is too large", "ファイルがないか大きすぎます"));
            }
            InputStream check = new FileInputStream(source);
            try {
                new Trust(false).add(check);
            } finally {
                check.close();
            }
            Prefs.addCustomCert(this, source);
            toast(L.t("Certificate added", "証明書を追加しました"));
        } catch (Exception e) {
            new AlertDialog.Builder(this).setTitle(L.t("Could not add it", "追加できません")).setMessage(e.getMessage())
                    .setPositiveButton("OK", null).show();
        }
    }

    private void test() {
        final Account a = Prefs.account(this, id);
        final TextView log = (TextView) findViewById(R.id.log);
        log.setText("");
        new NetTask(this, L.t("Testing... (slow on old devices)", "接続テスト中... (古い端末では時間がかかります)")) {
            protected void work() throws Exception {
                Trust trust = Prefs.trust(activity, a);
                line(L.t("Root certificates: ", "ルート証明書: ") + trust.size());
                line("--- IMAP ---");
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(a, trust, this);
                    imap.login(a.login(), a.secret(), this);
                    line(L.t("Messages in inbox: ", "受信トレイの通数: ") + imap.select());
                } finally {
                    imap.logout();
                }
                line("--- SMTP ---");
                SmtpClient smtp = new SmtpClient(newConnection());
                try {
                    smtp.connect(a, trust, this);
                    smtp.login(a.login(), a.secret(), this);
                } finally {
                    smtp.quit();
                }
            }

            protected void onProgressUpdate(String... lines) {
                for (int i = 0; i < lines.length; i++) {
                    log.append(lines[i] + "\n");
                }
            }

            protected void succeeded() {
                log.append(L.t("=== OK ===\n", "=== 成功 ===\n"));
                toast(L.t("Connection test succeeded", "接続テスト成功"));
            }

            protected void failed(String error) {
                log.append(L.t("=== FAILED ===\n", "=== 失敗 ===\n") + error + "\n");
                super.failed(error);
            }
        }.execute();
    }
}
