package io.github.ahahanoda.legacymail.ui;

import java.io.InputStream;

import android.app.Activity;
import android.app.AlertDialog;
import io.github.ahahanoda.legacymail.net.L;

final class About {
    private About() {
    }

    static void show(Activity a) {
        String version = "";
        StringBuilder licenses = new StringBuilder();
        try {
            version = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
            InputStream in = a.getAssets().open("licenses.txt");
            java.io.Reader r = new java.io.InputStreamReader(in, "UTF-8");
            char[] buf = new char[1024];
            int n;
            while ((n = r.read(buf)) > 0) {
                licenses.append(buf, 0, n);
            }
            r.close();
        } catch (Exception e) {
            licenses.append(e.getMessage());
        }
        new AlertDialog.Builder(a).setTitle("Legacymail " + version)
                .setMessage(L.t("A small TLS 1.2 mail client for old Android.\n", "旧Android向けの軽量メールクライアント (TLS 1.2対応)\n")
                        + "https://github.com/ahahanoda/Legacymail\n\n" + licenses)
                .setPositiveButton("OK", null).show();
    }
}
