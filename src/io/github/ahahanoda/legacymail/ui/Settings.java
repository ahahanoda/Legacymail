package io.github.ahahanoda.legacymail.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;

/** Optional features. Everything that costs memory, battery or data is off by default. */
final class Settings {
    private Settings() {
    }

    private static SharedPreferences p(Context c) {
        return PreferenceManager.getDefaultSharedPreferences(c);
    }

    static boolean html(Context c) {
        return p(c).getBoolean("html", false);
    }

    static boolean remoteImages(Context c) {
        return p(c).getBoolean("remoteImages", false);
    }

    static boolean largeText(Context c) {
        return p(c).getBoolean("largeText", false);
    }

    static int pageSize(Context c) {
        return p(c).getBoolean("morePerPage", false) ? 50 : 20;
    }

    static boolean confirmSend(Context c) {
        return p(c).getBoolean("confirmSend", false);
    }

    static boolean notify(Context c) {
        return p(c).getBoolean("notify", false);
    }

    static boolean sound(Context c) {
        return p(c).getBoolean("sound", false);
    }

    static boolean vibrate(Context c) {
        return p(c).getBoolean("vibrate", false);
    }

    /** Minutes between checks for new mail. */
    static int interval(Context c) {
        try {
            return Integer.parseInt(p(c).getString("interval", "30"));
        } catch (NumberFormatException e) {
            return 30;
        }
    }
}
