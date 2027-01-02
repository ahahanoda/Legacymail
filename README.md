# Legacymail

A small mail client for **Android 1.5 (API 3) and later** that speaks **TLS 1.2**, so it can still reach
Gmail and other current mail servers. English and Japanese. [日本語の説明](README.ja.md)

## Install
Download `legacymail.apk` from **Releases**, or from the latest `build` run in the **Actions** tab
(artifact `legacymail-apk`), and allow installation from unknown sources.

## Set up
- **Gmail**: turn on 2-step verification, create an
  [app password](https://myaccount.google.com/apppasswords) and enter that.
- **Other providers**: choose a preset, or enter any IMAP (SSL) and SMTP (SSL or STARTTLS) server.
  OAuth sign-in is not supported, so providers that require it will not work.
- Set the device's **date and time** correctly, or certificate checks fail.

## Features
- Several accounts, folders, search, move, archive, report spam, bulk actions, mark all read, empty Trash
- Reply, reply all, forward (with attachments), Cc/Bcc, signature, drafts, address completion
- Send attachments (10 MB in total), save received ones to `Legacymail/` on the SD card
- `mailto:` links and "share" from other apps

### Off by default (Settings)
These cost memory, battery or data: HTML view, web images, new mail notification (every 15, 30 or
60 minutes, with optional sound and vibration), large text, 50 messages per page, confirm before sending.

## Privacy and security
- The app connects only to the mail servers you enter. No analytics, ads or third party services.
  If you turn on web images, the senders' image servers are contacted when you open HTML mail.
- HTML mail is shown with JavaScript and file access disabled.
- Certificates are checked against the roots bundled in `assets/certs/`, plus ones you add yourself.
- **Passwords are stored unencrypted** in the app's private storage. Anyone with root access to the device
  can read them. Use an app password, and revoke it if you lose the device.
- Old Android versions no longer get security fixes. Think about which account you use on them.

## Not included
Combined inbox, phone contacts, inline images inside HTML mail, OAuth, push (IMAP IDLE).

## Building
`build.sh` calls the SDK tools directly (aapt, javac, dx, apksigner), as current Gradle plugins do not
support minSdk 3. CI runs protocol tests against Dovecot and a self test on an Android 1.5 emulator.

To publish a release, add the repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` and `KEY_ALIAS`,
then run the `release` workflow from the Actions tab. It creates a **draft** release to review.

## Licenses
Third party notices are in [assets/licenses.txt](assets/licenses.txt), also shown in the app under "About".
