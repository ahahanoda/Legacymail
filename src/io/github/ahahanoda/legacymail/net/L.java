package io.github.ahahanoda.legacymail.net;

import java.util.Locale;

/**
 * The two supported languages, chosen by the device: Japanese, otherwise English.
 * Layout texts use res/values and res/values-ja.
 */
public final class L {
    private L() {
    }

    public static String t(String en, String ja) {
        return "ja".equals(Locale.getDefault().getLanguage()) ? ja : en;
    }
}
