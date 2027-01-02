package io.github.ahahanoda.legacymail.ui;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import android.content.Context;
import android.content.SharedPreferences;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.MailCache;
import io.github.ahahanoda.legacymail.mail.Outgoing;
import io.github.ahahanoda.legacymail.mail.Upload;
import io.github.ahahanoda.legacymail.net.Tls;
import io.github.ahahanoda.legacymail.net.Trust;

/** Everything stored on the device: accounts, drafts, address history, caches. */
final class Prefs {
    private static final Trust[] trust = new Trust[2];

    private Prefs() {
    }

    private static SharedPreferences store(Context c) {
        SharedPreferences p = c.getSharedPreferences("accounts", Context.MODE_PRIVATE);
        migrate(c, p);
        return p;
    }

    /** Version 1.0 kept a single account in the "account" preferences. */
    private static synchronized void migrate(Context c, SharedPreferences to) {
        SharedPreferences old = c.getSharedPreferences("account", Context.MODE_PRIVATE);
        if (!old.contains("email")) {
            return;
        }
        if (to.getString("ids", "").length() == 0) {
            Account a = new Account();
            a.id = 1;
            a.email = old.getString("email", "");
            a.user = old.getString("user", "");
            a.password = old.getString("password", "");
            a.imapHost = old.getString("imapHost", a.imapHost);
            a.imapPort = old.getInt("imapPort", a.imapPort);
            a.smtpHost = old.getString("smtpHost", a.smtpHost);
            a.smtpPort = old.getInt("smtpPort", a.smtpPort);
            a.smtpStartTls = old.getBoolean("startTls", false);
            a.skipVerify = old.getBoolean("skipVerify", false);
            a.saveSent = !a.imapHost.endsWith(".gmail.com");
            SharedPreferences.Editor e = to.edit();
            write(e, a);
            e.putString("ids", "1");
            e.putInt("current", 1);
            e.putInt("next", 2);
            if (!e.commit()) {
                return;
            }
        }
        old.edit().clear().commit();
    }

    private static void write(SharedPreferences.Editor e, Account a) {
        String k = "a" + a.id + ".";
        e.putString(k + "email", a.email);
        e.putString(k + "user", a.user);
        e.putString(k + "password", a.password);
        e.putString(k + "name", a.name);
        e.putString(k + "signature", a.signature);
        e.putString(k + "imapHost", a.imapHost);
        e.putInt(k + "imapPort", a.imapPort);
        e.putString(k + "smtpHost", a.smtpHost);
        e.putInt(k + "smtpPort", a.smtpPort);
        e.putBoolean(k + "startTls", a.smtpStartTls);
        e.putBoolean(k + "skipVerify", a.skipVerify);
        e.putBoolean(k + "saveSent", a.saveSent);
    }

    /** @return null if there is no account with this id. */
    static Account account(Context c, int id) {
        SharedPreferences p = store(c);
        String k = "a" + id + ".";
        if (id <= 0 || !p.contains(k + "email")) {
            return null;
        }
        Account a = new Account();
        a.id = id;
        a.email = p.getString(k + "email", "");
        a.user = p.getString(k + "user", "");
        a.password = p.getString(k + "password", "");
        a.name = p.getString(k + "name", "");
        a.signature = p.getString(k + "signature", "");
        a.imapHost = p.getString(k + "imapHost", a.imapHost);
        a.imapPort = p.getInt(k + "imapPort", a.imapPort);
        a.smtpHost = p.getString(k + "smtpHost", a.smtpHost);
        a.smtpPort = p.getInt(k + "smtpPort", a.smtpPort);
        a.smtpStartTls = p.getBoolean(k + "startTls", false);
        a.skipVerify = p.getBoolean(k + "skipVerify", false);
        a.saveSent = p.getBoolean(k + "saveSent", false);
        return a;
    }

    static List<Account> accounts(Context c) {
        List<Account> result = new ArrayList<Account>();
        String[] ids = store(c).getString("ids", "").split(",");
        for (int i = 0; i < ids.length; i++) {
            if (ids[i].length() > 0) {
                Account a = account(c, Integer.parseInt(ids[i]));
                if (a != null) {
                    result.add(a);
                }
            }
        }
        return result;
    }

