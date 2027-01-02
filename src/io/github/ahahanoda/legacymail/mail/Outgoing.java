package io.github.ahahanoda.legacymail.mail;

/** A message being written. */
public class Outgoing {
    public final java.util.List<Upload> files = new java.util.ArrayList<Upload>();
    public String to = "";
    public String cc = "";
    public String bcc = "";
    public String subject = "";
    public String body = "";
    public String inReplyTo = "";
    public String references = "";
}
