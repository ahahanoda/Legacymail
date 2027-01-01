package io.github.ahahanoda.legacymail.ui;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

import android.content.Context;
import android.content.SharedPreferences;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.net.Tls;
import io.github.ahahanoda.legacymail.net.Trust;

final class Prefs {
    private static Trust trust;

    private Prefs() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("account", Context.MODE_PRIVATE);
    }

    static Account account(Context c) {
        SharedPreferences p = prefs(c);
        Account a = new Account();
        a.email = p.getString("email", "");
        a.user = p.getString("user", "");
        a.password = p.getString("password", "");
        a.imapHost = p.getString("imapHost", a.imapHost);
        a.imapPort = p.getInt("imapPort", a.imapPort);
        a.smtpHost = p.getString("smtpHost", a.smtpHost);
        a.smtpPort = p.getInt("smtpPort", a.smtpPort);
        a.smtpStartTls = p.getBoolean("startTls", false);
        return a;
    }

    static boolean skipVerify(Context c) {
        return prefs(c).getBoolean("skipVerify", false);
    }

    static void save(Context c, Account a, boolean skipVerify) {
        SharedPreferences.Editor e = prefs(c).edit();
        e.putString("email", a.email);
        e.putString("user", a.user);
        e.putString("password", a.password);
        e.putString("imapHost", a.imapHost);
        e.putInt("imapPort", a.imapPort);
        e.putString("smtpHost", a.smtpHost);
        e.putInt("smtpPort", a.smtpPort);
        e.putBoolean("startTls", a.smtpStartTls);
        e.putBoolean("skipVerify", skipVerify);
        e.commit();
        resetTrust();
    }

    static synchronized void resetTrust() {
        trust = null;
        Tls.forgetSessions();
    }

    static File customCertDir(Context c) {
        return c.getDir("certs", Context.MODE_PRIVATE);
    }

    /** Bundled roots from assets/certs plus the ones the user imported. */
    static synchronized Trust trust(Context c) throws IOException {
        if (trust == null) {
            Trust t = new Trust(skipVerify(c));
            String[] names = c.getAssets().list("certs");
            for (int i = 0; i < names.length; i++) {
                InputStream in = c.getAssets().open("certs/" + names[i]);
                try {
                    t.add(in);
                } finally {
                    in.close();
                }
            }
            File[] custom = customCertDir(c).listFiles();
            for (int i = 0; custom != null && i < custom.length; i++) {
                InputStream in = new FileInputStream(custom[i]);
                try {
                    t.add(in);
                } finally {
                    in.close();
                }
            }
            trust = t;
        }
        return trust;
    }
}