    /** The selected account, or null if none is registered. */
    static Account current(Context c) {
        Account a = account(c, store(c).getInt("current", 0));
        if (a == null) {
            List<Account> all = accounts(c);
            if (!all.isEmpty()) {
                a = all.get(0);
                setCurrent(c, a.id);
            }
        }
        return a;
    }

    static void setCurrent(Context c, int id) {
        store(c).edit().putInt("current", id).commit();
    }

    /** Stores the account, assigning an id to a new one, and selects it. */
    static void save(Context c, Account a) {
        SharedPreferences p = store(c);
        SharedPreferences.Editor e = p.edit();
        if (a.id <= 0) {
            a.id = p.getInt("next", 1);
            e.putInt("next", a.id + 1);
            String ids = p.getString("ids", "");
            e.putString("ids", ids.length() == 0 ? "" + a.id : ids + "," + a.id);
        }
        write(e, a);
        e.putInt("current", a.id);
        e.commit();
        Tls.forgetSessions();
    }

    /** Log out: removes the password, draft and cached lists from the device. */
    static void remove(Context c, int id) {
        SharedPreferences p = store(c);
        SharedPreferences.Editor e = p.edit();
        StringBuilder ids = new StringBuilder();
        for (Account a : accounts(c)) {
            if (a.id != id) {
                ids.append(ids.length() > 0 ? "," : "").append(a.id);
            }
        }
        e.putString("ids", ids.toString());
        for (String key : p.getAll().keySet()) {
            if (key.startsWith("a" + id + ".")) {
                e.remove(key);
            }
        }
        e.commit();
        Outgoing draft = draft(c, id);
        clearDraft(c, id);
        for (int i = 0; draft != null && i < draft.files.size(); i++) {
            draft.files.get(i).file.delete();
        }
        Notifier.cancel(c, id);
        c.getSharedPreferences("notify", Context.MODE_PRIVATE).edit().remove("v" + id).remove("n" + id).commit();
        String[] files = c.fileList();
        for (int i = 0; i < files.length; i++) {
            if (files[i].startsWith("list-" + id + "-")) {
                c.deleteFile(files[i]);
            }
        }
        if (ids.length() == 0) {
            c.getSharedPreferences("history", Context.MODE_PRIVATE).edit().clear().commit();
        }
        Tls.forgetSessions();
    }

    // ---- draft (one per account)

    static Outgoing draft(Context c, int id) {
        SharedPreferences p = c.getSharedPreferences("drafts", Context.MODE_PRIVATE);
        String k = "d" + id + ".";
        if (!p.contains(k + "body")) {
            return null;
        }
        Outgoing o = new Outgoing();
        o.to = p.getString(k + "to", "");
        o.cc = p.getString(k + "cc", "");
        o.bcc = p.getString(k + "bcc", "");
        o.subject = p.getString(k + "subject", "");
        o.body = p.getString(k + "body", "");
        o.inReplyTo = p.getString(k + "inReplyTo", "");
        o.references = p.getString(k + "references", "");
        // One attachment per line: path, type, name, separated by tabs.
        String[] lines = p.getString(k + "files", "").split("\n");
        for (int i = 0; i < lines.length; i++) {
            String[] f = lines[i].split("\t", 3);
            if (f.length == 3 && new File(f[0]).isFile()) {
                o.files.add(new Upload(new File(f[0]), f[2], f[1]));
            }
        }
        return o;
    }

    static void saveDraft(Context c, int id, Outgoing o) {
        SharedPreferences.Editor e = c.getSharedPreferences("drafts", Context.MODE_PRIVATE).edit();
        String k = "d" + id + ".";
        e.putString(k + "to", o.to);
        e.putString(k + "cc", o.cc);
        e.putString(k + "bcc", o.bcc);
        e.putString(k + "subject", o.subject);
        e.putString(k + "body", o.body);
        e.putString(k + "inReplyTo", o.inReplyTo);
        e.putString(k + "references", o.references);
        StringBuilder files = new StringBuilder();
        for (Upload u : o.files) {
            files.append(u.file.getPath()).append('\t').append(u.type.replaceAll("[\t\r\n]", " ")).append('\t')
                    .append(u.name.replaceAll("[\t\r\n]", " ")).append('\n');
        }
        e.putString(k + "files", files.toString());
        Outgoing old = draft(c, id);
        e.commit();
        // Copies the replaced draft had and the new one does not.
        if (old != null) {
            java.util.Set<String> kept = draftFiles(c);
            for (Upload u : old.files) {
                if (!kept.contains(u.file.getPath())) {
                    u.file.delete();
                }
            }
        }
    }

