package io.github.ahahanoda.legacymail.mail;

public class Account {
    /** Local identifier; 0 for an account that has not been stored yet. */
    public int id;
    /** Display name used in the From header. */
    public String name = "";
    public String signature = "";
    public boolean skipVerify = false;
    /** Gmail stores sent mail by itself; many other servers do not. */
    public boolean saveSent = false;
    public String email = "";
    public String user = "";
    public String password = "";
    public String imapHost = "imap.gmail.com";
    public int imapPort = 993;
    public String smtpHost = "smtp.gmail.com";
    public int smtpPort = 465;
    public boolean smtpStartTls = false;

    public String login() {
        return user.trim().length() > 0 ? user.trim() : email.trim();
    }

    /** Google shows app passwords in groups of four separated by spaces. */
    public String secret() {
        if (imapHost.endsWith(".gmail.com") && password.trim().matches("[a-z]{4}( [a-z]{4}){3}")) {
            return password.replace(" ", "");
        }
        return password;
    }

    public boolean isComplete() {
        return email.length() > 0 && password.length() > 0 && imapHost.length() > 0 && smtpHost.length() > 0;
    }
}
