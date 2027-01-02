package io.github.ahahanoda.legacymail.mail;

import java.io.ByteArrayOutputStream;
import java.io.UnsupportedEncodingException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class Mime {
    private Mime() {
    }

    public static byte[] ascii(String s) {
        try {
            return s.getBytes("ISO-8859-1");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e.getMessage());
        }
    }

    public static byte[] decodeTransfer(byte[] data, String encoding) {
        String e = encoding == null ? "" : encoding.trim().toLowerCase(Locale.US);
        if (e.equals("base64")) {
            StringBuilder sb = new StringBuilder(data.length);
            for (int i = 0; i < data.length; i++) {
                sb.append((char) (data[i] & 0xff));
            }
            return Base64Codec.decode(sb);
        }
        if (e.equals("quoted-printable")) {
            return quotedPrintable(data, false);
        }
        return data;
    }

    public static byte[] quotedPrintable(byte[] d, boolean header) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(d.length);
        for (int i = 0; i < d.length; i++) {
            int c = d[i];
            if (c == '=') {
                if (i + 2 < d.length && hex(d[i + 1]) >= 0 && hex(d[i + 2]) >= 0) {
                    out.write(hex(d[i + 1]) * 16 + hex(d[i + 2]));
                    i += 2;
                    continue;
                }
                if (i + 1 < d.length && d[i + 1] == '\n') {
                    i++;
                    continue;
                }
                if (i + 2 < d.length && d[i + 1] == '\r' && d[i + 2] == '\n') {
                    i += 2;
                    continue;
                }
                if (i + 1 >= d.length) {
                    break;
                }
            }
            out.write(header && c == '_' ? ' ' : c);
        }
        return out.toByteArray();
    }

    private static int hex(int c) {
        return Character.digit((char) c, 16);
    }

    /** Parses a header block into lower case names and unfolded raw values. */
    public static Map<String, byte[]> headers(byte[] block) {
        Map<String, byte[]> map = new LinkedHashMap<String, byte[]>();
        String s;
        try {
            s = new String(block, "ISO-8859-1"); // 1:1 byte mapping
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e.getMessage());
        }
        String[] lines = s.split("\r?\n");
        String name = null;
        StringBuilder value = new StringBuilder();
        for (int i = 0; i <= lines.length; i++) {
            String line = i < lines.length ? lines[i] : "";
            if (line.length() > 0 && (line.charAt(0) == ' ' || line.charAt(0) == '\t')) {
                value.append(line);
                continue;
            }
            if (name != null && !map.containsKey(name)) {
                map.put(name, ascii(value.toString().trim()));
            }
            int colon = line.indexOf(':');
            name = colon > 0 ? line.substring(0, colon).trim().toLowerCase(Locale.US) : null;
            value.setLength(0);
            if (colon > 0) {
                value.append(line.substring(colon + 1));
            }
        }
        return map;
    }

    /** Decodes RFC 2047 encoded words, and raw 8 bit or JIS header text. */
    public static String decodeHeader(byte[] raw) {
        if (raw == null) {
            return "";
        }
        String s;
        try {
            s = new String(raw, "ISO-8859-1");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e.getMessage());
        }
        StringBuilder out = new StringBuilder();
        ByteArrayOutputStream pending = new ByteArrayOutputStream();
        String pendingCharset = null;
        int pos = 0;
        while (pos < s.length()) {
            int start = s.indexOf("=?", pos);
            if (start < 0) {
                break;
            }
            int q1 = s.indexOf('?', start + 2);
            int q2 = q1 < 0 ? -1 : s.indexOf('?', q1 + 1);
            int end = q2 < 0 ? -1 : s.indexOf("?=", q2 + 1);
            if (end < 0 || q2 != q1 + 2) {
                break;
            }
            String gap = s.substring(pos, start);
            String cs = s.substring(start + 2, q1);
            boolean adjacent = pendingCharset != null && gap.trim().length() == 0;
            if (pendingCharset != null && (!adjacent || !pendingCharset.equalsIgnoreCase(cs))) {
                out.append(Charsets.decode(pending.toByteArray(), pendingCharset));
                pending.reset();
            }
            if (!adjacent) {
                out.append(Charsets.decode(ascii(gap), null));
            }
            String text = s.substring(q2 + 1, end);
            char enc = Character.toUpperCase(s.charAt(q1 + 1));
            byte[] bytes = enc == 'B' ? Base64Codec.decode(text) : quotedPrintable(ascii(text), true);
            // Joining bytes first repairs characters split across encoded words.
            pending.write(bytes, 0, bytes.length);
            pendingCharset = cs;
            pos = end + 2;
        }
        if (pendingCharset != null) {
            out.append(Charsets.decode(pending.toByteArray(), pendingCharset));
        }
        out.append(Charsets.decode(ascii(s.substring(pos)), null));
        return out.toString();
    }

    /**
     * Prepares a message's HTML for a WebView with scripts disabled: drops
     * embedded content, forms and anything that loads or redirects by itself.
     * Remote images are blocked separately, by the WebView.
     */
    public static String sanitizeHtml(String h) {
        StringBuilder out = new StringBuilder(h.length());
        int n = h.length();
        for (int i = 0; i < n; i++) {
            char c = h.charAt(i);
            if (c != '<') {
                out.append(c);
                continue;
            }
            if (h.startsWith("<!--", i)) {
                int e = h.indexOf("-->", i + 4);
                i = e < 0 ? n : e + 2;
                continue;
            }
            int p = i + 1;
            boolean closing = p < n && h.charAt(p) == '/';
            if (closing) {
                p++;
            }
            int q = p;
            while (q < n && Character.isLetterOrDigit(h.charAt(q))) {
                q++;
            }
            String tag = h.substring(p, q).toLowerCase(Locale.US);
            int end = tagEnd(h, q);
            if (tag.equals("script") || tag.equals("iframe") || tag.equals("object") || tag.equals("applet")) {
                if (!closing) {
                    int k = end;
                    while (k < n && !h.regionMatches(true, k, "</" + tag, 0, tag.length() + 2)) {
                        k++;
                    }
                    end = k < n ? tagEnd(h, k + 2) : n;
                }
                i = end;
            } else if (tag.equals("meta") || tag.equals("link") || tag.equals("base") || tag.equals("form")
                    || tag.equals("input") || tag.equals("frame") || tag.equals("frameset") || tag.equals("embed")) {
                i = end;
            } else {
                out.append(c);
            }
        }
        return out.toString().replaceAll("(?i)@import", "");
    }

    /** Index of the '>' closing a tag, skipping quoted attribute values. */
    private static int tagEnd(String h, int from) {
        char quote = 0;
        for (int i = from; i < h.length(); i++) {
            char c = h.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if ((c == '"' || c == '\'') && h.charAt(i - 1) == '=') {
                quote = c;
            } else if (c == '>') {
                return i;
            }
        }
        return h.length();
    }

    public static String htmlToText(String h) {
        StringBuilder out = new StringBuilder(h.length() / 2);
        int n = h.length();
        boolean space = false;
        for (int i = 0; i < n; i++) {
            char c = h.charAt(i);
            if (c == '<') {
                if (h.startsWith("<!--", i)) {
                    int e = h.indexOf("-->", i + 4);
                    i = e < 0 ? n : e + 2;
                    continue;
                }
                int e = h.indexOf('>', i + 1);
                if (e < 0) {
                    break;
                }
                int p = i + 1;
                boolean closing = p < e && h.charAt(p) == '/';
                if (closing) {
                    p++;
                }
                int q = p;
                while (q < e && Character.isLetterOrDigit(h.charAt(q))) {
                    q++;
                }
                String tag = h.substring(p, q).toLowerCase(Locale.US);
                i = e;
                if (!closing && (tag.equals("script") || tag.equals("style") || tag.equals("title"))) {
                    int k = e + 1;
                    while (k < n && !h.regionMatches(true, k, "</" + tag, 0, tag.length() + 2)) {
                        k = h.indexOf('<', k + 1);
                        if (k < 0) {
                            k = n;
                        }
                    }
                    int k2 = h.indexOf('>', k);
                    i = k2 < 0 ? n : k2;
                } else if (tag.equals("br") || tag.equals("p") || tag.equals("div") || tag.equals("tr")
                        || tag.equals("li") || tag.equals("table") || tag.equals("blockquote")
                        || (tag.length() == 2 && tag.charAt(0) == 'h')) {
                    newline(out, tag.equals("br"));
                    space = false;
                } else if (tag.equals("td") || tag.equals("th")) {
                    space = true;
                }
                continue;
            }
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                space = true;
                continue;
            }
            if (space && out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
                out.append(' ');
            }
            space = false;
            if (c == '&') {
                int e = h.indexOf(';', i + 1);
                if (e > i && e - i <= 10) {
                    String r = entity(h.substring(i + 1, e));
                    if (r != null) {
                        out.append(r);
                        i = e;
                        continue;
                    }
                }
            }
            out.append(c);
        }
        return out.toString().trim();
    }

    private static void newline(StringBuilder out, boolean force) {
        int n = out.length();
        if (n == 0) {
            return;
        }
        if (out.charAt(n - 1) != '\n' || (force && (n < 2 || out.charAt(n - 2) != '\n'))) {
            out.append('\n');
        }
    }

    private static String entity(String e) {
        if (e.equals("amp")) {
            return "&";
        } else if (e.equals("lt")) {
            return "<";
        } else if (e.equals("gt")) {
            return ">";
        } else if (e.equals("quot")) {
            return "\"";
        } else if (e.equals("apos")) {
            return "'";
        } else if (e.equals("nbsp")) {
            return " ";
        } else if (e.equals("copy")) {
            return "\u00a9";
        } else if (e.equals("yen")) {
            return "\u00a5";
        }
        if (e.length() > 1 && e.charAt(0) == '#') {
            try {
                int v = e.charAt(1) == 'x' || e.charAt(1) == 'X' ? Integer.parseInt(e.substring(2), 16)
                        : Integer.parseInt(e.substring(1));
                if (v > 0 && v <= 0x10ffff) {
                    return new String(Character.toChars(v));
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }
}
