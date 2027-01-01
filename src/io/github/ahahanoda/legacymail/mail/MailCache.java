package io.github.ahahanoda.legacymail.mail;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** The last message list of a folder, so that it can be shown at once. */
public final class MailCache {
    private static final int VERSION = 1;

    public long uidValidity;
    public final List<Message> messages = new ArrayList<Message>();

    public void write(OutputStream stream) throws IOException {
        DataOutputStream out = new DataOutputStream(stream);
        out.writeInt(VERSION);
        out.writeLong(uidValidity);
        int n = Math.min(messages.size(), 100);
        out.writeInt(n);
        for (int i = 0; i < n; i++) {
            Message m = messages.get(i);
            out.writeLong(m.uid);
            out.writeBoolean(m.seen);
            out.writeBoolean(m.flagged);
            out.writeLong(m.date);
            out.writeUTF(cut(m.subject));
            out.writeUTF(cut(m.from));
            out.writeUTF(cut(m.to));
        }
        out.flush();
    }

    private static String cut(String s) {
        return s.length() > 500 ? s.substring(0, 500) : s;
    }

    public static MailCache read(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(stream);
        MailCache c = new MailCache();
        if (in.readInt() != VERSION) {
            throw new IOException("cache version");
        }
        c.uidValidity = in.readLong();
        int n = in.readInt();
        for (int i = 0; i < n && i < 100; i++) {
            Message m = new Message();
            m.uid = in.readLong();
            m.seen = in.readBoolean();
            m.flagged = in.readBoolean();
            m.date = in.readLong();
            m.subject = in.readUTF();
            m.from = in.readUTF();
            m.to = in.readUTF();
            c.messages.add(m);
        }
        return c;
    }
}
