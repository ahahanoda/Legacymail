package io.github.ahahanoda.legacymail.mail;

import io.github.ahahanoda.legacymail.net.L;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

import io.github.ahahanoda.legacymail.net.Connection;
import io.github.ahahanoda.legacymail.net.Log;
import io.github.ahahanoda.legacymail.net.Trust;

/** Minimal IMAP4rev1 client: just enough to list and read one mailbox. */
public class ImapClient {
    private static final int MAX_LITERAL = 192 * 1024;
    private static final int MAX_BODY = 48 * 1024;
    /** HTML is mostly markup, so more of it is needed to get the same text. */
    private static final int MAX_HTML = 96 * 1024;
    private static final int CHUNK = 48 * 1024;

    private final Connection c;
    private int tag;
    private int exists;
    private long uidValidity;
    private long uidNext;
    private String capabilities = "";

    public ImapClient(Connection c) {
        this.c = c;
    }

    public void connect(Account a, Trust trust, Log log) throws IOException {
        c.open(a.imapHost, a.imapPort, log);
        c.startTls(a.imapHost, a.imapPort, trust, log);
        String greeting = c.readLine();
        log.line("S: " + greeting);
        if (!greeting.startsWith("* OK")) {
            throw new IOException(L.t("Unexpected IMAP greeting: ", "IMAPサーバーの応答が不正です: ") + greeting);
        }
    }

    public void login(String user, String password, Log log) throws IOException {
        log.line("C: LOGIN " + user + " ****");
        String t = nextTag();
        c.write(t + " LOGIN ");
        argument(user);
        c.write(" ");
        argument(password);
        c.writeLine("");
        finish(t, L.t("Login", "ログイン"), new ArrayList<List<Object>>());
        log.line(L.t("IMAP login succeeded", "IMAPログイン成功"));
        StringBuilder caps = new StringBuilder(" ");
        for (List<Object> r : command("CAPABILITY", L.t("Capability check", "機能の確認"))) {
            if (r.size() > 2 && "CAPABILITY".equalsIgnoreCase(str(r.get(1)))) {
                for (int i = 2; i < r.size(); i++) {
                    caps.append(str(r.get(i)).toUpperCase(Locale.US)).append(' ');
                }
            }
        }
        capabilities = caps.toString();
    }

    private boolean has(String capability) {
        return capabilities.indexOf(" " + capability + " ") >= 0;
    }