    /** Paths that some account's draft still needs. */
    static java.util.Set<String> draftFiles(Context c) {
        java.util.Set<String> result = new java.util.HashSet<String>();
        for (Object value : c.getSharedPreferences("drafts", Context.MODE_PRIVATE).getAll().entrySet()) {
            java.util.Map.Entry<?, ?> e = (java.util.Map.Entry<?, ?>) value;
            if (e.getKey().toString().endsWith(".files")) {
                for (String line : e.getValue().toString().split("\n")) {
                    int tab = line.indexOf('\t');
                    if (tab > 0) {
                        result.add(line.substring(0, tab));
                    }
                }
            }
        }
        return result;
    }

    static void clearDraft(Context c, int id) {
        SharedPreferences p = c.getSharedPreferences("drafts", Context.MODE_PRIVATE);
        SharedPreferences.Editor e = p.edit();
        for (String key : p.getAll().keySet()) {
            if (key.startsWith("d" + id + ".")) {
                e.remove(key);
            }
        }
        e.commit();
    }

    // ---- recipients used before, for completion

    static String[] history(Context c) {
        String s = c.getSharedPreferences("history", Context.MODE_PRIVATE).getString("to", "");
        return s.length() == 0 ? new String[0] : s.split("\n");
    }

    static void remember(Context c, List<String> addresses) {
        List<String> all = new ArrayList<String>(addresses);
        String[] old = history(c);
        for (int i = 0; i < old.length; i++) {
            if (!all.contains(old[i])) {
                all.add(old[i]);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < all.size() && i < 100; i++) {
            sb.append(i > 0 ? "\n" : "").append(all.get(i));
        }
        c.getSharedPreferences("history", Context.MODE_PRIVATE).edit().putString("to", sb.toString()).commit();
    }

    // ---- message list cache

    private static String cacheName(int id, String folder) {
        return "list-" + id + "-" + Integer.toHexString(folder.hashCode());
    }

    static MailCache cache(Context c, int id, String folder) {
        try {
            InputStream in = c.openFileInput(cacheName(id, folder));
            try {
                return MailCache.read(new java.io.BufferedInputStream(in));
            } finally {
                in.close();
            }
        } catch (IOException e) {
            return new MailCache();
        }
    }

    static void saveCache(Context c, int id, String folder, MailCache cache) {
        try {
            OutputStream out = c.openFileOutput(cacheName(id, folder), Context.MODE_PRIVATE);
            try {
                cache.write(new java.io.BufferedOutputStream(out));
            } finally {
                out.close();
            }
        } catch (IOException e) {
            c.deleteFile(cacheName(id, folder));
        }
    }

    // ---- certificates

    static synchronized void resetTrust() {
        trust[0] = null;
        trust[1] = null;
        Tls.forgetSessions();
    }

    static File customCertDir(Context c) {
        return c.getDir("certs", Context.MODE_PRIVATE);
    }

    static void addCustomCert(Context c, File source) throws IOException {
        File target = new File(customCertDir(c), "user-" + System.currentTimeMillis());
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
        resetTrust();
    }

    /** Bundled roots from assets/certs plus the ones the user imported. */
    static synchronized Trust trust(Context c, Account a) throws IOException {
        int i = a.skipVerify ? 1 : 0;
        if (trust[i] == null) {
            Trust t = new Trust(a.skipVerify);
            String[] names = c.getAssets().list("certs");
            for (int j = 0; j < names.length; j++) {
                InputStream in = c.getAssets().open("certs/" + names[j]);
                try {
                    t.add(in);
                } finally {
                    in.close();
                }
            }
            File[] custom = customCertDir(c).listFiles();
            for (int j = 0; custom != null && j < custom.length; j++) {
                InputStream in = new FileInputStream(custom[j]);
                try {
                    t.add(in);
                } finally {
                    in.close();
                }
            }
            trust[i] = t;
        }
        return trust[i];
    }
}
