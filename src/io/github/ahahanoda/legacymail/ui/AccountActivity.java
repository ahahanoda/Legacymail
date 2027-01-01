package io.github.ahahanoda.legacymail.ui;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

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
import io.github.ahahanoda.legacymail.net.Trust;

public class AccountActivity extends Activity {
    private static final String[] PRESETS = {"Gmail", "Yahoo! JAPAN", "Yahoo.com", "カスタム"};
    private static final String[][] HOSTS = {
        {"imap.gmail.com", "smtp.gmail.com"},
        {"imap.mail.yahoo.co.jp", "smtp.mail.yahoo.co.jp"},
        {"imap.mail.yahoo.com", "smtp.mail.yahoo.com"},
    };

    private int preset;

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
        Account a = Prefs.account(this);
        edit(R.id.email).setText(a.email);
        edit(R.id.user).setText(a.user);
        edit(R.id.password).setText(a.password);
        edit(R.id.imap_host).setText(a.imapHost);
        edit(R.id.imap_port).setText(String.valueOf(a.imapPort));
        edit(R.id.smtp_host).setText(a.smtpHost);
        edit(R.id.smtp_port).setText(String.valueOf(a.smtpPort));
        check(R.id.starttls).setChecked(a.smtpStartTls);
        check(R.id.skip_verify).setChecked(Prefs.skipVerify(this));

        preset = HOSTS.length;
        for (int i = 0; i < HOSTS.length; i++) {
            if (HOSTS[i][0].equals(a.imapHost)) {
                preset = i;
            }
        }
        Spinner spinner = (Spinner) findViewById(R.id.preset);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item,
                PRESETS);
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
        findViewById(R.id.save).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (save()) {
                    setResult(RESULT_OK);
                    finish();
                }
            }
        });
        findViewById(R.id.test).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (save()) {
                    setResult(RESULT_OK);
                    test();
                }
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
                toast("追加した証明書を削除しました");
            }
        });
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
        a.email = text(R.id.email);
        a.user = text(R.id.user);
        a.password = edit(R.id.password).getText().toString();
        a.imapHost = text(R.id.imap_host);
        a.imapPort = port(text(R.id.imap_port));
        a.smtpHost = text(R.id.smtp_host);
        a.smtpPort = port(text(R.id.smtp_port));
        a.smtpStartTls = check(R.id.starttls).isChecked();
        if (!a.isComplete() || a.imapPort == 0 || a.smtpPort == 0) {
            toast("メールアドレス・パスワード・サーバー・ポートを入力してください");
            return false;
        }
        Prefs.save(this, a, check(R.id.skip_verify).isChecked());
        return true;
    }

    private void addCertificate() {
        File source = new File(text(R.id.cert_path));
        File target = new File(Prefs.customCertDir(this), "user-" + System.currentTimeMillis());
        try {
            if (!source.isFile() || source.length() > 512 * 1024) {
                throw new java.io.IOException("ファイルがないか大きすぎます");
            }
            InputStream check = new FileInputStream(source);
            try {
                new Trust(false).add(check);
            } finally {
                check.close();
            }
            InputStream in = new FileInputStream(source);
            OutputStream out = new FileOutputStream(target);
            try {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
            } finally {
                in.close();
                out.close();
            }
            Prefs.resetTrust();
            toast("証明書を追加しました");
        } catch (Exception e) {
            new AlertDialog.Builder(this).setTitle("追加できません").setMessage(e.getMessage())
                    .setPositiveButton("OK", null).show();
        }
    }

    private void test() {
        final Account a = Prefs.account(this);
        final TextView log = (TextView) findViewById(R.id.log);
        log.setText("");
        new NetTask(this, "接続テスト中... (古い端末では時間がかかります)") {
            protected void work() throws Exception {
                Trust trust = Prefs.trust(activity);
                line("ルート証明書: " + trust.size() + "件");
                line("--- IMAP ---");
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(a, trust, this);
                    imap.login(a.login(), a.secret(), this);
                    line("受信トレイ: " + imap.select() + "通");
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
                log.append("=== 成功 ===\n");
                toast("接続テスト成功");
            }

            protected void failed(String error) {
                log.append("=== 失敗 ===\n" + error + "\n");
                super.failed(error);
            }
        }.execute();
    }
}
