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
    /** The HTML source, only if it was asked for and the message has any. */
    public String html;
    public boolean hasHtml;
    /** The body was cut at the download limit. */
    public boolean truncated;
    public final List<Attachment> attachments = new ArrayList<Attachment>();
}
