package io.github.ahahanoda.legacymail.mail;

/** Description of an attached part; its content is fetched only on request. */
public class Attachment {
    public String name;
    public String type;
    public String section;
    public String encoding;
    /** Approximate decoded size in bytes. */
    public long size;

    public static String readable(long size) {
        return size >= 1048576 ? (size * 10 / 1048576) / 10.0 + " MB" : (size + 1023) / 1024 + " KB";
    }

    public String toString() {
        return name + " (" + readable(size) + ")";
    }
}
