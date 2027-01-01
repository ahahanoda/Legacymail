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
        c.logout();

        System.out.println("FAILURES: " + HostTests.failures);
        System.exit(HostTests.failures == 0 ? 0 : 1);
    }
}
