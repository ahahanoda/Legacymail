import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.List;

import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.Base64Codec;
import io.github.ahahanoda.legacymail.mail.Charsets;
import io.github.ahahanoda.legacymail.mail.Folder;
import io.github.ahahanoda.legacymail.mail.MailCache;
import io.github.ahahanoda.legacymail.mail.Outgoing;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.Message;
import io.github.ahahanoda.legacymail.mail.Mime;
import io.github.ahahanoda.legacymail.mail.SmtpClient;
import io.github.ahahanoda.legacymail.net.Connection;
import io.github.ahahanoda.legacymail.net.Log;
import io.github.ahahanoda.legacymail.net.Tls;
import io.github.ahahanoda.legacymail.net.Trust;

/** "offline" runs the protocol tests; "online" does real handshakes. */
public class HostTests {
    static int failures;

    static void check(String name, Object expected, Object actual) {
        boolean ok = expected.equals(actual);
        if (!ok) {
            failures++;
        }
        System.out.println((ok ? "PASS " : "FAIL ") + name + (ok ? "" : ": expected " + expected + " got " + actual));
    }

    static byte[] b(String s) {
        return Mime.ascii(s);
    }

    static void sanitizer() {
        String[][] cases = {
            {"a<script>alert(1)</script>b", "ab"},
            {"a<SCRIPT type=x>x</ScRiPt >b", "ab"},
            {"a<script>never closed", "a"},
            {"a<iframe src=\"http://x\">in</iframe>b", "ab"},
            {"<meta http-equiv=refresh content=\"0;url=http://x\">ok", "ok"},
            {"<form action=\"x>y\"><input value=1>t</form>", "t"},
            {"a<!-- <b> -->c", "ac"},
            {"<p class=\"q\">1 < 2</p>", "<p class=\"q\">1 < 2</p>"},
        };
        for (String[] c : cases) {
            check("sanitize " + c[0], c[1], io.github.ahahanoda.legacymail.mail.Mime.sanitizeHtml(c[0]));
        }
    }

    public static void main(String[] args) throws Exception {
        sanitizer();
        if (args[0].equals("offline")) {
            offline();
        } else {
            online();
        }
        System.out.println("FAILURES: " + failures);
        System.exit(failures == 0 ? 0 : 1);
    }

    static void offline() throws Exception {
        for (int n = 0; n < 50; n++) {
            byte[] d = new byte[n];
            new java.util.Random(n).nextBytes(d);
            String e = java.util.Base64.getEncoder().encodeToString(d);
            check("base64 " + n, e + java.util.Arrays.toString(d),
                    Base64Codec.encode(d) + java.util.Arrays.toString(Base64Codec.decode(e)));
        }
        String ja = "\u65e5\u672c\u8a9e\u306e\u30c6\u30b9\u30c8\u3001\u6f22\u5b57ABC \uff71\uff72\u2460\u301c";
        for (int i = 0; i < 2; i++) {
            String s = i == 0 ? "\u65e5\u672c\u8a9e\u306e\u30c6\u30b9\u30c8\u3001\u6f22\u5b57ABC" : ja.substring(0, 5);
            check("iso-2022-jp " + i, s, Charsets.decode(s.getBytes("ISO-2022-JP"), "ISO-2022-JP"));
        }
        check("iso-2022-jp kana and circled", "\uff71\u2460",
                Charsets.decode(new byte[] {27, '(', 'I', '1', 27, '$', 'B', 0x2d, 0x21, 27, '(', 'B'}, "iso-2022-jp"));
        check("adjacent words, split character", "\u65e5",
                Mime.decodeHeader(b("=?UTF-8?Q?=E6=97?= =?UTF-8?Q?=A5?=")));
        check("mixed header", "Re: a b <x@y>", Mime.decodeHeader(b("Re: =?us-ascii?Q?a_b?= <x@y>")));
        check("qp", "a=b cd", new String(Mime.quotedPrintable(b("a=3Db c=\r\nd"), false), "UTF-8"));
        check("html", "Hi & bye\nx < y",
                Mime.htmlToText("<html><head><style>p{}</style></head><body><p>Hi &amp;\n bye</p><!-- c -->"
                        + "<div>x &lt; y</div><script>a<b</script></body></html>"));
        imap();
        smtp();
        misc();
        chains();
    }

    static byte[] der(String name) throws Exception {
        return java.nio.file.Files.readAllBytes(new File("test/certs/" + name + ".der").toPath());
    }

