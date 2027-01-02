package io.github.ahahanoda.legacymail.ui;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.MultiAutoCompleteTextView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import io.github.ahahanoda.legacymail.R;
import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.Folder;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.Outgoing;
import io.github.ahahanoda.legacymail.mail.SmtpClient;
import io.github.ahahanoda.legacymail.mail.Upload;
import io.github.ahahanoda.legacymail.net.L;

public class ComposeActivity extends Activity {
    private static final int MENU_SEND = 1;
    private static final int MENU_CC = 2;
    private static final int MENU_DRAFT = 3;
    private static final int MENU_DISCARD = 4;
    private static final int MENU_ATTACH = 5;
    private static final int PICK = 1;

    private List<Account> accounts;
    private int from;
    private String inReplyTo = "";
    private String references = "";
    private String initial;
    private boolean fromDraft;
    private boolean sending;
    private final List<Upload> files = new ArrayList<Upload>();

    private EditText edit(int id) {
        return (EditText) findViewById(id);
    }

    private String text(int id) {
        return edit(id).getText().toString();
    }

    private Account account() {
        return accounts.isEmpty() ? null : accounts.get(from);
    }

    private Outgoing outgoing() {
        Outgoing o = new Outgoing();
        o.to = text(R.id.to);
        o.cc = text(R.id.cc);
        o.bcc = text(R.id.bcc);
        o.subject = text(R.id.subject);
        o.body = text(R.id.body);
        o.inReplyTo = inReplyTo;
        o.references = references;
        o.files.addAll(files);
        return o;
    }

    private String content() {
        Outgoing o = outgoing();
        return o.to + "\n" + o.cc + "\n" + o.bcc + "\n" + o.subject + "\n" + o.body + "\n" + o.files.size();
    }

