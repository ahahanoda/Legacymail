package io.github.ahahanoda.legacymail.mail;

import java.io.ByteArrayOutputStream;
import java.io.UnsupportedEncodingException;
import java.util.Locale;

public final class Charsets {
    private Charsets() {
    }

    public static String decode(byte[] b, String charset) {
        String cs = charset == null ? "" : charset.trim().toLowerCase(Locale.US);
        int star = cs.indexOf('*'); // RFC 2231 language suffix
        if (star >= 0) {
            cs = cs.substring(0, star);
        }
        if (cs.startsWith("iso-2022-jp") || cs.startsWith("cp5022") || (hasJisEscape(b)
                && (cs.length() == 0 || cs.equals("us-ascii")))) {
            return decodeJis(b);
        }
        if (cs.equals("shift_jis") || cs.equals("shift-jis") || cs.equals("x-sjis") || cs.equals("sjis")
                || cs.equals("windows-31j") || cs.equals("cp932") || cs.equals("ms_kanji")) {
            return first(b, "windows-31j", "Shift_JIS");
        }
        if (cs.equals("gb2312")) {
            return first(b, "GBK", "GB2312");
        }
        if (cs.length() == 0 || cs.equals("us-ascii")) {
            return first(b, "UTF-8", "ISO-8859-1");
        }
        return first(b, cs, "UTF-8");
    }

    private static String first(byte[] b, String a, String z) {
        try {
            return new String(b, a);
        } catch (Exception e) {
            try {
                return new String(b, z);
            } catch (UnsupportedEncodingException e2) {
                return new String(b);
            }
        }
    }

    static boolean hasJisEscape(byte[] b) {
        for (int i = 0; i + 1 < b.length; i++) {
            if (b[i] == 0x1b && (b[i + 1] == '$' || b[i + 1] == '(')) {
                return true;
            }
        }
        return false;
    }

    /**
     * ISO-2022-JP is converted to Shift_JIS here rather than relying on the
     * platform having that charset. It also covers half width katakana and the
     * vendor characters (circled digits etc.) seen in real Japanese mail.
     */
    static String decodeJis(byte[] b) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length);
        int mode = 0; // 0 ASCII, 1 JIS X 0208, 2 half width kana
        boolean shiftOut = false;
        for (int i = 0; i < b.length; i++) {
            int c = b[i] & 0xff;
            if (c == 0x1b && i + 2 < b.length) {
                int x = b[i + 1];
                int y = b[i + 2];
                if (x == '$' && (y == '@' || y == 'B')) {
                    mode = 1;
                } else if (x == '(' && y == 'I') {
                    mode = 2;
                } else if (x == '(') {
                    mode = 0;
                } else if (x == '$' && y == '(' && i + 3 < b.length) {
                    mode = 1;
                    i++;
                }
                i += 2;
            } else if (c == 0x0e) {
                shiftOut = true;
            } else if (c == 0x0f) {
                shiftOut = false;
            } else if (c < 0x21 || c == 0x7f) {
                out.write(c);
            } else if (c >= 0x80) {
                out.write('?');
            } else if (shiftOut || mode == 2) {
                out.write(c | 0x80);
            } else if (mode == 1 && i + 1 < b.length) {
                int j2 = b[++i] & 0x7f;
                int s1 = ((c - 0x21) >> 1) + 0x81;
                if (s1 > 0x9f) {
                    s1 += 0x40;
                }
                int s2;
                if ((c & 1) != 0) {
                    s2 = j2 + 0x1f;
                    if (s2 >= 0x7f) {
                        s2++;
                    }
                } else {
                    s2 = j2 + 0x7e;
                }
                out.write(s1);
                out.write(s2);
            } else {
                out.write(c);
            }
        }
        return first(out.toByteArray(), "windows-31j", "Shift_JIS");
    }
}
