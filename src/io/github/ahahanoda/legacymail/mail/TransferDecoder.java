package io.github.ahahanoda.legacymail.mail;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Locale;

/** Decodes a Content-Transfer-Encoding piece by piece, for attachments larger than the heap. */
public final class TransferDecoder {
    private final String encoding;
    private final OutputStream out;
    private final StringBuilder carry = new StringBuilder();

    public TransferDecoder(String encoding, OutputStream out) {
        this.encoding = encoding == null ? "" : encoding.trim().toLowerCase(Locale.US);
        this.out = out;
    }

    public void write(byte[] data) throws IOException {
        boolean base64 = encoding.equals("base64");
        if (!base64 && !encoding.equals("quoted-printable")) {
            out.write(data);
            return;
        }
        for (int i = 0; i < data.length; i++) {
            char c = (char) (data[i] & 0xff);
            if (!base64 || (c != '\r' && c != '\n' && c != ' ' && c != '\t')) {
                carry.append(c);
            }
        }
        // Keep an incomplete base64 quantum, or an incomplete QP line, for later.
        int usable = base64 ? carry.length() / 4 * 4 : carry.lastIndexOf("\n") + 1;
        if (!base64 && usable == 0 && carry.length() > 8192) {
            int escape = carry.lastIndexOf("=");
            usable = escape >= carry.length() - 2 ? escape : carry.length();
        }
        flush(usable);
    }

    public void finish() throws IOException {
        flush(carry.length());
        out.flush();
    }

    private void flush(int length) throws IOException {
        if (length <= 0) {
            return;
        }
        String piece = carry.substring(0, length);
        carry.delete(0, length);
        out.write(encoding.equals("base64") ? Base64Codec.decode(piece)
                : Mime.quotedPrintable(Mime.ascii(piece), false));
    }
}
