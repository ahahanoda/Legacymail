package io.github.ahahanoda.legacymail.ui;

import java.util.List;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.util.Linkify;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import io.github.ahahanoda.legacymail.R;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.Attachment;
import io.github.ahahanoda.legacymail.mail.Folder;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.Message;
import io.github.ahahanoda.legacymail.mail.Mime;
import io.github.ahahanoda.legacymail.mail.SmtpClient;
import io.github.ahahanoda.legacymail.mail.Upload;
import io.github.ahahanoda.legacymail.net.L;

public class ViewActivity extends Activity {
    private static final int MENU_REPLY = 1;
    private static final int MENU_REPLY_ALL = 2;
    private static final int MENU_FORWARD = 3;
    private static final int MENU_DELETE = 4;
    private static final int MENU_UNREAD = 5;
    private static final int MENU_FLAG = 6;
    private static final int MENU_HTML = 7;
    private static final int MENU_FILES = 8;
    private static final int MENU_MOVE = 9;
    private static final int MENU_ARCHIVE = 10;
    private static final int MENU_JUNK = 11;
    private static final int MENU_SHARE = 12;
    private static final int MENU_HEADERS = 13;
    private static final int MENU_FULL = 14;

    private Message message;
    private Account account;
    private String folder;
    private long validity;
    private long[] uids;
    private int index;
    /** Only created when a message is actually shown as HTML: it is heavy. */
    private WebView web;

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.view);
        click(R.id.reply, MENU_REPLY);
        click(R.id.reply_all, MENU_REPLY_ALL);
        click(R.id.delete, MENU_DELETE);
        click(R.id.attachments, MENU_FILES);
        findViewById(R.id.newer).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                load(index - 1, Settings.html(ViewActivity.this), false);
            }
        });
        findViewById(R.id.older).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                load(index + 1, Settings.html(ViewActivity.this), false);
            }
        });
        if (Settings.largeText(this)) {
            ((TextView) findViewById(R.id.body_text)).setTextSize(19);
        }
        Intent i = getIntent();
        account = Prefs.account(this, i.getIntExtra("account", 0));
        folder = i.getStringExtra("folder");
        validity = i.getLongExtra("validity", 0);
        uids = i.getLongArrayExtra("uids");
        index = i.getIntExtra("index", 0);
        enable();
        if (account != null && uids != null) {
            Notifier.cancel(this, account.id);
            load(index, Settings.html(this), false);
        }
    }

    protected void onDestroy() {
        removeWeb();
        super.onDestroy();
    }

    private void click(int view, final int action) {
        findViewById(view).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                act(action);
            }
        });
    }

    private void enable() {
        boolean loaded = message != null;
        findViewById(R.id.reply).setEnabled(loaded);
        findViewById(R.id.reply_all).setEnabled(loaded);
        findViewById(R.id.delete).setEnabled(loaded && account != null);
        findViewById(R.id.newer).setEnabled(uids != null && index > 0);
        findViewById(R.id.older).setEnabled(uids != null && index < uids.length - 1);
    }

    /** Loads the message at a position of the list this was opened from. */
    private void load(final int position, final boolean html, final boolean full) {
        if (position < 0 || position >= uids.length) {
            return;
        }
        final long uid = uids[position];
        new NetTask(this, L.t("Loading...", "読み込み中...")) {
            private Message result;

            protected void work() throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(account, Prefs.trust(activity, account), this);
                    imap.login(account.login(), account.secret(), this);
                    result = imap.read(folder, validity, uid, html, full);
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                index = position;
                Changes.add(account.id, folder, uid, Changes.SEEN);
                show(result);
            }
        }.execute();
    }

    private static String subject(Message m) {
        return (m.flagged ? "★ " : "") + (m.subject.length() > 0 ? m.subject : L.t("(no subject)", "(件名なし)"));
    }

    private static String describe(Message m) {
        StringBuilder h = new StringBuilder();
        h.append(L.t("From: ", "差出人: ")).append(m.from).append('\n');
        h.append(L.t("To: ", "宛先: ")).append(m.to).append('\n');
        if (m.cc.length() > 0) {
            h.append("Cc: ").append(m.cc).append('\n');
        }
        h.append(L.t("Date: ", "日付: ")).append(m.dateText);
        for (Attachment a : m.attachments) {
            h.append(L.t("\nAttachment: ", "\n添付: ")).append(a);
        }
        return h.toString();
    }

    /** Shows a fetched message; also used by the device self test. */
    public void show(Message m) {
        message = m;
        Button files = (Button) findViewById(R.id.attachments);
        files.setVisibility(m.attachments.isEmpty() ? View.GONE : View.VISIBLE);
        files.setText(L.t("Save attachments", "添付ファイルを保存") + " (" + m.attachments.size() + ")");
        if (m.html != null) {
            showHtml(m);
        } else {
            showText(m);
        }
        enable();
    }

    private void showText(Message m) {
        removeWeb();
        ScrollView scroll = (ScrollView) findViewById(R.id.scroll);
        scroll.setVisibility(View.VISIBLE);
        ((TextView) findViewById(R.id.subject_text)).setText(subject(m));
        ((TextView) findViewById(R.id.header_text)).setText(describe(m));
        TextView body = (TextView) findViewById(R.id.body_text);
        body.setText(m.body);
        // Link detection is slow on long texts on old hardware.
        if (m.body.length() < 12000) {
            Linkify.addLinks(body, Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES);
        }
        scroll.scrollTo(0, 0);
    }

    private void removeWeb() {
        if (web != null) {
            ((ViewGroup) web.getParent()).removeView(web);
            web.destroy();
            web = null;
            weigh(0);
        }
    }

    private void weigh(int weight) {
        View holder = findViewById(R.id.web_holder);
        ((android.widget.LinearLayout.LayoutParams) holder.getLayoutParams()).weight = weight;
        holder.requestLayout();
    }

    private void showHtml(Message m) {
        removeWeb();
        findViewById(R.id.scroll).setVisibility(View.GONE);
        web = new WebView(this);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(false);
        settings.setAllowFileAccess(false);
        settings.setSavePassword(false);
        settings.setSaveFormData(false);
        settings.setBlockNetworkImage(!Settings.remoteImages(this));
        settings.setBuiltInZoomControls(true);
        if (Settings.largeText(this)) {
            settings.setTextSize(WebSettings.TextSize.LARGER);
        }
        web.setWebViewClient(new WebViewClient() {
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                follow(url);
                return true; // never navigate inside the message view
            }
        });
        String header = "<div style=\"border-bottom:1px solid #999;padding-bottom:4px;margin-bottom:8px\"><b>"
                + TextUtils.htmlEncode(subject(m)) + "</b><br><small>"
                + TextUtils.htmlEncode(describe(m)).replace("\n", "<br>") + "</small></div>";
        String end = m.truncated ? L.t("<p>(truncated)</p>", "<p>(長いため以降を省略しました)</p>") : "";
        web.loadDataWithBaseURL(null, "<meta http-equiv=\"Content-Type\" content=\"text/html; charset=utf-8\">"
                + header + Mime.sanitizeHtml(m.html) + end, "text/html", "utf-8", null);
        ((FrameLayout) findViewById(R.id.web_holder)).addView(web);
        weigh(1);
    }

    private void follow(String url) {
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.US);
        Intent i;
        if (scheme.equals("mailto")) {
            i = new Intent(Intent.ACTION_VIEW, uri, this, ComposeActivity.class);
        } else if (scheme.equals("http") || scheme.equals("https")) {
            i = new Intent(Intent.ACTION_VIEW, uri);
        } else {
            return;
        }
        try {
            startActivity(i);
        } catch (RuntimeException e) {
            toast(L.t("No app can open this link", "このリンクを開けるアプリがありません"));
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private String quoted() {
        StringBuilder quote = new StringBuilder();
        String body = message.body.length() > 4000 ? message.body.substring(0, 4000) : message.body;
        String[] lines = body.split("\n");
        for (int i = 0; i < lines.length; i++) {
            quote.append("> ").append(lines[i]).append('\n');
        }
        return quote.toString();
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            sb.append(sb.length() > 0 ? ", " : "").append(s);
        }
        return sb.toString();
    }

    private void reply(boolean all) {
        String subject = message.subject.regionMatches(true, 0, "Re:", 0, 3) ? message.subject
                : "Re: " + message.subject;
        String own = account == null ? "" : account.email;
        List<String> to = SmtpClient.addresses(message.replyTo.length() > 0 ? message.replyTo : message.from);
        List<String> cc = new java.util.ArrayList<String>();
        // Answering one's own sent mail goes to the original recipients.
        if (to.size() == 1 && to.get(0).equalsIgnoreCase(own)) {
            to = SmtpClient.addresses(message.to);
        }
        if (all) {
            List<String> others = SmtpClient.addresses(message.to + ", " + message.cc);
            for (String s : others) {
                if (!s.equalsIgnoreCase(own) && !to.contains(s)) {
                    cc.add(s);
                }
            }
        }
        Intent i = compose(subject, "\n\n" + message.from + " wrote:\n" + quoted());
        i.putExtra("to", join(to));
        i.putExtra("cc", join(cc));
        i.putExtra("inReplyTo", message.messageId);
        i.putExtra("references", message.references);
        startActivity(i);
    }

    private void forward() {
        if (message.attachments.isEmpty() || account == null) {
            forward(null);
            return;
        }
        final Message m = message;
        new AlertDialog.Builder(this).setMessage(L.t("Forward the attachments too?", "添付ファイルも転送しますか?"))
                .setPositiveButton(L.t("Include", "含める"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        Downloads.forForwarding(ViewActivity.this, account, folder, validity, m.uid,
                                m.attachments, new Downloads.Done() {
                                    public void uploads(List<Upload> files) {
                                        forward(files);
                                    }
                                });
                    }
                }).setNegativeButton(L.t("Text only", "本文のみ"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        forward(null);
                    }
                }).show();
    }

    private void forward(List<Upload> files) {
        String subject = message.subject.regionMatches(true, 0, "Fwd:", 0, 4) ? message.subject
                : "Fwd: " + message.subject;
        String body = "\n\n" + L.t("---------- Forwarded message ----------\nFrom: ",
                "---------- 転送されたメッセージ ----------\n差出人: ") + message.from
                + L.t("\nDate: ", "\n日付: ") + message.dateText + L.t("\nSubject: ", "\n件名: ") + message.subject
                + L.t("\nTo: ", "\n宛先: ") + message.to + "\n\n"
                + (message.body.length() > 12000 ? message.body.substring(0, 12000) : message.body);
        Intent i = compose(subject, body);
        if (files != null) {
            ComposeActivity.putFiles(i, files);
        }
        startActivity(i);
    }

    private Intent compose(String subject, String body) {
        Intent i = new Intent(this, ComposeActivity.class);
        if (account != null) {
            i.putExtra("account", account.id);
        }
        i.putExtra("subject", subject);
        i.putExtra("body", body);
        return i;
    }

    private void chooseAttachment() {
        final CharSequence[] items = new CharSequence[message.attachments.size()];
        for (int i = 0; i < items.length; i++) {
            items[i] = message.attachments.get(i).toString();
        }
        final Message m = message;
        new AlertDialog.Builder(this).setTitle(L.t("Save to SD card", "SDカードに保存"))
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        Downloads.save(ViewActivity.this, account, folder, validity, m.uid,
                                m.attachments.get(which));
                    }
                }).show();
    }

    private void shareText() {
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, message.subject);
        i.putExtra(Intent.EXTRA_TEXT,
                message.body.length() > 20000 ? message.body.substring(0, 20000) : message.body);
        startActivity(Intent.createChooser(i, L.t("Share", "共有")));
    }

    private void showHeaders() {
        final long uid = message.uid;
        new NetTask(this, L.t("Loading...", "読み込み中...")) {
            private String headers;

            protected void work() throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(account, Prefs.trust(activity, account), this);
                    imap.login(account.login(), account.secret(), this);
                    headers = imap.headers(folder, validity, uid);
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                new AlertDialog.Builder(activity).setTitle(L.t("Headers", "ヘッダー")).setMessage(headers)
                        .setPositiveButton("OK", null).show();
            }
        }.execute();
    }

    private Runnable close() {
        return new Runnable() {
            public void run() {
                finish();
            }
        };
    }

    private void act(int action) {
        if (message == null) {
            return;
        }
        if (action == MENU_REPLY || action == MENU_REPLY_ALL) {
            reply(action == MENU_REPLY_ALL);
        } else if (action == MENU_FORWARD) {
            forward();
        } else if (action == MENU_SHARE) {
            shareText();
        } else if (account == null) {
            return;
        } else if (action == MENU_DELETE) {
            boolean inTrash = Folder.TRASH.equals(getIntent().getStringExtra("special"));
            MessageAction.confirmDelete(this, account, folder, validity, message.uid, inTrash, message.subject,
                    close());
        } else if (action == MENU_UNREAD) {
            MessageAction.run(this, account, folder, validity, message.uid, Changes.UNSEEN, close());
        } else if (action == MENU_FLAG) {
            final Message m = message;
            MessageAction.run(this, account, folder, validity, m.uid, m.flagged ? Changes.UNFLAG : Changes.FLAG,
                    new Runnable() {
                        public void run() {
                            m.flagged = !m.flagged;
                            show(m);
                        }
                    });
        } else if (action == MENU_FILES) {
            chooseAttachment();
        } else if (action == MENU_HTML) {
            if (message.html != null) {
                message.html = null;
                show(message);
            } else {
                load(index, true, false);
            }
        } else if (action == MENU_FULL) {
            load(index, message.html != null, true);
        } else if (action == MENU_HEADERS) {
            showHeaders();
        } else if (action == MENU_MOVE) {
            MessageAction.move(this, account, folder, validity, new long[] {message.uid}, null, close());
        } else if (action == MENU_ARCHIVE) {
            MessageAction.move(this, account, folder, validity, new long[] {message.uid}, Folder.ARCHIVE,
                    close());
        } else if (action == MENU_JUNK) {
            MessageAction.move(this, account, folder, validity, new long[] {message.uid}, Folder.JUNK, close());
        }
    }

    private static MenuItem item(Menu menu, int id, String title, int icon, char key) {
        MenuItem item = menu.add(0, id, id, title);
        if (icon != 0) {
            item.setIcon(icon);
        }
        if (key != 0) {
            item.setAlphabeticShortcut(key);
        }
        return item;
    }

    public boolean onCreateOptionsMenu(Menu menu) {
        item(menu, MENU_REPLY, L.t("Reply", "返信"), android.R.drawable.ic_menu_send, 'r');
        item(menu, MENU_REPLY_ALL, L.t("Reply all", "全員に返信"), android.R.drawable.ic_menu_revert, 'a');
        item(menu, MENU_FORWARD, L.t("Forward", "転送"), android.R.drawable.ic_menu_share, 'f');
        item(menu, MENU_DELETE, L.t("Delete", "削除"), android.R.drawable.ic_menu_delete, 'd');
        item(menu, MENU_UNREAD, L.t("Mark unread", "未読にする"), android.R.drawable.ic_menu_view, 'u');
        item(menu, MENU_FLAG, L.t("Star", "スター"), android.R.drawable.star_off, 's');
        item(menu, MENU_HTML, L.t("HTML / text", "HTML / テキスト"), 0, 'h');
        item(menu, MENU_FILES, L.t("Attachments", "添付ファイル"), 0, (char) 0);
        item(menu, MENU_MOVE, L.t("Move to folder", "フォルダへ移動"), 0, 'm');
        item(menu, MENU_ARCHIVE, L.t("Archive", "アーカイブ"), 0, 'e');
        item(menu, MENU_JUNK, L.t("Report spam", "迷惑メールにする"), 0, (char) 0);
        item(menu, MENU_SHARE, L.t("Share text", "本文を共有"), 0, (char) 0);
        item(menu, MENU_HEADERS, L.t("Show headers", "ヘッダーを表示"), 0, (char) 0);
        item(menu, MENU_FULL, L.t("Load more of it", "省略部分を読み込む"), 0, (char) 0);
        return true;
    }

    public boolean onPrepareOptionsMenu(Menu menu) {
        menu.findItem(MENU_HTML).setVisible(message != null && message.hasHtml);
        menu.findItem(MENU_FILES).setVisible(message != null && !message.attachments.isEmpty());
        menu.findItem(MENU_FULL).setVisible(message != null && message.truncated);
        return true;
    }

    public boolean onOptionsItemSelected(MenuItem item) {
        act(item.getItemId());
        return true;
    }
}
