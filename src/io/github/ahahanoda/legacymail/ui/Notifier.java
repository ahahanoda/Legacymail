package io.github.ahahanoda.legacymail.ui;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.PowerManager;
import android.os.SystemClock;

/** Scheduling and display of new mail notifications. */
final class Notifier {
    private static PowerManager.WakeLock lock;

    private Notifier() {
    }

    private static PendingIntent alarm(Context c) {
        return PendingIntent.getBroadcast(c, 0, new Intent(c, AlarmReceiver.class), 0);
    }

    static void schedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.cancel(alarm(c));
        if (Settings.notify(c)) {
            long every = Settings.interval(c) * 60000L;
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + every,
                    every, alarm(c));
        }
    }

    /** Keeps the CPU awake until the service has finished. */
    static synchronized void checkNow(Context c) {
        if (lock == null) {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Legacymail");
            lock.setReferenceCounted(false);
        }
        lock.acquire(5 * 60000L);
        c.startService(new Intent(c, CheckService.class));
    }

    static synchronized void done() {
        if (lock != null && lock.isHeld()) {
            lock.release();
        }
    }

    static void show(Context c, int account, String title, String text) {
        Notification n = new Notification(android.R.drawable.stat_notify_chat, title, System.currentTimeMillis());
        Intent open = new Intent(c, InboxActivity.class);
        open.setData(Uri.parse("legacymail://account/" + account));
        open.putExtra("account", account);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        n.setLatestEventInfo(c, title, text, PendingIntent.getActivity(c, account, open, 0));
        n.flags |= Notification.FLAG_AUTO_CANCEL;
        if (Settings.sound(c)) {
            n.defaults |= Notification.DEFAULT_SOUND;
        }
        if (Settings.vibrate(c)) {
            n.defaults |= Notification.DEFAULT_VIBRATE;
        }
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(account, n);
    }

    static void cancel(Context c, int account) {
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(account);
    }
}