    private void argument(String s) throws IOException {
        boolean plain = true;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 0x20 || ch >= 0x7f) {
                plain = false;
            }
        }
        if (plain) {
            c.write("\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"");
        } else {
            byte[] b = s.getBytes("UTF-8");
            c.writeLine("{" + b.length + "}");
            String r = c.readLine();
            if (!r.startsWith("+")) {
                throw new IOException(L.t("Login failed: ", "ログイン失敗: ") + r);
            }
            c.write(s);
        }
    }

    private String nextTag() {
        return "a" + (++tag);
    }

    private List<List<Object>> command(String cmd, String what) throws IOException {
        String t = nextTag();
        c.writeLine(t + " " + cmd);
        List<List<Object>> untagged = new ArrayList<List<Object>>();
        finish(t, what, untagged);
        return untagged;
    }

    private void finish(String t, String what, List<List<Object>> untagged) throws IOException {
        while (true) {
            List<Object> r = new Reader(c.readLineBytes()).response();
            if (r.size() >= 2 && "*".equals(r.get(0))) {
                if (r.size() >= 3 && "EXISTS".equalsIgnoreCase(str(r.get(2)))) {
                    exists = (int) number(r.get(1));
                }
                untagged.add(r);
            } else if (r.size() >= 2 && t.equals(r.get(0))) {
                if (!"OK".equalsIgnoreCase(str(r.get(1)))) {
                    throw new IOException(what + L.t(" failed: ", "に失敗: ") + (r.size() > 2 ? str(r.get(2)) : str(r.get(1))));
                }
                return;
            }
        }
    }

    public int select() throws IOException {
        return select("INBOX", 0);
    }

    /**
     * @param expected UIDVALIDITY the caller's UIDs belong to, or 0. A mismatch
     *        means the same UID may now be a different message.
     */
    public int select(String folder, long expected) throws IOException {
        exists = 0;
        uidValidity = 0;
        uidNext = 0;
        String t = nextTag();
        c.write(t + " SELECT ");
        argument(folder);
        c.writeLine("");
        List<List<Object>> untagged = new ArrayList<List<Object>>();
        finish(t, L.t("Opening folder", "フォルダの選択"), untagged);
        for (List<Object> r : untagged) {
            if (r.size() > 2 && "OK".equalsIgnoreCase(str(r.get(1)))) {
                String text = str(r.get(2)).trim(); // keeps the space after OK
                if (text.toUpperCase(Locale.US).startsWith("[UIDVALIDITY ") && text.indexOf(']') > 0) {
                    uidValidity = number(text.substring(13, text.indexOf(']')));
                } else if (text.toUpperCase(Locale.US).startsWith("[UIDNEXT ") && text.indexOf(']') > 0) {
                    uidNext = number(text.substring(9, text.indexOf(']')));
                }
            }
        }
        if (expected != 0 && expected != uidValidity) {
            throw new IOException(L.t("The list is out of date. Refresh and try again", "一覧が古くなっています。更新してからやり直してください"));
        }
        return exists;
    }

    public long uidValidity() {
        return uidValidity;
    }

    private static final String LIST_ITEMS =
            " (UID FLAGS INTERNALDATE BODY.PEEK[HEADER.FIELDS (SUBJECT FROM TO DATE)])";

    /** Newest first. */
    public List<Message> list(int max) throws IOException {
        return list("INBOX", max);
    }

    public List<Message> list(String folder, int max) throws IOException {
        if (select(folder, 0) == 0) {
            return new ArrayList<Message>();
        }
        return messages(command("FETCH " + Math.max(1, exists - max + 1) + ":" + exists + LIST_ITEMS,
                L.t("Listing messages", "一覧の取得")));
    }

    /** Server side full text search, newest first. */
    public List<Message> search(String folder, String query, int max) throws IOException {
        select(folder, 0);
        String t = nextTag();
        c.write(t + " UID SEARCH CHARSET UTF-8 TEXT ");
        argument(query.replace('\r', ' ').replace('\n', ' '));
        c.writeLine("");
        List<List<Object>> untagged = new ArrayList<List<Object>>();
        finish(t, L.t("Search", "検索"), untagged);
        List<Long> uids = new ArrayList<Long>();
        for (List<Object> r : untagged) {
            if (r.size() > 1 && "SEARCH".equalsIgnoreCase(str(r.get(1)))) {
                for (int i = 2; i < r.size(); i++) {
                    long uid = number(r.get(i));
                    if (uid > 0) {
                        uids.add(Long.valueOf(uid));
                    }
                }
            }
        }
        if (uids.isEmpty()) {
            return new ArrayList<Message>();
        }
        Collections.sort(uids);
        StringBuilder set = new StringBuilder();
        for (int i = Math.max(0, uids.size() - max); i < uids.size(); i++) {
            set.append(set.length() > 0 ? "," : "").append(uids.get(i));
        }
        return messages(command("UID FETCH " + set + LIST_ITEMS, L.t("Fetching results", "検索結果の取得")));
    }

    private static List<Message> messages(List<List<Object>> rs) {
        List<Message> result = new ArrayList<Message>();
        for (List<Object> r : rs) {
            List<?> items = fetchItems(r);
            if (items == null) {
                continue;
            }
            Message m = new Message();
            m.uid = number(value(items, "UID"));
            Object flags = value(items, "FLAGS");
            String f = flags == null ? "" : flags.toString().toLowerCase(Locale.US);
            if (f.indexOf("\\deleted") >= 0) {
                continue;
            }
            m.seen = f.indexOf("\\seen") >= 0;
            m.flagged = f.indexOf("\\flagged") >= 0;
            m.date = internalDate(str(value(items, "INTERNALDATE")));
            Map<String, byte[]> h = Mime.headers(bytes(value(items, "BODY[HEADER")));
            m.subject = Mime.decodeHeader(h.get("subject"));
            m.from = Mime.decodeHeader(h.get("from"));
            m.to = Mime.decodeHeader(h.get("to"));
            if (m.uid > 0) {
                result.add(m);
            }
        }
        Collections.sort(result, new Comparator<Message>() {
            public int compare(Message a, Message b) {
                return a.uid < b.uid ? 1 : a.uid > b.uid ? -1 : 0;
            }
        });
        return result;
    }

    public List<Folder> folders() throws IOException {
        List<Folder> result = new ArrayList<Folder>();
        for (List<Object> r : command("LIST \"\" \"*\"", L.t("Listing folders", "フォルダ一覧の取得"))) {
            if (r.size() < 5 || !"LIST".equalsIgnoreCase(str(r.get(1))) || !(r.get(2) instanceof List<?>)) {
                continue;
            }
            String attributes = r.get(2).toString().toLowerCase(Locale.US);
            if (attributes.indexOf("\\noselect") >= 0 || attributes.indexOf("\\nonexistent") >= 0) {
                continue;
            }
            String raw = Charsets.decode(bytes(r.get(4)), "utf-8");
            result.add(new Folder(raw, r.get(3) == null ? "" : str(r.get(3)), attributes));
        }
        Folder.resolveSpecial(result);
        return result;
    }

    private static String set(long[] uids) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < uids.length; i++) {
            sb.append(i > 0 ? "," : "").append(uids[i]);
        }
        return sb.toString();
    }

    public void setFlag(String folder, long validity, long uid, String flag, boolean on) throws IOException {
        setFlags(folder, validity, new long[] {uid}, flag, on);
    }

    public void setFlags(String folder, long validity, long[] uids, String flag, boolean on) throws IOException {
        select(folder, validity);
        command("UID STORE " + set(uids) + (on ? " +" : " -") + "FLAGS.SILENT (" + flag + ")",
                L.t("Changing flags", "フラグの変更"));
    }

    public void markAllRead(String folder) throws IOException {
        if (select(folder, 0) > 0) {
            command("STORE 1:* +FLAGS.SILENT (\\Seen)", L.t("Marking as read", "既読にする"));
        }
    }

    /** Permanently removes everything in the trash folder, and nowhere else. */
    public void emptyTrash() throws IOException {
        Folder trash = Folder.find(folders(), Folder.TRASH);
        if (trash == null) {
            throw new IOException(L.t("No trash folder found", "ゴミ箱フォルダが見つかりません"));
        }
        if (select(trash.name, 0) > 0) {
            command("STORE 1:* +FLAGS.SILENT (\\Deleted)", L.t("Emptying trash", "ゴミ箱を空にする"));
            command("EXPUNGE", L.t("Emptying trash", "ゴミ箱を空にする"));
        }
    }

    public void delete(String folder, long validity, long uid) throws IOException {
        delete(folder, validity, new long[] {uid});
    }

    /**
     * Moves messages to the trash; inside the trash, removes them for good. Never
     * issues a plain EXPUNGE, which would also remove other flagged messages.
     */
    public void delete(String folder, long validity, long[] uids) throws IOException {
        Folder trash = Folder.find(folders(), Folder.TRASH);
        if (trash == null) {
            throw new IOException(L.t("No trash folder found, nothing was deleted",
                    "ゴミ箱フォルダが見つからないため、削除しませんでした"));
        }
        if (!trash.name.equals(folder)) {
            move(folder, validity, uids, trash.name);
            return;
        }
        select(folder, validity);
        remove(set(uids));
    }

    public void move(String folder, long validity, long[] uids, String target) throws IOException {
        if (folder.equals(target)) {
            return;
        }
        select(folder, validity);
        String what = L.t("Moving", "移動");
        if (has("MOVE")) {
            mailboxCommand("UID MOVE " + set(uids) + " ", target, what);
            return;
        }
        mailboxCommand("UID COPY " + set(uids) + " ", target, what);
        remove(set(uids));
    }

    private void remove(String uids) throws IOException {
        command("UID STORE " + uids + " +FLAGS.SILENT (\\Deleted)", L.t("Delete", "削除"));
        if (has("UIDPLUS")) {
            command("UID EXPUNGE " + uids, L.t("Delete", "削除"));
        }
    }

    private void mailboxCommand(String prefix, String mailbox, String what) throws IOException {
        String t = nextTag();
        c.write(t + " " + prefix);
        argument(mailbox);
        c.writeLine("");
        finish(t, what, new ArrayList<List<Object>>());
    }

    /**
     * For notifications: unread messages in the inbox with a UID of at least since.
     *
     * @return newest first; call uidValidity() and uidNext() afterwards
     */
    public List<Message> unreadSince(long validity, long since) throws IOException {
        select("INBOX", 0);
        if (validity != uidValidity || since <= 0 || since >= uidNext) {
            return new ArrayList<Message>(); // nothing new, or only take a new baseline
        }
        List<Long> uids = searchUids("UID " + since + ":* UNSEEN");
        StringBuilder wanted = new StringBuilder();
        for (Long uid : uids) {
            if (uid.longValue() >= since) { // "n:*" always includes the last message
                wanted.append(wanted.length() > 0 ? "," : "").append(uid);
            }
        }
        if (wanted.length() == 0) {
            return new ArrayList<Message>();
        }
        return messages(command("UID FETCH " + wanted + LIST_ITEMS, L.t("Listing messages", "一覧の取得")));
    }

    public long uidNext() {
        return uidNext;
    }

    private List<Long> searchUids(String criteria) throws IOException {
        List<Long> uids = new ArrayList<Long>();
        for (List<Object> r : command("UID SEARCH " + criteria, L.t("Search", "検索"))) {
            if (r.size() > 1 && "SEARCH".equalsIgnoreCase(str(r.get(1)))) {
                for (int i = 2; i < r.size(); i++) {
                    long uid = number(r.get(i));
                    if (uid > 0) {
                        uids.add(Long.valueOf(uid));
                    }
                }
            }
        }
        return uids;
    }

    /** Stores an outgoing message (ASCII, CRLF line ends) as already read. */
    public void append(String folder, String message) throws IOException {
        byte[] data = message.getBytes("UTF-8");
        append(folder, new ByteArrayInputStream(data), data.length);
    }

    public void append(String folder, File message) throws IOException {
        InputStream in = new FileInputStream(message);
        try {
            append(folder, in, message.length());
        } finally {
            in.close();
        }
    }

    private void append(String folder, InputStream data, long length) throws IOException {
        String t = nextTag();
        c.write(t + " APPEND ");
        argument(folder);
        c.writeLine(" (\\Seen) {" + length + "}");
        String r = c.readLine();
        while (r.startsWith("* ")) {
            r = c.readLine();
        }
        if (!r.startsWith("+")) {
            throw new IOException(L.t("Saving failed: ", "保存に失敗: ") + r);
        }
        c.write(data);
        c.writeLine("");
        finish(t, L.t("Saving", "保存"), new ArrayList<List<Object>>());
    }

    private static final class Part {
        String section;
        String type;
        String charset;
        String encoding;
        long size;
    }

    public Message read(long uid) throws IOException {
        return read("INBOX", 0, uid);
    }

    public Message read(String folder, long validity, long uid) throws IOException {
        return read(folder, validity, uid, false, false);
    }

    /**
     * @param wantHtml also keep the HTML source in Message.html
     * @param full raise the download limit for long messages
     */
    public Message read(String folder, long validity, long uid, boolean wantHtml, boolean full)
            throws IOException {
        select(folder, validity);
        List<List<Object>> rs = command("UID FETCH " + uid + " (FLAGS BODYSTRUCTURE BODY.PEEK[HEADER.FIELDS "
                + "(SUBJECT FROM TO CC DATE REPLY-TO MESSAGE-ID REFERENCES)])", L.t("Fetching message", "メールの取得"));
        Message m = new Message();
        m.uid = uid;
        List<?> structure = null;
        for (List<Object> r : rs) {
            List<?> items = fetchItems(r);
            if (items == null || !(value(items, "BODYSTRUCTURE") instanceof List<?>)) {
                continue;
            }
            structure = (List<?>) value(items, "BODYSTRUCTURE");
            Object flags = value(items, "FLAGS");
            m.flagged = flags != null && flags.toString().toLowerCase(Locale.US).indexOf("\\flagged") >= 0;
            Map<String, byte[]> h = Mime.headers(bytes(value(items, "BODY[HEADER")));
            m.subject = Mime.decodeHeader(h.get("subject"));
            m.from = Mime.decodeHeader(h.get("from"));
            m.to = Mime.decodeHeader(h.get("to"));
            m.cc = Mime.decodeHeader(h.get("cc"));
            m.replyTo = Mime.decodeHeader(h.get("reply-to"));
            m.messageId = Mime.decodeHeader(h.get("message-id"));
            m.references = Mime.decodeHeader(h.get("references"));
            m.dateText = Mime.decodeHeader(h.get("date"));
        }
        if (structure == null) {
            throw new IOException(L.t("Message not found (it may have been deleted)", "メールが見つかりません (削除された可能性があります)"));
        }
        List<Part> text = new ArrayList<Part>();
        walk(structure, "", m, text, 0);
        Part best = null;
        for (Part p : text) {
            if (best == null || (best.type.equals("html") && p.type.equals("plain"))) {
                best = p;
            }
        }
        if (best == null) {
            m.body = L.t("(no displayable text)", "(表示できるテキスト本文がありません)");
            return m;
        }
        Part htmlPart = null;
        for (Part p : text) {
            if (p.type.equals("html") && htmlPart == null) {
                htmlPart = p;
            }
        }
        m.hasHtml = htmlPart != null;
        if (wantHtml && htmlPart != null) {
            best = htmlPart;
        }
        int limit = full ? MAX_LITERAL : best.type.equals("html") ? MAX_HTML : MAX_BODY;
        byte[] raw = section(uid, "BODY", best.section, 0, limit);
        if (raw != null) {
            String s = Charsets.decode(Mime.decodeTransfer(raw, best.encoding), best.charset);
            m.truncated = raw.length >= limit && best.size > limit;
            if (best.type.equals("html")) {
                if (wantHtml) {
                    m.html = s;
                }
                s = Mime.htmlToText(s);
            }
            if (m.truncated) {
                s += L.t("\n\n(truncated)", "\n\n(長いため以降を省略しました)");
            }
            m.body = s.replace("\r", "");
        }
        return m;
    }

    private byte[] section(long uid, String item, String section, long offset, int limit) throws IOException {
        List<List<Object>> rs = command("UID FETCH " + uid + " (" + item + "[" + section + "]<" + offset + "."
                + limit + ">)", L.t("Fetching body", "本文の取得"));
        for (List<Object> r : rs) {
            List<?> items = fetchItems(r);
            Object v = items == null ? null : value(items, "BODY[" + section + "]");
            if (v != null) {
                return bytes(v);
            }
        }
        return null;
    }

    /** Streams one attachment to out in chunks, leaving the message's read state alone. */
    public void download(String folder, long validity, long uid, Attachment a, OutputStream out)
            throws IOException {
        select(folder, validity);
        TransferDecoder decoder = new TransferDecoder(a.encoding, out);
        long offset = 0;
        while (true) {
            byte[] chunk = section(uid, "BODY.PEEK", a.section, offset, CHUNK);
            if (chunk == null) {
                throw new IOException(L.t("The attachment could not be fetched", "添付ファイルを取得できません"));
            }
            decoder.write(chunk);
            offset += chunk.length;
            if (chunk.length < CHUNK) {
                break;
            }
        }
        decoder.finish();
    }

    /** The complete header block, for display. */
    public String headers(String folder, long validity, long uid) throws IOException {
        select(folder, validity);
        byte[] raw = section(uid, "BODY.PEEK", "HEADER", 0, 32 * 1024);
        return raw == null ? "" : Charsets.decode(raw, "utf-8").replace("\r", "");
    }

    private static void walk(List<?> s, String section, Message m, List<Part> text, int depth) {
        if (s.isEmpty() || depth > 12) {
            return;
        }
        if (s.get(0) instanceof List<?>) { // multipart
            for (int i = 0; i < s.size() && s.get(i) instanceof List<?>; i++) {
                String sub = section.length() == 0 ? "" + (i + 1) : section + "." + (i + 1);
                walk((List<?>) s.get(i), sub, m, text, depth + 1);
            }
            return;
        }
        if (s.size() < 7) {
            return;
        }
        String type = str(s.get(0)).toLowerCase(Locale.US);
        String sub = str(s.get(1)).toLowerCase(Locale.US);
        int dsp = type.equals("text") ? 9 : type.equals("message") && sub.equals("rfc822") ? 11 : 8;
        String disposition = "";
        String filename = null;
        if (s.size() > dsp && s.get(dsp) instanceof List<?>) {
            List<?> d = (List<?>) s.get(dsp);
            disposition = d.size() > 0 ? str(d.get(0)).toLowerCase(Locale.US) : "";
            if (d.size() > 1) {
                filename = parameter(d.get(1), "filename");
            }
        }
        if (filename == null) {
            filename = parameter(s.get(2), "name");
        }
        if (type.equals("text") && (sub.equals("plain") || sub.equals("html"))
                && !disposition.equals("attachment")) {
            Part p = new Part();
            p.section = section.length() == 0 ? "1" : section;
            p.type = sub;
            p.charset = parameter(s.get(2), "charset");
            p.encoding = str(s.get(5));
            p.size = number(s.get(6));
            text.add(p);
        } else {
            Attachment att = new Attachment();
            att.section = section.length() == 0 ? "1" : section;
            att.type = type + "/" + sub;
            att.encoding = str(s.get(5));
            att.size = number(s.get(6));
            if (att.encoding.equalsIgnoreCase("base64")) {
                att.size = att.size * 57 / 78; // 76 characters + CRLF carry 57 bytes
            }
            att.name = filename != null ? filename : att.type.replace('/', '.');
            m.attachments.add(att);
        }
    }

    /** Handles plain, RFC 2047, and RFC 2231 (charset and continuation) parameters. */
    static String parameter(Object list, String name) {
        if (!(list instanceof List<?>)) {
            return null;
        }
        List<?> l = (List<?>) list;
        Object plain = null;
        Object extended = null;
        String[] parts = new String[20];
        boolean[] encoded = new boolean[20];
        for (int i = 0; i + 1 < l.size(); i += 2) {
            String k = str(l.get(i)).toLowerCase(Locale.US);
            if (k.equals(name)) {
                plain = l.get(i + 1);
            } else if (k.equals(name + "*")) {
                extended = l.get(i + 1);
            } else if (k.startsWith(name + "*")) {
                String n = k.substring(name.length() + 1);
                boolean enc = n.endsWith("*");
                if (enc) {
                    n = n.substring(0, n.length() - 1);
                }
                int idx = (int) number(n);
                if (idx >= 0 && idx < parts.length) {
                    parts[idx] = latin1(bytes(l.get(i + 1)));
                    encoded[idx] = enc;
                }
            }
        }
        if (extended != null) {
            parts[0] = latin1(bytes(extended));
            encoded[0] = true;
        }
        if (parts[0] != null) {
            String charset = null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int i = 0; i < parts.length && parts[i] != null; i++) {
                String v = parts[i];
                if (i == 0 && encoded[0]) {
                    int a = v.indexOf('\'');
                    int b = v.indexOf('\'', a + 1);
                    if (a >= 0 && b >= 0) {
                        charset = v.substring(0, a);
                        v = v.substring(b + 1);
                    }
                }
                for (int j = 0; j < v.length(); j++) {
                    char ch = v.charAt(j);
                    if (encoded[i] && ch == '%' && j + 2 < v.length()) {
                        int hi = Character.digit(v.charAt(j + 1), 16);
                        int lo = Character.digit(v.charAt(j + 2), 16);
                        if (hi >= 0 && lo >= 0) {
                            out.write(hi * 16 + lo);
                            j += 2;
                            continue;
                        }
                    }
                    out.write(ch);
                }
            }
            return Charsets.decode(out.toByteArray(), charset);
        }
        return plain == null ? null : Mime.decodeHeader(bytes(plain));
    }

    public void logout() {
        try {
            c.writeLine(nextTag() + " LOGOUT");
        } catch (IOException ignored) {
        }
        c.close();
    }

    private static List<?> fetchItems(List<Object> r) {
        if (r.size() >= 4 && "FETCH".equalsIgnoreCase(str(r.get(2))) && r.get(3) instanceof List<?>) {
            return (List<?>) r.get(3);
        }
        return null;
    }

    /** Finds the value following a key; keys may carry a [section] suffix. */
    private static Object value(List<?> items, String key) {
        for (int i = 0; i + 1 < items.size(); i += 2) {
            String k = str(items.get(i)).toUpperCase(Locale.US);
            if (k.equals(key) || (key.startsWith("BODY[") && k.startsWith(key))) {
                return items.get(i + 1);
            }
        }
        return null;
    }

    private static String latin1(byte[] b) {
        char[] c = new char[b.length];
        for (int i = 0; i < b.length; i++) {
            c[i] = (char) (b[i] & 0xff);
        }
        return new String(c);
    }

    static String str(Object o) {
        if (o instanceof byte[]) {
            return Charsets.decode((byte[]) o, "utf-8");
        }
        return o == null ? "" : o.toString();
    }

    /** Strings are held as ISO-8859-1, literals as byte arrays. */
    private static byte[] bytes(Object o) {
        if (o instanceof byte[]) {
            return (byte[]) o;
        }
        return o == null ? new byte[0] : Mime.ascii(o.toString());
    }

    private static long number(Object o) {
        try {
            return Long.parseLong(str(o).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** "17-Jul-1996 02:44:25 -0700" */
    static long internalDate(String s) {
        try {
            String[] p = s.trim().split("[- :]+");
            int sign = s.trim().charAt(s.trim().length() - 5) == '-' ? -1 : 1;
            int zone = Integer.parseInt(s.trim().substring(s.trim().length() - 4));
            int month = "JanFebMarAprMayJunJulAugSepOctNovDec".indexOf(p[1]) / 3;
            GregorianCalendar g = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
            g.clear();
            g.set(Integer.parseInt(p[2]), month, Integer.parseInt(p[0]), Integer.parseInt(p[3]),
                    Integer.parseInt(p[4]), Integer.parseInt(p[5]));
            return g.getTimeInMillis() - sign * (zone / 100 * 60 + zone % 100) * 60000L;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /**
     * Parses one server response into atoms and strings (String), literals
     * (byte[]), lists and NIL (null).
     */
    private final class Reader {
        private byte[] line;
        private int pos;

        Reader(byte[] line) {
            this.line = line;
        }

        List<Object> response() throws IOException {
            List<Object> r = new ArrayList<Object>();
            while (pos < line.length) {
                // Free text after a status word may contain unbalanced quotes.
                if (r.size() == 2 && isStatus(r.get(1))) {
                    r.add(Charsets.decode(rest(), "utf-8"));
                    break;
                }
                if (line[pos] == ' ') {
                    pos++;
                    continue;
                }
                r.add(token(0));
            }
            return r;
        }

        private boolean isStatus(Object o) {
            String s = str(o).toUpperCase(Locale.US);
            return s.equals("OK") || s.equals("NO") || s.equals("BAD") || s.equals("BYE") || s.equals("PREAUTH");
        }

        private byte[] rest() {
            byte[] b = new byte[line.length - pos];
            System.arraycopy(line, pos, b, 0, b.length);
            pos = line.length;
            return b;
        }

        private Object token(int depth) throws IOException {
            if (depth > 40) {
                throw new IOException(L.t("Response nested too deeply", "応答の入れ子が深すぎます"));
            }
            int ch = line[pos];
            if (ch == '(') {
                pos++;
                List<Object> list = new ArrayList<Object>();
                while (pos < line.length) {
                    if (line[pos] == ')') {
                        pos++;
                        break;
                    }
                    if (line[pos] == ' ') {
                        pos++;
                        continue;
                    }
                    list.add(token(depth + 1));
                }
                return list;
            }
            if (ch == '"') {
                StringBuilder sb = new StringBuilder();
                for (pos++; pos < line.length && line[pos] != '"'; pos++) {
                    if (line[pos] == '\\' && pos + 1 < line.length) {
                        pos++;
                    }
                    sb.append((char) (line[pos] & 0xff));
                }
                pos++;
                return sb.toString();
            }
            if (ch == '{') {
                return literal();
            }
            StringBuilder sb = new StringBuilder();
            int bracket = 0;
            while (pos < line.length) {
                char x = (char) (line[pos] & 0xff);
                if (bracket == 0 && (x == ' ' || x == '(' || x == ')')) {
                    break;
                }
                if (x == '[') {
                    bracket++;
                } else if (x == ']') {
                    bracket--;
                }
                sb.append(x);
                pos++;
            }
            if (sb.length() == 0) { // stray ')' must not loop forever
                pos++;
            }
            String s = sb.toString();
            return s.equalsIgnoreCase("NIL") ? null : s;
        }

        private byte[] literal() throws IOException {
            int end = pos + 1;
            long n = 0;
            while (end < line.length && line[end] >= '0' && line[end] <= '9') {
                n = n * 10 + line[end++] - '0';
                if (n > 100000000L) {
                    throw new IOException(L.t("Literal too large", "リテラルが大きすぎます"));
                }
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(n, MAX_LITERAL));
            byte[] buf = new byte[4096];
            long left = n;
            while (left > 0) {
                int got = c.read(buf, (int) Math.min(buf.length, left));
                int keep = Math.min(got, MAX_LITERAL - bos.size());
                bos.write(buf, 0, keep);
                left -= got;
            }
            line = c.readLineBytes();
            pos = 0;
            return bos.toByteArray();
        }
    }
}
