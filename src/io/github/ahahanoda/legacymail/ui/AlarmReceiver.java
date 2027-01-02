package io.github.ahahanoda.legacymail.ui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The periodic alarm, and re-arming it after a reboot. */
public class AlarmReceiver extends BroadcastReceiver {
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            Notifier.schedule(context);
        } else if (Settings.notify(context)) {
            Notifier.checkNow(context);
        }
    }
}
