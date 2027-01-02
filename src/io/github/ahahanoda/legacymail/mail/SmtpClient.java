package io.github.ahahanoda.legacymail.mail;

import io.github.ahahanoda.legacymail.net.L;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import io.github.ahahanoda.legacymail.net.Connection;
import io.github.ahahanoda.legacymail.net.Log;
import io.github.ahahanoda.legacymail.net.Trust;

/** SMTP submission over implicit TLS (465) or STARTTLS (587). */
public class SmtpClient {
    private final Connection c;
    private String capabilities = "";

    public SmtpClient(Connection c) {
        this.c = c;
    }

    public void connect(Account a, Trust trust, Log log) throws IOException {
        c.open(a.smtpHost, a.smtpPort, log);
        if (!a.smtpStartTls) {
            c.startTls(a.smtpHost, a.smtpPort, trust, log);
        }
        expect(220, L.t("Connection", "接続"), log);
        ehlo(log);
        if (a.smtpStartTls) {
            send("STARTTLS", 220, "STARTTLS", log);
            c.startTls(a.smtpHost, a.smtpPort, trust, log);
            ehlo(log);
        }
    }

    private void ehlo(Log log) throws IOException {
        capabilities = send("EHLO [127.0.0.1]", 250, "EHLO", log).toUpperCase(Locale.US);
    }

    public void login(String user, String password, Log log) throws IOException {
        if (!c.isSecure()) {
            throw new IOException(L.t("Refusing to log in without encryption", "暗号化されていない接続ではログインしません"));
        }
        boolean plain = capabilities.indexOf("PLAIN") >= 0 || capabilities.indexOf("LOGIN") < 0;
        log.line("C: AUTH " + (plain ? "PLAIN" : "LOGIN") + " ****");
        if (plain) {
            c.writeLine("AUTH PLAIN " + b64("\0" + user + "\0" + password));
        } else {
            send("AUTH LOGIN", 334, L.t("Authentication", "認証"), Log.NONE);
            send(b64(user), 334, L.t("Authentication", "認証"), Log.NONE);
            c.writeLine(b64(password));
        }
        expect(235, L.t("SMTP authentication", "SMTP認証"), log);
        log.line(L.t("SMTP authentication succeeded", "SMTP認証成功"));
    }

    private static String b64(String s) throws IOException {
        return Base64Codec.encode(s.getBytes("UTF-8"));
    }

    private String send(String line, int code, String what, Log log) throws IOException {
        log.line("C: " + line);
        c.writeLine(line);
        return expect(code, what, log);
    }

    private String expect(int code, String what, Log log) throws IOException {
        StringBuilder all = new StringBuilder();
        String line;
        do {
            line = c.readLine();
            log.line("S: " + line);
            all.append(line).append('\n');
            if (all.length() > 16384) {
                throw new IOException(L.t("Response too long", "応答が長すぎます"));
            }
        } while (line.length() > 3 && line.charAt(3) == '-');
        // 251 "will forward" is also success for RCPT.
        if (!line.startsWith("" + code) && !(code == 250 && line.startsWith("251"))) {
            throw new IOException(what + L.t(" failed: ", "に失敗: ") + line);
        }
        return all.toString();
    }

    /** Splits a recipient list on commas, honouring quoted display names. */
    static List<String[]> recipients(String list) throws IOException {
        List<String[]> result = new ArrayList<String[]>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        int angle = 0;
        for (int i = 0; i <= list.length(); i++) {
            char ch = i < list.length() ? list.charAt(i) : ',';
            if (ch == '"') {
                quoted = !quoted;
            } else if (ch == '<') {
                angle++;
            } else if (ch == '>') {
                angle--;
            }
            if (i == list.length() || (!quoted && angle <= 0 && (ch == ',' || ch == ';' || ch == '\u3001'))) {
                String s = cur.toString().trim();
                cur.setLength(0);
                if (s.length() == 0) {
                    continue;
                }
                String name = "";
                String addr = s;
                int lt = s.lastIndexOf('<');
                int gt = s.lastIndexOf('>');
                if (lt >= 0 && gt > lt) {
                    name = s.substring(0, lt).trim().replace("\"", "");
                    addr = s.substring(lt + 1, gt).trim();
                }
                if (!addr.matches("[^\\s<>@,;\"]+@[^\\s<>@,;\"]+")) {
                    throw new IOException(L.t("Invalid recipient: ", "宛先の形式が正しくありません: ") + s);
                }
                result.add(new String[] {name, addr});
            } else {
                cur.append(ch);
            }
        }
        if (result.isEmpty()) {
            throw new IOException(L.t("No recipient", "宛先がありません"));
        }
        return result;
    }

