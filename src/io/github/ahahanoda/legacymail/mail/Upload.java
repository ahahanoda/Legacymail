package io.github.ahahanoda.legacymail.mail;

import java.io.File;

/** A local file to be sent along with a message. */
public class Upload {
    public final File file;
    public final String name;
    public final String type;

    public Upload(File file, String name, String type) {
        this.file = file;
        this.name = name;
        this.type = type;
    }

    public String toString() {
        return name + " (" + Attachment.readable(file.length()) + ")";
    }
}
