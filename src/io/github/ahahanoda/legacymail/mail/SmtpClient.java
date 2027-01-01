package io.github.ahahanoda.legacymail.mail;

import java.io.IOException;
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
        expect(220, "接続", log);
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
            throw new IOException("暗号化されていない接続ではログインしません");
        }
        boolean plain = capabilities.indexOf("PLAIN") >= 0 || capabilities.indexOf("LOGIN") < 0;
        log.line("C: AUTH " + (plain ? "PLAIN" : "LOGIN") + " ****");
        if (plain) {
            c.writeLine("AUTH PLAIN " + b64("\0" + user + "\0" + password));
        } else {
            send("AUTH LOGIN", 334, "認証", Log.NONE);
            send(b64(user), 334, "認証", Log.NONE);
            c.writeLine(b64(password));
        }
        expect(235, "SMTP認証", log);
        log.line("SMTP認証成功");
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
                throw new IOException("応答が長すぎます");
            }
        } while (line.length() > 3 && line.charAt(3) == '-');
        // 251 "will forward" is also success for RCPT.
        if (!line.startsWith("" + code) && !(code == 250 && line.startsWith("251"))) {
            throw new IOException(what + "に失敗: " + line);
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
                    throw new IOException("宛先の形式が正しくありません: " + s);
                }
                result.add(new String[] {name, addr});
            } else {
                cur.append(ch);
            }
        }
        if (result.isEmpty()) {
            throw new IOException("宛先がありません");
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

    static String compose(String from, List<String[]> to, String subject, String body, String inReplyTo,
            String references, Date now) throws IOException {
        StringBuilder m = new StringBuilder();
        SimpleDateFormat f = new SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US);
        m.append("Date: ").append(f.format(now)).append("\r\n");
        m.append("From: ").append(from).append("\r\n");
        m.append("To: ");
        for (int i = 0; i < to.size(); i++) {
            if (i > 0) {
                m.append(",\r\n ");
            }
            String name = to.get(i)[0];
            if (name.length() > 0) {
                String enc = encodeHeader(name);
                m.append(enc.equals(name) ? "\"" + name.replace("\\", "") + "\"" : enc);
                m.append(" <").append(to.get(i)[1]).append('>');
            } else {
                m.append(to.get(i)[1]);
            }
        }
        m.append("\r\n");
        m.append("Subject: ").append(encodeHeader(subject)).append("\r\n");
        m.append("Message-ID: <").append(Long.toHexString(now.getTime())).append('.')
                .append(Long.toHexString(new java.util.Random().nextLong())).append('@')
                .append(from.substring(from.indexOf('@') + 1)).append(">\r\n");
        if (inReplyTo != null && inReplyTo.length() > 0) {
            m.append("In-Reply-To: ").append(clean(inReplyTo)).append("\r\n");
            String refs = (clean(references == null ? "" : references) + " " + clean(inReplyTo)).trim();
            m.append("References: ").append(refs.replaceAll("\\s+", "\r\n ")).append("\r\n");
        }
        m.append("MIME-Version: 1.0\r\n");
        m.append("Content-Type: text/plain; charset=UTF-8\r\n");
        m.append("Content-Transfer-Encoding: base64\r\n\r\n");
        String data = b64(body.replace("\r\n", "\n").replace("\n", "\r\n"));
        for (int i = 0; i < data.length(); i += 76) {
            m.append(data.substring(i, Math.min(i + 76, data.length()))).append("\r\n");
        }
        return m.toString();
    }

    private static String clean(String s) {
        return s.replace('\r', ' ').replace('\n', ' ').trim();
    }

    public void send(Account a, String toList, String subject, String body, String inReplyTo,
            String references, Log log) throws IOException {
        List<String[]> to = recipients(toList);
        String from = recipients(a.email).get(0)[1];
        // The message is base64 and has no line starting with '.', so no dot stuffing is needed.
        String message = compose(from, to, subject, body, inReplyTo, references, new Date());
        send("MAIL FROM:<" + from + ">", 250, "送信元の指定", log);
        for (String[] r : to) {
            send("RCPT TO:<" + r[1] + ">", 250, "宛先の指定", log);
        }
        send("DATA", 354, "DATA", log);
        c.write(message);
        c.writeLine(".");
        expect(250, "送信", log);
    }

    public void quit() {
        try {
            c.writeLine("QUIT");
        } catch (IOException ignored) {
        }
        c.close();
    }
}