    /** RFC 2047 "B" encoding, split on character boundaries. */
    static String encodeHeader(String s) throws IOException {
        s = s.replace('\r', ' ').replace('\n', ' ');
        boolean ascii = s.indexOf("=?") < 0 && s.length() < 900;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < 0x20 || s.charAt(i) > 0x7e) {
                ascii = false;
            }
        }
        if (ascii) {
            return s;
        }
        StringBuilder out = new StringBuilder();
        int start = 0;
        int bytes = 0;
        for (int i = 0; i < s.length();) {
            int n = Character.charCount(s.codePointAt(i));
            int len = s.substring(i, i + n).getBytes("UTF-8").length;
            if (bytes + len > 42 && i > start) {
                word(out, s.substring(start, i));
                start = i;
                bytes = 0;
            }
            bytes += len;
            i += n;
        }
        word(out, s.substring(start));
        return out.toString();
    }

    private static void word(StringBuilder out, String s) throws IOException {
        if (out.length() > 0) {
            out.append("\r\n ");
        }
        out.append("=?UTF-8?B?").append(b64(s)).append("?=");
    }

    private static void ascii(OutputStream out, String s) throws IOException {
        out.write(s.getBytes("UTF-8"));
    }

    private static void compose(OutputStream out, String from, String fromName, List<String[]> to,
            List<String[]> cc, Outgoing o, Date now) throws IOException {
        StringBuilder m = new StringBuilder();
        SimpleDateFormat f = new SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US);
        m.append("Date: ").append(f.format(now)).append("\r\n");
        m.append("From: ").append(mailbox(clean(fromName), from)).append("\r\n");
        header(m, "To", to);
        header(m, "Cc", cc);
        m.append("Subject: ").append(encodeHeader(o.subject)).append("\r\n");
        m.append("Message-ID: <").append(Long.toHexString(now.getTime())).append('.')
                .append(Long.toHexString(new java.util.Random().nextLong())).append('@')
                .append(from.substring(from.indexOf('@') + 1)).append(">\r\n");
        if (o.inReplyTo != null && o.inReplyTo.length() > 0) {
            m.append("In-Reply-To: ").append(clean(o.inReplyTo)).append("\r\n");
            String refs = (clean(o.references == null ? "" : o.references) + " " + clean(o.inReplyTo)).trim();
            m.append("References: ").append(refs.replaceAll("\\s+", "\r\n ")).append("\r\n");
        }
        m.append("MIME-Version: 1.0\r\n");
        // "=_" cannot occur in base64 data.
        String boundary = "=_lm_" + Long.toHexString(now.getTime()) + Long.toHexString(new java.util.Random().nextInt());
        if (!o.files.isEmpty()) {
            m.append("Content-Type: multipart/mixed;\r\n boundary=\"").append(boundary).append("\"\r\n\r\n");
            m.append("--").append(boundary).append("\r\n");
        }
        m.append("Content-Type: text/plain; charset=UTF-8\r\n");
        m.append("Content-Transfer-Encoding: base64\r\n\r\n");
        String data = b64(o.body.replace("\r\n", "\n").replace("\n", "\r\n"));
        for (int i = 0; i < data.length(); i += 76) {
            m.append(data.substring(i, Math.min(i + 76, data.length()))).append("\r\n");
        }
        ascii(out, m.toString());
        if (o.files.isEmpty()) {
            return;
        }
        byte[] line = new byte[57];
        for (Upload u : o.files) {
            String type = u.type != null && u.type.matches("[\\w.+-]+/[\\w.+-]+") ? u.type
                    : "application/octet-stream";
            String name = clean(u.name);
            ascii(out, "--" + boundary + "\r\nContent-Type: " + type + ";\r\n name=\""
                    + encodeHeader(name).replace("\"", "'") + "\"\r\n"
                    + "Content-Disposition: attachment" + parameter("filename", name)
                    + "\r\nContent-Transfer-Encoding: base64\r\n\r\n");
            InputStream in = new FileInputStream(u.file);
            try {
                while (true) {
                    int n = 0;
                    int got;
                    while (n < line.length && (got = in.read(line, n, line.length - n)) >= 0) {
                        n += got;
                    }
                    if (n == 0) {
                        break;
                    }
                    byte[] piece = line;
                    if (n < line.length) {
                        piece = new byte[n];
                        System.arraycopy(line, 0, piece, 0, n);
                    }
                    ascii(out, Base64Codec.encode(piece) + "\r\n");
                    if (n < line.length) {
                        break;
                    }
                }
            } finally {
                in.close();
            }
        }
        ascii(out, "--" + boundary + "--\r\n");
    }

    /** RFC 2231, split into continuations so that header lines stay short. */
    static String parameter(String key, String value) throws IOException {
        StringBuilder enc = new StringBuilder();
        byte[] b = value.getBytes("UTF-8");
        for (int i = 0; i < b.length; i++) {
            char c = (char) (b[i] & 0xff);
            if (c < 128 && (Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_')) {
                enc.append(c);
            } else {
                enc.append('%').append("0123456789ABCDEF".charAt(c >> 4))
                        .append("0123456789ABCDEF".charAt(c & 15));
            }
        }
        StringBuilder out = new StringBuilder();
        int at = 0;
        int n = 0;
        do {
            int end = Math.min(enc.length(), at + 60);
            if (end < enc.length()) { // do not split a %XX escape
                if (enc.charAt(end - 1) == '%') {
                    end -= 1;
                } else if (enc.charAt(end - 2) == '%') {
                    end -= 2;
                }
            }
            out.append(";\r\n ").append(key).append('*').append(n).append("*=");
            if (n == 0) {
                out.append("UTF-8''");
            }
            out.append(enc.substring(at, end));
            at = end;
            n++;
        } while (at < enc.length());
        return out.toString();
    }

    private static String mailbox(String name, String address) throws IOException {
        if (name.length() == 0) {
            return address;
        }
        String encoded = encodeHeader(name);
        if (encoded.equals(name)) {
            encoded = "\"" + name.replace("\\", "").replace("\"", "") + "\"";
        }
        return encoded + " <" + address + ">";
    }

    private static void header(StringBuilder m, String field, List<String[]> list) throws IOException {
        for (int i = 0; i < list.size(); i++) {
            m.append(i == 0 ? field + ": " : ",\r\n ").append(mailbox(list.get(i)[0], list.get(i)[1]));
        }
        if (!list.isEmpty()) {
            m.append("\r\n");
        }
    }

    private static String clean(String s) {
        return s.replace('\r', ' ').replace('\n', ' ').trim();
    }

    private static List<String[]> optional(String list) throws IOException {
        return list == null || list.trim().length() == 0 ? new ArrayList<String[]>() : recipients(list);
    }

    /** A message ready for transmission: its envelope, with the content in a file or string. */
    public static final class Envelope {
        String from;
        final List<String[]> recipients = new ArrayList<String[]>();
    }

    /** Validates the recipients and writes the message, attachments included, to out. */
    public static Envelope build(Account a, Outgoing o, OutputStream out) throws IOException {
        List<String[]> to = optional(o.to);
        List<String[]> cc = optional(o.cc);
        Envelope e = new Envelope();
        e.recipients.addAll(to);
        e.recipients.addAll(cc);
        e.recipients.addAll(optional(o.bcc)); // envelope only, never written into a header
        if (e.recipients.isEmpty()) {
            throw new IOException(L.t("No recipient", "宛先がありません"));
        }
        e.from = recipients(a.email).get(0)[1];
        compose(out, e.from, a.name, to, cc, o, new Date());
        out.flush();
        return e;
    }

    /**
     * Sends a built message. Its lines never start with '.' (headers and base64
     * only), so no dot stuffing is needed.
     */
    public void send(Envelope e, InputStream message, Log log) throws IOException {
        send("MAIL FROM:<" + e.from + ">", 250, L.t("Sender", "送信元の指定"), log);
        for (String[] r : e.recipients) {
            send("RCPT TO:<" + r[1] + ">", 250, L.t("Recipient", "宛先の指定"), log);
        }
        send("DATA", 354, "DATA", log);
        c.write(message);
        c.writeLine(".");
        expect(250, L.t("Send", "送信"), log);
    }

    /** Convenience for small messages. @return the message as sent. */
    public String send(Account a, Outgoing o, Log log) throws IOException {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        Envelope e = build(a, o, message);
        send(e, new ByteArrayInputStream(message.toByteArray()), log);
        return message.toString("UTF-8");
    }

    /**
     * Pulls the plain addresses out of a decoded header, tolerating display names
     * which, once decoded, may contain commas.
     */
    public static List<String> addresses(String header) {
        List<String> result = new ArrayList<String>();
        String s = header.replaceAll("\"[^\"]*\"", " ");
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("[^\\s<>,;\"():\\[\\]]+@[^\\s<>,;\"():\\[\\]@]+").matcher(s);
        while (m.find()) {
            // A name such as "a@b <c@d>" only contributes the bracketed address.
            int after = m.end();
            while (after < s.length() && s.charAt(after) == ' ') {
                after++;
            }
            if (after < s.length() && s.charAt(after) == '<') {
                continue;
            }
            if (!result.contains(m.group())) {
                result.add(m.group());
            }
        }
        return result;
    }

    public void quit() {
        try {
            c.writeLine("QUIT");
        } catch (IOException ignored) {
        }
        c.close();
    }
}