    static void chain(boolean accept, String host, String... names) throws Exception {
        Trust t = new Trust(false);
        t.add(new ByteArrayInputStream(der("root")));
        byte[][] c = new byte[names.length][];
        for (int i = 0; i < names.length; i++) {
            c[i] = der(names[i]);
        }
        boolean ok = true;
        try {
            t.verify(c, host, Log.NONE);
        } catch (java.security.cert.CertificateException e) {
            ok = false;
        }
        check((accept ? "accept " : "reject ") + java.util.Arrays.toString(names) + " for " + host, accept, ok);
    }

    static void chains() throws Exception {
        chain(true, "mail.example.com", "leaf", "inter");
        chain(true, "a.wild.example.com", "leaf", "inter");
        chain(false, "a.b.wild.example.com", "leaf", "inter");
        chain(false, "evil.example.com", "leaf", "inter");
        chain(false, "mail.example.com", "leaf");
        chain(false, "mail.example.com", "expired", "inter");
        chain(false, "mail.example.com", "clientonly", "inter");
        chain(false, "mail.example.com", "under-notca", "notca");
        chain(false, "mail.example.com", "too-deep", "sub", "inter");
        chain(true, "mail.allowed.test", "inside", "constrained");
        chain(false, "mail.example.com", "outside", "constrained");
        chain(false, "mail.example.com", "forged", "inter");
        chain(false, "mail.example.com", "forged", "otherroot");
    }

    static void imap() throws Exception {
        String header = "Subject: =?ISO-2022-JP?B?GyRCRnxLXBsoQg==?=\r\nFrom: A <a@example.com>\r\n\r\n";
        String body = "SGVsbG8=\r\n";
        String script = "* 2 EXISTS\r\na1 OK [READ-WRITE] done\r\n"
                + "* 2 FETCH (UID 7 FLAGS (\\Seen) BODYSTRUCTURE ((\"TEXT\" \"PLAIN\" (\"CHARSET\" \"UTF-8\") NIL NIL "
                + "\"BASE64\" 10 1 NIL NIL NIL)(\"APPLICATION\" \"PDF\" (\"NAME\" \"x.pdf\") NIL NIL \"BASE64\" 78000 NIL "
                + "(\"ATTACHMENT\" (\"FILENAME*\" \"UTF-8''%E6%97%A5.pdf\")) NIL) \"MIXED\") BODY[HEADER.FIELDS (SUBJECT FROM)] {"
                + header.length() + "}\r\n" + header + ")\r\na2 OK it's \"done\r\n"
                + "* 2 FETCH (BODY[1]<0> {" + body.length() + "}\r\n" + body + " UID 7)\r\na3 OK\r\n";
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        Message m = new ImapClient(new Connection(new ByteArrayInputStream(b(script)), sent)).read(7);
        check("imap subject", "\u65e5\u672c", m.subject);
        check("imap body", "Hello", m.body);
        check("imap attachment", "[\u65e5.pdf (56 KB)]", m.attachments.toString());

        script = "* 1 EXISTS\r\na1 OK\r\n* 1 FETCH (UID 3 FLAGS () INTERNALDATE \"01-Jan-2027 12:00:00 +0900\" "
                + "BODY[HEADER.FIELDS (SUBJECT FROM DATE)] \"\")\r\na2 OK\r\n";
        List<Message> list = new ImapClient(new Connection(new ByteArrayInputStream(b(script)), sent)).list(20);
        check("imap date", 1798772400000L, list.get(0).date);
        check("imap unseen", false, list.get(0).seen);
        new ImapClient(new Connection()).logout();
        new SmtpClient(new Connection()).quit();
        check("logout without connection", true, true);
    }

    static Outgoing out(String to, String subject, String body) {
        Outgoing o = new Outgoing();
        o.to = to;
        o.subject = subject;
        o.body = body;
        return o;
    }

    static void misc() throws Exception {
        check("addresses", "[a@x.jp, b@y.jp, c@z.jp]",
                SmtpClient.addresses("\u5c71\u7530, \u592a\u90ce <a@x.jp>, \"q@no.jp\" <b@y.jp>, c@z.jp").toString());
        check("modified utf-7", "\u65e5\u672c\u8a9e & x", Folder.decodeName("&ZeVnLIqe- &- x"));
        MailCache c = new MailCache();
        c.uidValidity = 9;
        Message m = new Message();
        m.uid = 5;
        m.flagged = true;
        m.subject = "\u4ef6\u540d";
        c.messages.add(m);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        c.write(bos);
        MailCache d = MailCache.read(new ByteArrayInputStream(bos.toByteArray()));
        check("cache", "9 5 true \u4ef6\u540d", d.uidValidity + " " + d.messages.get(0).uid + " "
                + d.messages.get(0).flagged + " " + d.messages.get(0).subject);
    }

