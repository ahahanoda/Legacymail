package io.github.ahahanoda.legacymail.ui;

import java.util.List;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.os.IBinder;
import android.util.Log;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.Message;
import io.github.ahahanoda.legacymail.net.Connection;
import io.github.ahahanoda.legacymail.net.L;

/** Looks for new unread mail in every account, then stops. */
public class CheckService extends Service {
    private boolean running;

    public IBinder onBind(Intent intent) {
        return null;
    }

    public void onStart(Intent intent, int startId) {
        if (running) {
            return;
        }
        running = true;
        new Thread() {
            public void run() {
                try {
                    check();
                } finally {
                    running = false;
                    Notifier.done();
                    stopSelf();
                }
            }
        }.start();
    }

    private void check() {
        // The user's "background data" switch.
        ConnectivityManager network = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (!network.getBackgroundDataSetting()) {
            return;
        }
        SharedPreferences state = getSharedPreferences("notify", MODE_PRIVATE);
        for (Account a : Prefs.accounts(this)) {
            if (!Settings.notify(this)) {
                return;
            }
            ImapClient imap = new ImapClient(new Connection());
            try {
                imap.connect(a, Prefs.trust(this, a), io.github.ahahanoda.legacymail.net.Log.NONE);
                imap.login(a.login(), a.secret(), io.github.ahahanoda.legacymail.net.Log.NONE);
                List<Message> fresh = imap.unreadSince(state.getLong("v" + a.id, 0), state.getLong("n" + a.id, 0));
                if (!fresh.isEmpty()) {
                    Message m = fresh.get(0);
                    String title = fresh.size() == 1 ? InboxActivity.shortName(m.from)
                            : fresh.size() + L.t(" new messages", "件の新着メール");
                    Notifier.show(this, a.id, title, m.subject + " - " + a.email);
                }
                state.edit().putLong("v" + a.id, imap.uidValidity()).putLong("n" + a.id, imap.uidNext()).commit();
            } catch (Exception e) {
                // Offline or a server problem: try again at the next interval.
                Log.w("Legacymail", "new mail check failed: " + e.getMessage());
            } finally {
                imap.logout();
            }
        }
    }
}
