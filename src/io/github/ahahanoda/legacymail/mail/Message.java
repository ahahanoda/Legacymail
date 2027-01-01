package io.github.ahahanoda.legacymail.mail;

import java.util.ArrayList;
import java.util.List;

public class Message {
    public long uid;
    public boolean seen;
    public boolean flagged;
    public long date;
    public String subject = "";
    public String from = "";
    public String to = "";
    public String cc = "";
    public String replyTo = "";
    public String messageId = "";
    public String references = "";
    public String dateText = "";
    public String body = "";
    /** "name (size)" of each attachment; their content is never downloaded. */
    public final List<String> attachments = new ArrayList<String>();
}
