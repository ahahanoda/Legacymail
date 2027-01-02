package io.github.ahahanoda.legacymail.selftest;

import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.Attachment;
import io.github.ahahanoda.legacymail.mail.Charsets;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.Message;
import io.github.ahahanoda.legacymail.mail.Mime;
import io.github.ahahanoda.legacymail.mail.SmtpClient;
import io.github.ahahanoda.legacymail.net.Connection;
import io.github.ahahanoda.legacymail.net.Trust;
import io.github.ahahanoda.legacymail.ui.AccountActivity;
import io.github.ahahanoda.legacymail.ui.ComposeActivity;
import io.github.ahahanoda.legacymail.ui.InboxActivity;
import io.github.ahahanoda.legacymail.ui.SettingsActivity;
import io.github.ahahanoda.legacymail.ui.ViewActivity;

/** Runs on an emulator or device: real Dalvik, real charsets, real handshakes. */
public class SelfTest extends Instrumentation {
    private static final String TAG = "SelfTest";
    private final StringBuilder report = new StringBuilder();
    private int failures;

    private final io.github.ahahanoda.legacymail.net.Log log = new io.github.ahahanoda.legacymail.net.Log() {
        public void line(String s) {
            Log.i(TAG, s);
        }
    };

    public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    private void result(String name, Throwable t) {
        String line = (t == null ? "PASS " : "FAIL ") + name + (t == null ? "" : ": " + t);
        if (t != null) {
            failures++;
            Log.e(TAG, name, t);
        }
        Log.i(TAG, line);
        report.append(line).append('\n');
    }

    private Trust trust() throws Exception {
        Trust t = new Trust(false);
        String[] names = getTargetContext().getAssets().list("certs");
        for (int i = 0; i < names.length; i++) {
            InputStream in = getTargetContext().getAssets().open("certs/" + names[i]);
            t.add(in);
            in.close();
        }
        return t;
    }

    public void onStart() {
        try {
            String jis = Charsets.decode(new byte[] {0x1b, '$', 'B', 0x46, 0x7c, 0x4b, 0x5c, 0x1b, '(', 'B'},
                    "ISO-2022-JP");
            if (!jis.equals("\u65e5\u672c")) {
                throw new AssertionError("decoded " + jis);
            }
            if (!Mime.decodeHeader(Mime.ascii("=?UTF-8?B?5pel5pys?=")).equals("\u65e5\u672c")) {
                throw new AssertionError("utf-8 header");
            }
            result("japanese charsets", null);
        } catch (Throwable t) {
            result("japanese charsets", t);
        }
        Account a = new Account();
        for (int pass = 1; pass <= 2; pass++) {
            try {
                ImapClient imap = new ImapClient(new Connection());
                imap.connect(a, trust(), log);
                imap.logout();
                result("imap.gmail.com:993 #" + pass, null);
            } catch (Throwable t) {
                result("imap.gmail.com:993 #" + pass, t);
            }
        }
        for (int i = 0; i < 2; i++) {
            a.smtpStartTls = i == 1;
            a.smtpPort = i == 1 ? 587 : 465;
            try {
                SmtpClient smtp = new SmtpClient(new Connection());
                smtp.connect(a, trust(), log);
                smtp.quit();
                result("smtp.gmail.com:" + a.smtpPort, null);
            } catch (Throwable t) {
                result("smtp.gmail.com:" + a.smtpPort, t);
            }
        }
        screens();
        Bundle b = new Bundle();
        b.putString("stream", report + "FAILURES: " + failures + "\n");
        finish(Activity.RESULT_OK, b);
    }

    private Activity open(Class<?> c, Intent extras) {
        Intent i = extras != null ? extras : new Intent();
        i.setClassName(getTargetContext(), c.getName());
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity a = startActivitySync(i);
        waitForIdleSync();
        return a;
    }