    private static String signature(Account a) {
        return a == null || a.signature.trim().length() == 0 ? "" : "\n\n-- \n" + a.signature;
    }

    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.compose);
        accounts = Prefs.accounts(this);
        Intent i = getIntent();
        Account current = Prefs.current(this);
        int wanted = i.getIntExtra("account", current == null ? 0 : current.id);
        for (int j = 0; j < accounts.size(); j++) {
            if (accounts.get(j).id == wanted) {
                from = j;
            }
        }
        setUpCompletion(R.id.to);
        setUpCompletion(R.id.cc);
        setUpCompletion(R.id.bcc);

        Outgoing o = fromIntent(i);
        Outgoing draft = account() == null ? null : Prefs.draft(this, account().id);
        // A shared file without any text is still a new message, not the draft.
        if (o == null && (i.hasExtra("paths") || i.hasExtra(Intent.EXTRA_STREAM))) {
            o = new Outgoing();
        }
        if (o == null && draft != null) {
            fromDraft = true;
            fill(draft);
            Toast.makeText(this, L.t("Draft opened", "下書きを開きました"), Toast.LENGTH_SHORT).show();
        } else {
            if (o == null) {
                o = new Outgoing();
            }
            // Signature goes above quoted text.
            o.body = signature(account()) + o.body;
            fill(o);
            if (state == null) {
                addFiles(filesFromIntent(i));
                addShared(i);
            }
        }
        if (state != null) {
            files.clear();
            files.addAll(unpack(state.getStringArray("paths"), state.getStringArray("names"),
                    state.getStringArray("types")));
        }
        showFiles();
        setUpFrom();
        if (text(R.id.to).length() > 0) {
            edit(R.id.body).requestFocus();
            edit(R.id.body).setSelection(0);
        }
        initial = content();
        if (!fromDraft && !files.isEmpty()) {
            initial = ""; // attachments brought along are worth asking about
        }
        findViewById(R.id.file_list).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                removeFile();
            }
        });
        findViewById(R.id.send).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                send();
            }
        });
    }

    /** Reply and forward extras, mailto: links and shared text; null for a blank message. */
    private static Outgoing fromIntent(Intent i) {
        Outgoing o = new Outgoing();
        boolean any = false;
        if (i.getData() != null && "mailto".equals(i.getData().getScheme())) {
            String s = i.getData().getEncodedSchemeSpecificPart();
            int q = s.indexOf('?');
            o.to = Uri.decode(q < 0 ? s : s.substring(0, q));
            if (q >= 0) {
                for (String pair : s.substring(q + 1).split("&")) {
                    int eq = pair.indexOf('=');
                    String value = eq < 0 ? "" : Uri.decode(pair.substring(eq + 1));
                    if (pair.startsWith("subject=")) {
                        o.subject = value;
                    } else if (pair.startsWith("body=")) {
                        o.body = "\n" + value;
                    } else if (pair.startsWith("cc=")) {
                        o.cc = value;
                    }
                }
            }
            return o;
        }
        String[] shared = i.getStringArrayExtra(Intent.EXTRA_EMAIL);
        for (int j = 0; shared != null && j < shared.length; j++) {
            o.to += (j > 0 ? ", " : "") + shared[j];
            any = true;
        }
        String[][] keys = {{"to", null}, {"cc", null}, {"subject", Intent.EXTRA_SUBJECT}, {"body", Intent.EXTRA_TEXT}};
        String[] values = new String[keys.length];
        for (int j = 0; j < keys.length; j++) {
            values[j] = i.getStringExtra(keys[j][0]);
            if (values[j] == null && keys[j][1] != null) {
                values[j] = i.getStringExtra(keys[j][1]);
            }
            any |= values[j] != null;
        }
        if (!any) {
            return null;
        }
        o.to = values[0] != null ? values[0] : o.to;
        o.cc = values[1] != null ? values[1] : "";
        o.subject = values[2] != null ? values[2] : "";
        o.body = values[3] != null ? values[3] : "";
        o.inReplyTo = i.getStringExtra("inReplyTo") != null ? i.getStringExtra("inReplyTo") : "";
        o.references = i.getStringExtra("references") != null ? i.getStringExtra("references") : "";
        return o;
    }

    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        Intent packed = new Intent();
        putFiles(packed, files);
        state.putAll(packed.getExtras());
    }

    /** Adds private copies of files, as extras for this screen. */
    static void putFiles(Intent i, List<Upload> list) {
        String[] paths = new String[list.size()];
        String[] names = new String[list.size()];
        String[] types = new String[list.size()];
        for (int j = 0; j < paths.length; j++) {
            paths[j] = list.get(j).file.getPath();
            names[j] = list.get(j).name;
            types[j] = list.get(j).type;
        }
        i.putExtra("paths", paths);
        i.putExtra("names", names);
        i.putExtra("types", types);
    }

    private static List<Upload> unpack(String[] paths, String[] names, String[] types) {
        List<Upload> result = new ArrayList<Upload>();
        for (int j = 0; paths != null && names != null && types != null && j < paths.length; j++) {
            result.add(new Upload(new File(paths[j]), names[j], types[j]));
        }
        return result;
    }

    /**
     * Any application can start this screen, so only copies we made ourselves
     * are accepted by path.
     */
    private List<Upload> filesFromIntent(Intent i) {
        List<Upload> result = new ArrayList<Upload>();
        for (Upload u : unpack(i.getStringArrayExtra("paths"), i.getStringArrayExtra("names"),
                i.getStringArrayExtra("types"))) {
            try {
                if (u.file.getCanonicalFile().getParentFile()
                        .equals(Files.outbox(this).getCanonicalFile()) && u.file.isFile()) {
                    result.add(u);
                }
            } catch (IOException ignored) {
            }
        }
        return result;
    }

    /** A file or picture sent here with "share". */
    private void addShared(Intent i) {
        if (Intent.ACTION_SEND.equals(i.getAction()) && i.getParcelableExtra(Intent.EXTRA_STREAM) instanceof Uri) {
            attach((Uri) i.getParcelableExtra(Intent.EXTRA_STREAM));
        }
    }

    private long used() {
        long total = 0;
        for (Upload u : files) {
            total += u.file.length();
        }
        return total;
    }

    private void addFiles(List<Upload> more) {
        files.addAll(more);
        showFiles();
    }

    private void attach(Uri uri) {
        try {
            files.add(Files.importUri(this, uri, Files.MAX_UPLOAD - used()));
        } catch (Exception e) {
            Toast.makeText(this, L.t("Could not attach: ", "添付できません: ") + e.getMessage(), Toast.LENGTH_LONG)
                    .show();
        }
        showFiles();
    }

    private void showFiles() {
        TextView v = (TextView) findViewById(R.id.file_list);
        StringBuilder sb = new StringBuilder();
        for (Upload u : files) {
            sb.append(sb.length() > 0 ? "\n" : "").append(L.t("Attachment: ", "添付: ")).append(u);
        }
        v.setText(sb);
        v.setVisibility(files.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void removeFile() {
        CharSequence[] items = new CharSequence[files.size()];
        for (int j = 0; j < items.length; j++) {
            items[j] = files.get(j).toString();
        }
        new AlertDialog.Builder(this).setTitle(L.t("Remove attachment", "添付を外す"))
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        deleteFiles(Collections.singletonList(files.remove(which)));
                        showFiles();
                    }
                }).show();
    }

    private void chooseSource() {
        CharSequence[] items = {L.t("File on the SD card", "SDカードのファイル"),
            L.t("From another app", "他のアプリから選ぶ")};
        new AlertDialog.Builder(this).setTitle(L.t("Attach", "添付"))
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            browse(Environment.getExternalStorageDirectory());
                        } else {
                            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                            i.setType("*/*");
                            i.addCategory(Intent.CATEGORY_OPENABLE);
                            try {
                                startActivityForResult(Intent.createChooser(i, L.t("Attach", "添付")), PICK);
                            } catch (RuntimeException e) {
                                browse(Environment.getExternalStorageDirectory());
                            }
                        }
                    }
                }).show();
    }

    /** A minimal file chooser, as old devices often have none. */
    private void browse(final File dir) {
        File[] found = dir.listFiles();
        if (found == null) {
            Toast.makeText(this, L.t("No SD card available", "SDカードが使えません"), Toast.LENGTH_LONG).show();
            return;
        }
        Arrays.sort(found, new Comparator<File>() {
            public int compare(File a, File b) {
                if (a.isDirectory() != b.isDirectory()) {
                    return a.isDirectory() ? -1 : 1;
                }
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        final List<File> entries = new ArrayList<File>();
        List<String> names = new ArrayList<String>();
        if (!dir.equals(Environment.getExternalStorageDirectory())) {
            entries.add(dir.getParentFile());
            names.add("..");
        }
        for (File f : found) {
            if (!f.getName().startsWith(".")) {
                entries.add(f);
                names.add(f.isDirectory() ? f.getName() + "/" : f.getName());
            }
        }
        new AlertDialog.Builder(this).setTitle(dir.getPath())
                .setItems(names.toArray(new CharSequence[names.size()]), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        File f = entries.get(which);
                        if (f.isDirectory()) {
                            browse(f);
                        } else {
                            attach(Uri.fromFile(f));
                        }
                    }
                }).show();
    }

    protected void onActivityResult(int request, int result, Intent data) {
        if (request == PICK && result == RESULT_OK && data != null && data.getData() != null) {
            attach(data.getData());
        }
    }

    private void fill(Outgoing o) {
        edit(R.id.to).setText(o.to);
        edit(R.id.cc).setText(o.cc);
        edit(R.id.bcc).setText(o.bcc);
        edit(R.id.subject).setText(o.subject);
        edit(R.id.body).setText(o.body);
        inReplyTo = o.inReplyTo;
        references = o.references;
        files.addAll(o.files);
        if (o.cc.length() > 0 || o.bcc.length() > 0) {
            showCc();
        }
    }

    private void showCc() {
        findViewById(R.id.cc).setVisibility(View.VISIBLE);
        findViewById(R.id.bcc).setVisibility(View.VISIBLE);
    }

    private void setUpCompletion(int id) {
        MultiAutoCompleteTextView v = (MultiAutoCompleteTextView) findViewById(id);
        v.setTokenizer(new MultiAutoCompleteTextView.CommaTokenizer());
        v.setThreshold(2);
        v.setAdapter(new ArrayAdapter<String>(this, android.R.layout.simple_dropdown_item_1line,
                Prefs.history(this)));
    }

    private void setUpFrom() {
        Spinner spinner = (Spinner) findViewById(R.id.from);
        if (accounts.size() < 2) {
            spinner.setVisibility(View.GONE);
            return;
        }
        String[] names = new String[accounts.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = accounts.get(i).email;
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(from);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position == from) {
                    return;
                }
                String old = signature(account());
                from = position;
                String body = text(R.id.body);
                String now = signature(account());
                int at = old.length() > 0 ? body.indexOf(old) : -1;
                if (at >= 0) {
                    edit(R.id.body).setText(body.substring(0, at) + now + body.substring(at + old.length()));
                } else if (old.length() == 0) {
                    edit(R.id.body).setText(now + body);
                }
            }

            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    private void send() {
        if (sending) {
            return;
        }
        if (!Settings.confirmSend(this)) {
            transmit();
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage(L.t("Send this message?\n\nTo: ", "送信しますか?\n\n宛先: ") + text(R.id.to))
                .setPositiveButton(L.t("Send", "送信"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int which) {
                        transmit();
                    }
                }).setNegativeButton(L.t("Cancel", "キャンセル"), null).show();
    }

    private void transmit() {
        if (sending) {
            return;
        }
        final Account account = account();
        if (account == null || !account.isComplete()) {
            Toast.makeText(this, L.t("Set up an account first", "先にアカウントを設定してください"), Toast.LENGTH_LONG).show();
            return;
        }
        final Outgoing message = outgoing();
        sending = true;
        new NetTask(this, L.t("Sending...", "送信中...")) {
            private volatile boolean delivered;
            private String warning;

            protected void work() throws Exception {
                // Built into a file first: attachments do not fit in memory.
                File built = Files.temporary(activity);
                try {
                    SmtpClient.Envelope envelope;
                    OutputStream out = new BufferedOutputStream(new FileOutputStream(built));
                    try {
                        envelope = SmtpClient.build(account, message, out);
                    } finally {
                        out.close();
                    }
                    transfer(envelope, built);
                    if (account.saveSent) {
                        // A failure here must not look like a failed send, or it gets sent twice.
                        try {
                            storeCopy(built);
                        } catch (Exception e) {
                            warning = L.t("Could not store a copy in Sent: ", "送信済みフォルダに保存できませんでした: ")
                                    + e.getMessage();
                        }
                    }
                } finally {
                    built.delete();
                }
            }

            private void transfer(SmtpClient.Envelope envelope, File built) throws Exception {
                SmtpClient smtp = new SmtpClient(newConnection());
                InputStream in = new FileInputStream(built);
                try {
                    smtp.connect(account, Prefs.trust(activity, account), this);
                    smtp.login(account.login(), account.secret(), this);
                    smtp.send(envelope, in, this);
                    delivered = true;
                } finally {
                    in.close();
                    smtp.quit();
                }
            }

            private void storeCopy(File built) throws Exception {
                ImapClient imap = new ImapClient(newConnection());
                try {
                    imap.connect(account, Prefs.trust(activity, account), this);
                    imap.login(account.login(), account.secret(), this);
                    Folder folder = Folder.find(imap.folders(), Folder.SENT);
                    if (folder == null) {
                        throw new IOException(L.t("There is no Sent folder", "送信済みフォルダがありません"));
                    }
                    imap.append(folder.name, built);
                } finally {
                    imap.logout();
                }
            }

            protected void succeeded() {
                done(warning != null ? L.t("Sent. ", "送信しました。") + warning : L.t("Sent", "送信しました"));
            }

            private void done(String note) {
                List<String> used = SmtpClient.addresses(message.to + "," + message.cc + "," + message.bcc);
                Prefs.remember(activity, used);
                if (fromDraft) {
                    Prefs.clearDraft(activity, account.id);
                }
                deleteFiles(message.files);
                Toast.makeText(activity, note, Toast.LENGTH_LONG).show();
                finish();
            }

            protected void failed(String error) {
                sending = false;
                super.failed(error);
            }

            protected void onCancelled() {
                sending = false;
                if (delivered) {
                    done(L.t("Sent", "送信しました"));
                } else {
                    Toast.makeText(activity, L.t("Cancelled (it may already have been sent)",
                            "中止しました (送信済みの可能性もあります)"), Toast.LENGTH_LONG)
                            .show();
                }
            }
        }.execute();
    }

    /** Deletes the private copies that no saved draft still refers to. */
    private void deleteFiles(List<Upload> list) {
        java.util.Set<String> kept = Prefs.draftFiles(this);
        for (Upload u : list) {
            if (!kept.contains(u.file.getPath())) {
                u.file.delete();
            }
        }
    }

    private void discard() {
        if (fromDraft && account() != null) {
            Prefs.clearDraft(this, account().id);
        }
        deleteFiles(files);
        finish();
    }

    private void saveDraft() {
        if (account() == null) {
            return;
        }
        Prefs.saveDraft(this, account().id, outgoing());
        fromDraft = true;
        initial = content();
        Toast.makeText(this, L.t("Draft saved", "下書きを保存しました"), Toast.LENGTH_SHORT).show();
    }

    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_SEND, 0, L.t("Send", "送信")).setIcon(android.R.drawable.ic_menu_send).setAlphabeticShortcut('s');
        menu.add(0, MENU_CC, 1, "Cc/Bcc").setIcon(android.R.drawable.ic_menu_add).setAlphabeticShortcut('b');
        menu.add(0, MENU_DRAFT, 3, L.t("Save draft", "下書き保存")).setIcon(android.R.drawable.ic_menu_save)
                .setAlphabeticShortcut('d');
        menu.add(0, MENU_ATTACH, 2, L.t("Attach", "添付")).setIcon(android.R.drawable.ic_menu_upload)
                .setAlphabeticShortcut('a');
        menu.add(0, MENU_DISCARD, 4, L.t("Discard", "破棄")).setIcon(android.R.drawable.ic_menu_delete);
        return true;
    }

    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_SEND) {
            send();
        } else if (item.getItemId() == MENU_CC) {
            showCc();
            findViewById(R.id.cc).requestFocus();
        } else if (item.getItemId() == MENU_ATTACH) {
            chooseSource();
        } else if (item.getItemId() == MENU_DISCARD) {
            discard();
        } else {
            saveDraft();
        }
        return true;
    }

    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // Alt+Enter sends from a hardware keyboard.
        if (keyCode == KeyEvent.KEYCODE_ENTER && event.isAltPressed()) {
            send();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK && !content().equals(initial)) {
            boolean overwrites = !fromDraft && account() != null && Prefs.draft(this, account().id) != null;
            new AlertDialog.Builder(this)
                    .setMessage(overwrites
                            ? L.t("Unsent message. Saving it replaces your earlier draft.",
                                    "書きかけのメールがあります。保存すると以前の下書きは上書きされます。")
                            : L.t("Unsent message", "書きかけのメールがあります"))
                    .setPositiveButton(L.t("Save draft", "下書き保存"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int which) {
                            saveDraft();
                            finish();
                        }
                    }).setNeutralButton(L.t("Discard", "破棄"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int which) {
                            discard();
                        }
                    }).setNegativeButton(L.t("Back", "戻る"), null).show();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
