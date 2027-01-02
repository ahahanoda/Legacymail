package io.github.ahahanoda.legacymail.mail;

import io.github.ahahanoda.legacymail.net.L;
import java.util.List;
import java.util.Locale;

/** A mailbox on the server. */
public class Folder {
    public static final String SENT = "sent";
    public static final String TRASH = "trash";
    public static final String DRAFTS = "drafts";
    public static final String JUNK = "junk";
    public static final String ARCHIVE = "archive";

    /** As the server spells it; used in commands. */
    public final String name;
    /** Decoded, for the user. */
    public final String title;
    public String special;
    private final String attributes;
    private final String leaf;

    Folder(String name, String delimiter, String attributes) {
        this.name = name;
        this.attributes = attributes;
        String decoded = decodeName(name);
        int cut = delimiter.length() == 0 ? -1 : decoded.lastIndexOf(delimiter);
        leaf = decoded.substring(cut + 1);
        title = name.equalsIgnoreCase("INBOX") ? L.t("Inbox", "受信トレイ") : decoded;
    }

    public static Folder find(List<Folder> list, String special) {
        for (Folder f : list) {
            if (special.equals(f.special)) {
                return f;
            }
        }
        return null;
    }

    /** RFC 6154 attributes first; well known names for servers without them. */
    static void resolveSpecial(List<Folder> list) {
        String[][] known = {
            {SENT, "\\sent", "Sent", "Sent Messages", "Sent Items", "送信済み", "送信済みメール"},
            {TRASH, "\\trash", "Trash", "Deleted Messages", "Deleted Items", "ゴミ箱", "ごみ箱"},
            {DRAFTS, "\\drafts", "Drafts", "Draft", "下書き"},
            {JUNK, "\\junk", "Junk", "Spam", "Bulk Mail", "迷惑メール"},
            {ARCHIVE, "\\archive", "Archive", "アーカイブ"},
        };
        for (String[] k : known) {
            Folder found = null;
            for (Folder f : list) {
                if (found == null && f.attributes.indexOf(k[1]) >= 0) {
                    found = f;
                }
            }
            for (int i = 2; found == null && i < k.length; i++) {
                for (Folder f : list) {
                    if (found == null && f.special == null
                            && f.leaf.toLowerCase(Locale.US).equals(k[i].toLowerCase(Locale.US))) {
                        found = f;
                    }
                }
            }
            if (found == null && k[0].equals(ARCHIVE)) {
                for (Folder f : list) {
                    if (f.attributes.indexOf("\\all") >= 0) {
                        found = f;
                    }
                }
            }
            if (found != null) {
                found.special = k[0];
            }
        }
    }

    /** IMAP's modified UTF-7 (RFC 3501 5.1.3). */
    public static String decodeName(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int end = c == '&' ? s.indexOf('-', i + 1) : -1;
            if (end < 0) {
                out.append(c);
                continue;
            }
            if (end == i + 1) {
                out.append('&');
            } else {
                byte[] b = Base64Codec.decode(s.substring(i + 1, end).replace(',', '/'));
                for (int j = 0; j + 1 < b.length; j += 2) {
                    out.append((char) (((b[j] & 0xff) << 8) | (b[j + 1] & 0xff)));
                }
            }
            i = end;
        }
        return out.toString();
    }
}