    private void screens() {
        try {
            // Settings of version 1.0, which the update must carry over.
            getTargetContext().getSharedPreferences("account", 0).edit().putString("email", "a@example.invalid")
                    .putString("password", "x").putString("imapHost", "imap.invalid").commit();

            final Activity account = open(AccountActivity.class, new Intent().putExtra("id", 1));
            shot(account, "account");
            account.finish();

            // An unresolvable server: the inbox draws without logging in anywhere.
            final InboxActivity inbox = (InboxActivity) open(InboxActivity.class, null);
            final List<Message> list = new ArrayList<Message>();
            list.add(sample("\u4f1a\u8b70\u306e\u304a\u77e5\u3089\u305b", "\u5c71\u7530 \u592a\u90ce <taro@example.com>", false));
            list.add(sample("Weekly report with a rather long subject line", "Alice <alice@example.com>", true));
            try {
                Thread.sleep(5000); // let the expected lookup failure happen first
            } catch (InterruptedException ignored) {
            }
            runOnMainSync(new Runnable() {
                public void run() {
                    inbox.show(list);
                }
            });
            waitForIdleSync();
            shot(inbox, "inbox");

            final ViewActivity view = (ViewActivity) open(ViewActivity.class, null);
            final Message m = list.get(0);
            m.to = "me@example.com";
            m.dateText = "Fri, 1 Jan 2027 12:00:00 +0900";
            m.body = "\u660e\u65e5\u306e\u4f1a\u8b70\u306f10\u6642\u304b\u3089\u3067\u3059\u3002\n\u3088\u308d\u3057\u304f\u304a\u9858\u3044\u3057\u307e\u3059\u3002";
            Attachment pdf = new Attachment();
            pdf.name = "agenda.pdf";
            pdf.size = 120 * 1024;
            m.attachments.add(pdf);
            runOnMainSync(new Runnable() {
                public void run() {
                    view.show(m);
                }
            });
            waitForIdleSync();
            shot(view, "view");
            m.hasHtml = true;
            m.html = "<h2 style=\"color:#26c\">HTML \u30e1\u30fc\u30eb</h2><script>bad()</script>"
                    + "<table border=1><tr><td>\u8868</td><td>cell</td></tr></table>"
                    + "<a href=\"http://example.invalid/\">link</a>";
            runOnMainSync(new Runnable() {
                public void run() {
                    view.show(m);
                }
            });
            pause(3000);
            shot(view, "html");
            m.html = null; // back to text releases the WebView
            runOnMainSync(new Runnable() {
                public void run() {
                    view.show(m);
                }
            });
            waitForIdleSync();
            view.finish();

            Activity settings = open(SettingsActivity.class, null);
            shot(settings, "settings");
            settings.finish();
            notification();

            Activity compose = open(ComposeActivity.class,
                    new Intent().putExtra("to", "taro@example.com").putExtra("subject", "Re: test"));
            shot(compose, "compose");
            compose.finish();

            // Another application must not be able to make us attach private files.
            final Activity hostile = open(ComposeActivity.class, new Intent()
                    .setAction(Intent.ACTION_SEND).setType("*/*").putExtra(Intent.EXTRA_STREAM, android.net.Uri
                            .parse("file:///data/data/io.github.ahahanoda.legacymail/shared_prefs/accounts.xml"))
                    .putExtra("paths", new String[] {
                        "/data/data/io.github.ahahanoda.legacymail/shared_prefs/accounts.xml"})
                    .putExtra("names", new String[] {"a.xml"}).putExtra("types", new String[] {"text/xml"}));
            String[] attached = getTargetContext().getDir("outbox", 0).list();
            View list2 = hostile.findViewById(io.github.ahahanoda.legacymail.R.id.file_list);
            if (list2.getVisibility() != View.GONE || (attached != null && attached.length > 0)) {
                throw new AssertionError("private file was attached");
            }
            hostile.finish();
            android.content.SharedPreferences now = getTargetContext().getSharedPreferences("accounts", 0);
            String email = now.getString("a1.email", "");
            boolean oldLeft = getTargetContext().getSharedPreferences("account", 0).contains("email");
            now.edit().clear().commit();
            if (!email.equals("a@example.invalid") || oldLeft) {
                throw new AssertionError("migration: " + email + " " + oldLeft);
            }
            result("screens and settings migration", null);
        } catch (Throwable t) {
            result("screens", t);
        }
    }

    private void pause(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
        }
        waitForIdleSync();
    }

    /** Runs one background check (the server does not resolve) and posts a notification. */
    private void notification() throws Exception {
        android.content.SharedPreferences p = android.preference.PreferenceManager
                .getDefaultSharedPreferences(getTargetContext());
        if (p.getBoolean("notify", false) || p.getBoolean("html", false)) {
            throw new AssertionError("optional features must start off");
        }
        p.edit().putBoolean("notify", true).commit();
        getTargetContext().sendBroadcast(new Intent().setClassName(getTargetContext(),
                "io.github.ahahanoda.legacymail.ui.AlarmReceiver"));
        pause(8000);
        java.lang.reflect.Method show = getTargetContext().getClassLoader()
                .loadClass("io.github.ahahanoda.legacymail.ui.Notifier").getDeclaredMethod("show",
                        android.content.Context.class, Integer.TYPE, String.class, String.class);
        show.setAccessible(true);
        show.invoke(null, getTargetContext(), Integer.valueOf(1), "title", "text");
        p.edit().clear().commit();
        ((android.app.NotificationManager) getTargetContext().getSystemService("notification")).cancel(1);
        result("settings default off, background check, notification", null);
    }

    private static Message sample(String subject, String from, boolean seen) {
        Message m = new Message();
        m.subject = subject;
        m.from = from;
        m.seen = seen;
        m.date = System.currentTimeMillis();
        return m;
    }

    private void shot(final Activity a, final String name) {
        runOnMainSync(new Runnable() {
            public void run() {
                try {
                    View v = a.getWindow().getDecorView();
                    if (v.getWidth() == 0) {
                        return;
                    }
                    Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
                    v.draw(new Canvas(b));
                    FileOutputStream out = getTargetContext().openFileOutput(name + ".png", 0);
                    b.compress(Bitmap.CompressFormat.PNG, 100, out);
                    out.close();
                } catch (Exception e) {
                    Log.e(TAG, "screenshot " + name, e);
                }
            }
        });
    }
}
