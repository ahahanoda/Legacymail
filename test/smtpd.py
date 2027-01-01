"""SMTP test server: implicit TLS on 10465 and STARTTLS on 10587."""
import signal
import ssl
import sys

from aiosmtpd.controller import Controller
from aiosmtpd.smtp import AuthResult

DIR = sys.argv[1]
context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
context.load_cert_chain(DIR + "/cert.pem", DIR + "/key.pem")


class Handler:
    async def handle_DATA(self, server, session, envelope):
        with open("%s/received-%d" % (DIR, server.port), "wb") as f:
            f.write(",".join(envelope.rcpt_tos).encode() + b"\n" + envelope.original_content)
        return "250 OK"


def authenticate(server, session, envelope, mechanism, data):
    return AuthResult(success=data.login == b"me@example.com" and data.password == b"secret")


def start(port, controller_args, smtp_args):
    class Server(Controller):
        def factory(self):
            smtp = super().factory()
            smtp.port = port
            return smtp

    Server(Handler(), hostname="localhost", port=port, authenticator=authenticate,
           auth_required=True, **controller_args, **smtp_args).start()


start(10465, {"ssl_context": context}, {"auth_require_tls": False})
start(10587, {}, {"tls_context": context, "require_starttls": True})
signal.pause()
