import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.List;

import io.github.ahahanoda.legacymail.mail.Account;
import io.github.ahahanoda.legacymail.mail.Folder;
import io.github.ahahanoda.legacymail.mail.ImapClient;
import io.github.ahahanoda.legacymail.mail.Message;
import io.github.ahahanoda.legacymail.mail.Outgoing;
import io.github.ahahanoda.legacymail.mail.SmtpClient;
import io.github.ahahanoda.legacymail.mail.Upload;
import io.github.ahahanoda.legacymail.net.Connection;
import io.github.ahahanoda.legacymail.net.Log;
import io.github.ahahanoda.legacymail.net.Trust;

/** End to end against a real Dovecot and an SMTP server, see test/server.sh. */
public class ServerTests {
    static Account account = new Account();
    static Trust trust = new Trust(false);

    static ImapClient imap() throws Exception {
        ImapClient c = new ImapClient(new Connection());
        c.connect(account, trust, Log.NONE);
        c.login(account.login(), account.secret(), Log.NONE);
        return c;
    }

    static void check(String name, Object expected, Object actual) {
        HostTests.check(name, expected, actual);
    }

    static String subjects(List<Message> list) {
        StringBuilder sb = new StringBuilder();
        for (Message m : list) {
            sb.append('[').append(m.subject).append(m.seen ? "" : " unread").append(m.flagged ? " star" : "")
                    .append(']');
        }
        return sb.toString();
    }

    static String mail(String subject, String body) {
        return "From: Taro <taro@example.com>\r\nTo: me@example.com\r\nSubject: " + subject
                + "\r\nContent-Type: text/plain; charset=UTF-8\r\nContent-Transfer-Encoding: base64\r\n\r\n"
                + java.util.Base64.getEncoder().encodeToString(utf8(body)) + "\r\n";
    }