    static void smtp() throws Exception {
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        String script = "250 ok\r\n250 ok\r\n354 go\r\n250 ok\r\n";
        Account a = new Account();
        a.email = "me@example.com";
        SmtpClient s = new SmtpClient(new Connection(new ByteArrayInputStream(b(script)), sent));
        s.send(a, out("\"Doe, J\" <j@example.com>", "\u65e5\u672c\r\nBcc: evil@example.com", "hi"), Log.NONE);
        String out = sent.toString("UTF-8");
        check("smtp envelope", true, out.startsWith("MAIL FROM:<me@example.com>\r\nRCPT TO:<j@example.com>\r\nDATA\r\n"));
        check("no header injection", false, out.contains("\r\nBcc:"));
        check("smtp terminator", true, out.endsWith("aGk=\r\n.\r\n"));
        boolean refused = false;
        try {
            s.send(a, out("a@b.com>\r\nRCPT TO:<x@y.com", "s", "b"), Log.NONE);
        } catch (java.io.IOException e) {
            refused = true;
        }
        check("bad recipient refused", true, refused);
        refused = false;
        try {
            s.login("u", "p", Log.NONE);
        } catch (java.io.IOException e) {
            refused = true;
        }
        check("no password without TLS", true, refused);
    }

    static Trust trust(boolean skip) throws Exception {
        Trust t = new Trust(skip);
        for (File f : new File("assets/certs").listFiles()) {
            InputStream in = new FileInputStream(f);
            t.add(in);
            in.close();
        }
        return t;
    }

    static final Log OUT = new Log() {
        public void line(String s) {
            System.out.println("    " + s);
        }
    };

    static String attempt(String host, int port, Trust t) {
        String r = once(host, port, t);
        return r.equals("error") || r.equals("unreachable") ? once(host, port, t) : r; // retry
    }

    static String once(String host, int port, Trust t) {
        Connection c = new Connection();
        try {
            try {
                c.open(host, port, OUT);
            } catch (java.io.IOException e) {
                System.out.println("    " + e.getMessage());
                return "unreachable";
            }
            c.startTls(host, port, t, OUT);
            return "ok";
        } catch (Exception e) {
            System.out.println("    " + e.getMessage());
            return e.getMessage().startsWith("Certificate error") ? "certificate rejected" : "error";
        } finally {
            c.close();
        }
    }

    /** Third party test sites may be down; that says nothing about this code. */
    static void site(String name, String expected, String host) throws Exception {
        String r = attempt(host, 443, trust(false));
        if (r.equals("unreachable")) {
            System.out.println("SKIP " + name + " (unreachable)");
        } else {
            check(name, expected, r);
        }
    }

    static void online() throws Exception {
        Trust t = trust(false);
        String[][] good = {{"imap.gmail.com", "993"}, {"imap.gmail.com", "993"}, {"smtp.gmail.com", "465"},
            {"imap.mail.yahoo.co.jp", "993"}, {"smtp.mail.yahoo.co.jp", "465"}, {"imap.mail.yahoo.com", "993"}};
        for (String[] g : good) {
            check("connect " + g[0], "ok", attempt(g[0], Integer.parseInt(g[1]), t));
        }
        site("connect ISRG X1", "ok", "valid.x1.test-certs.letsencrypt.org");
        site("connect ISRG X2", "ok", "valid.x2.test-certs.letsencrypt.org");
        Account a = new Account();
        a.smtpPort = 587;
        a.smtpStartTls = true;
        SmtpClient s = new SmtpClient(new Connection());
        s.connect(a, t, OUT);
        s.quit();
        check("starttls 587", true, true);
        for (String h : new String[] {"expired", "wrong.host", "self-signed", "untrusted-root"}) {
            site("reject " + h, "certificate rejected", h + ".badssl.com");
        }
        Tls.forgetSessions();
        check("reject without roots", "certificate rejected", attempt("imap.gmail.com", 993, new Trust(false)));
        String r = attempt("self-signed.badssl.com", 443, trust(true));
        if (!r.equals("unreachable")) {
            check("skip verification", "ok", r);
        }
    }
}
