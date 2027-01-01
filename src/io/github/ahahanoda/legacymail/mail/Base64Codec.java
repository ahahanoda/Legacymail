package io.github.ahahanoda.legacymail.mail;

import java.io.ByteArrayOutputStream;

/** android.util.Base64 only exists from API 8. */
public final class Base64Codec {
    private static final String ABC = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

    private Base64Codec() {
    }

    /** Lenient: skips whitespace and junk, accepts truncated input. */
    public static byte[] decode(CharSequence s) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(s.length() * 3 / 4 + 3);
        int acc = 0;
        int bits = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int v;
            if (c >= 'A' && c <= 'Z') {
                v = c - 'A';
            } else if (c >= 'a' && c <= 'z') {
                v = c - 'a' + 26;
            } else if (c >= '0' && c <= '9') {
                v = c - '0' + 52;
            } else if (c == '+') {
                v = 62;
            } else if (c == '/') {
                v = 63;
            } else {
                if (c == '=') {
                    bits = 0;
                    acc = 0;
                }
                continue;
            }
            acc = ((acc << 6) | v) & 0xffffff;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((acc >> bits) & 0xff);
            }
        }
        return out.toByteArray();
    }

    public static String encode(byte[] d) {
        StringBuilder sb = new StringBuilder((d.length + 2) / 3 * 4);
        for (int i = 0; i < d.length; i += 3) {
            int n = d.length - i;
            int v = (d[i] & 0xff) << 16;
            if (n > 1) {
                v |= (d[i + 1] & 0xff) << 8;
            }
            if (n > 2) {
                v |= d[i + 2] & 0xff;
            }
            sb.append(ABC.charAt(v >> 18)).append(ABC.charAt((v >> 12) & 63));
            sb.append(n > 1 ? ABC.charAt((v >> 6) & 63) : '=');
            sb.append(n > 2 ? ABC.charAt(v & 63) : '=');
        }
        return sb.toString();
    }
}