    static byte[] utf8(String s) {
        try {
            return s.getBytes("UTF-8");
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        InputStream cert = new FileInputStream(new File(dir, "cert.pem"));
        trust.add(cert);
        cert.close();
        account.email = "me@example.com";
        account.name = "\u7ba1\u7406\u8005";
        account.password = "secret";
        account.imapHost = account.smtpHost = "localhost";
        account.imapPort = 10993;

        ImapClient c = imap();
        List<Folder> folders = c.folders();
        Folder trash = Folder.find(folders, Folder.TRASH);
        Folder sent = Folder.find(folders, Folder.SENT);
        check("trash folder", "Trash", trash == null ? "" : trash.name);
        check("sent folder", "Sent", sent == null ? "" : sent.name);
        Folder work = null;
        for (Folder f : folders) {
            if (f.title.equals("\u4ed5\u4e8b")) {
                work = f;
            }
        }
        check("japanese folder name", true, work != null);
        check("empty folder", 0, c.list("INBOX", 20).size());

        c.append("INBOX", mail("first", "apple"));
        c.append("INBOX", mail("=?UTF-8?B?5Lya6K2w?=", "\u660e\u65e5\u306e\u4f1a\u8b70\u3067\u3059"));
        c.append("INBOX", "From: a@example.com\r\nSubject: third\r\nMIME-Version: 1.0\r\n"
                + "Content-Type: multipart/mixed; boundary=b\r\n\r\n--b\r\nContent-Type: text/html\r\n\r\n"
                + "<p>hello <b>html</b></p>\r\n--b\r\nContent-Type: application/pdf\r\n"
                + "Content-Disposition: attachment; filename=\"a.pdf\"\r\nContent-Transfer-Encoding: base64\r\n\r\n"
                + "JVBERi0=\r\n--b--\r\n");
        List<Message> list = c.list("INBOX", 20);
        check("list", "[third][\u4f1a\u8b70][first]", subjects(list));
        long validity = c.uidValidity();
        check("uid validity is read", true, validity > 0);
        check("uid next is read", true, c.uidNext() > list.get(0).uid);
        check("page", "[third][\u4f1a\u8b70]", subjects(c.list("INBOX", 2)));

        Message m = c.read("INBOX", validity, list.get(0).uid);
        check("html body", "hello html", m.body);
        check("attachment", "[a.pdf (1 KB)]", m.attachments.toString());
        check("japanese body", "\u660e\u65e5\u306e\u4f1a\u8b70\u3067\u3059",
                c.read("INBOX", validity, list.get(1).uid).body);

        check("search japanese", "[\u4f1a\u8b70]", subjects(c.search("INBOX", "\u4f1a\u8b70", 20)));
        check("search ascii", "[first]", subjects(c.search("INBOX", "apple", 20)));
        check("search nothing", "", subjects(c.search("INBOX", "zzzz", 20)));

        c.setFlag("INBOX", validity, list.get(2).uid, "\\Seen", false);
        c.setFlag("INBOX", validity, list.get(2).uid, "\\Flagged", true);
        check("flags", "[third][\u4f1a\u8b70][first unread star]", subjects(c.list("INBOX", 20)));

        boolean refused = false;
        try {
            c.delete("INBOX", validity + 1, list.get(2).uid);
        } catch (java.io.IOException e) {
            refused = true;
        }
        check("stale list refused", true, refused);

        // Another client's pending deletion must survive our own delete.
        c.setFlag("INBOX", validity, list.get(1).uid, "\\Deleted", true);
        c.delete("INBOX", validity, list.get(2).uid);
        check("deleted hidden", "[third]", subjects(c.list("INBOX", 20)));
        c.setFlag("INBOX", validity, list.get(1).uid, "\\Deleted", false);
        check("others not expunged", "[third][\u4f1a\u8b70]", subjects(c.list("INBOX", 20)));
        List<Message> binned = c.list("Trash", 20);
        check("in trash", "[first unread star]", subjects(binned));
        c.delete("Trash", c.uidValidity(), binned.get(0).uid);
        check("trash emptied", "", subjects(c.list("Trash", 20)));

        for (int mode = 0; mode < 2; mode++) {
            account.smtpStartTls = mode == 1;
            account.smtpPort = mode == 1 ? 10587 : 10465;
            Outgoing o = new Outgoing();
            o.to = "to@example.com";
            o.cc = "cc@example.com";
            o.bcc = "hidden@example.com";
            o.subject = "\u9001\u4fe1\u30c6\u30b9\u30c8 " + mode;
            o.body = ".\n\u672c\u6587";
            SmtpClient s = new SmtpClient(new Connection());
            s.connect(account, trust, Log.NONE);
            s.login(account.login(), account.secret(), Log.NONE);
            String message = s.send(account, o, Log.NONE);
            s.quit();
            String got = new String(Files.readAllBytes(new File(dir, "received-" + account.smtpPort).toPath()),
                    "UTF-8");
            check("envelope " + account.smtpPort, true,
                    got.startsWith("to@example.com,cc@example.com,hidden@example.com\n"));
            check("bcc not in headers " + account.smtpPort, false, got.substring(got.indexOf('\n')).contains("hidden"));
            c.append(sent.name, message);
        }
        List<Message> out = c.list(sent.name, 20);
        check("sent copies", "[\u9001\u4fe1\u30c6\u30b9\u30c8 1][\u9001\u4fe1\u30c6\u30b9\u30c8 0]", subjects(out));
        check("sent body", ".\n\u672c\u6587", c.read(sent.name, c.uidValidity(), out.get(0).uid).body);

        // ---- HTML on request only
        c.append("INBOX", "Subject: page\r\nContent-Type: text/html; charset=UTF-8\r\n\r\n<h1>Big</h1>\r\n");
        List<Message> inbox = c.list("INBOX", 20);
        validity = c.uidValidity();
        long page = inbox.get(0).uid;
        check("no html unless asked", true, c.read("INBOX", validity, page).html == null);
        Message html = c.read("INBOX", validity, page, true, false);
        check("html source", true, html.html != null && html.html.contains("<h1>Big</h1>") && html.hasHtml);

        // ---- attachments: larger than several download chunks, Japanese name
        byte[] binary = new byte[200000];
        new java.util.Random(1).nextBytes(binary);
        File source = new File(dir, "source.bin");
        Files.write(source.toPath(), binary);
        String longName = "\u5831\u544a\u66f8 \u6700\u7d42\u7248 2027\u5e741\u6708\u306e\u307e\u3068\u3081.bin";
        Outgoing files = new Outgoing();
        files.to = "to@example.com";
        files.subject = "files";
        files.body = "see attached";
        files.files.add(new Upload(source, longName, "application/octet-stream"));
        files.files.add(new Upload(source, "plain.bin", "application/octet-stream"));
        File built = new File(dir, "built.eml");
        java.io.OutputStream out2 = new java.io.FileOutputStream(built);
        SmtpClient.Envelope envelope = SmtpClient.build(account, files, out2);
        out2.close();
        account.smtpStartTls = false;
        account.smtpPort = 10465;
        SmtpClient s2 = new SmtpClient(new Connection());
        s2.connect(account, trust, Log.NONE);
        s2.login(account.login(), account.secret(), Log.NONE);
        InputStream in2 = new FileInputStream(built);
        s2.send(envelope, in2, Log.NONE);
        in2.close();
        s2.quit();
        c.append("INBOX", built);
        inbox = c.list("INBOX", 20);
        long withFiles = inbox.get(0).uid;
        c.setFlag("INBOX", validity, withFiles, "\\Seen", false);
        Message got = c.read("INBOX", validity, withFiles);
        check("body with attachments", "see attached", got.body.trim());
        check("attachment count", 2, got.attachments.size());
        check("attachment japanese name", longName, got.attachments.get(0).name);
        for (int i = 0; i < 2; i++) {
            java.io.ByteArrayOutputStream downloaded = new java.io.ByteArrayOutputStream();
            c.download("INBOX", validity, withFiles, got.attachments.get(i), downloaded);
            check("attachment " + i + " round trip", true,
                    java.util.Arrays.equals(binary, downloaded.toByteArray()));
        }
        check("headers", true, c.headers("INBOX", validity, withFiles).contains("Subject: files"));

        // ---- new mail, bulk changes, moving, emptying the trash
        c.unreadSince(0, 0);
        long baseline = c.uidNext();
        check("nothing new", "", subjects(c.unreadSince(validity, baseline)));
        c.append("INBOX", mail("arrived", "x"));
        inbox = c.list("INBOX", 20);
        long arrived = inbox.get(0).uid;
        c.setFlag("INBOX", validity, arrived, "\\Seen", false);
        check("new mail", "[arrived unread]", subjects(c.unreadSince(validity, baseline)));
        check("new validity only sets a baseline", "", subjects(c.unreadSince(validity + 1, baseline)));

        long[] two = {arrived, page};
        c.setFlags("INBOX", validity, two, "\\Flagged", true);
        check("bulk star", "[arrived unread star]", subjects(c.list("INBOX", 1)));
        c.move("INBOX", validity, two, work.name);
        check("moved", 2, c.list(work.name, 20).size());
        check("moved away", false, subjects(c.list("INBOX", 20)).contains("arrived"));
        c.markAllRead(work.name);
        check("all read", false, subjects(c.list(work.name, 20)).contains("unread"));
        long[] left = new long[2];
        List<Message> there = c.list(work.name, 20);
        left[0] = there.get(0).uid;
        left[1] = there.get(1).uid;
        c.delete(work.name, c.uidValidity(), left);
        check("bulk delete goes to trash", 2, c.list("Trash", 20).size());
        c.emptyTrash();
        check("empty trash", 0, c.list("Trash", 20).size());
        c.logout();

        System.out.println("FAILURES: " + HostTests.failures);
        System.exit(HostTests.failures == 0 ? 0 : 1);
    }
}
