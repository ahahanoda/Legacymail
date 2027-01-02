package io.github.ahahanoda.legacymail.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.DialogInterface;
import android.os.AsyncTask;
import io.github.ahahanoda.legacymail.net.Connection;
import io.github.ahahanoda.legacymail.net.L;
import io.github.ahahanoda.legacymail.net.Log;

/** Background network operation with a cancellable progress dialog. */
abstract class NetTask extends AsyncTask<Void, String, String> implements Log {
    protected final Activity activity;
    private final String title;
    private ProgressDialog dialog;
    private Connection current;
    private volatile boolean aborted;

    NetTask(Activity activity, String title) {
        this.activity = activity;
        this.title = title;
    }

    protected abstract void work() throws Exception;

    protected abstract void succeeded();

    synchronized Connection newConnection() throws java.io.IOException {
        if (aborted) {
            throw new java.io.IOException(L.t("Cancelled", "中止しました"));
        }
        current = new Connection();
        return current;
    }

    private synchronized void abort() {
        aborted = true;
        if (current != null) {
            current.abort();
        }
    }

    public void line(String s) {
        publishProgress(s);
    }

    protected void onPreExecute() {
        dialog = ProgressDialog.show(activity, null, title, true, true, new DialogInterface.OnCancelListener() {
            public void onCancel(DialogInterface d) {
                abort();
                cancel(true);
            }
        });
    }

    protected String doInBackground(Void... unused) {
        try {
            work();
            return null;
        } catch (OutOfMemoryError e) {
            return L.t("Out of memory", "メモリが不足しました");
        } catch (Throwable e) {
            // Includes linkage errors, which should be shown rather than crash.
            if (e instanceof java.net.UnknownHostException) {
                return L.t("Server name not found (check the connection): ",
                        "サーバー名を解決できません (通信状態を確認してください): ") + e.getMessage();
            }
            if (e instanceof java.net.SocketTimeoutException) {
                return L.t("The connection timed out", "通信がタイムアウトしました");
            }
            return e.getMessage() != null ? e.getMessage() : e.toString();
        }
    }

    protected void onPostExecute(String error) {
        if (activity.isFinishing()) {
            return;
        }
        try {
            dialog.dismiss();
        } catch (IllegalArgumentException ignored) {
        }
        if (error == null) {
            succeeded();
        } else {
            failed(error);
        }
    }

    protected void failed(String error) {
        new AlertDialog.Builder(activity).setTitle(L.t("Error", "エラー")).setMessage(error)
                .setPositiveButton("OK", null).show();
    }
}
