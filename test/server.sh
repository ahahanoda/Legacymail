#!/bin/bash
# Starts Dovecot and the SMTP test server, then runs ServerTests. For CI (needs sudo).
set -eu
CP="$1"
D=/tmp/mailtest
rm -rf "$D"
mkdir -p "$D/run" "$D/mail"
openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj /CN=localhost \
    -addext subjectAltName=DNS:localhost -keyout "$D/key.pem" -out "$D/cert.pem" 2>/dev/null
cat > "$D/dovecot.conf" <<CONF
base_dir = $D/run
log_path = $D/dovecot.log
protocols = imap
listen = 127.0.0.1, ::1
ssl = required
ssl_cert = <$D/cert.pem
ssl_key = <$D/key.pem
ssl_min_protocol = TLSv1.2
mail_location = maildir:$D/mail/%n
passdb {
  driver = static
  args = password=secret
}
userdb {
  driver = static
  args = uid=$(id -u) gid=$(id -g) home=$D/mail/%n
}
service imap-login {
  inet_listener imap {
    port = 0
  }
  inet_listener imaps {
    port = 10993
    ssl = yes
  }
}
namespace inbox {
  inbox = yes
  separator = /
  mailbox Trash {
    auto = create
    special_use = \Trash
  }
  mailbox Sent {
    auto = create
    special_use = \Sent
  }
  mailbox 仕事 {
    auto = create
  }
}
CONF
chmod 755 "$D" "$D/run"
sudo dovecot -c "$D/dovecot.conf"
python3 test/smtpd.py "$D" > "$D/smtpd.log" 2>&1 &
SMTPD=$!
trap 'kill $SMTPD 2>/dev/null; sudo kill "$(sudo cat $D/run/master.pid)" 2>/dev/null; true' EXIT
sleep 3
if ! "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -cp "$CP" ServerTests "$D"; then
    sudo cat "$D/dovecot.log" | tail -40
    cat "$D/smtpd.log"
    exit 1
fi
