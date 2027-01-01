"""Regenerates the public test certificates in test/certs (private keys are discarded)."""
import datetime as dt
from cryptography import x509
from cryptography.x509.oid import NameOID, ExtendedKeyUsageOID as E
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import rsa, ec

def D(y): return dt.datetime(y, 1, 1, tzinfo=dt.timezone.utc)
def name(cn): return x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, cn)])

def make(cn, issuer=None, ca=None, path=None, san=None, nc=None, eku=None, until=2120, kind="ec", out=None):
    key = ec.generate_private_key(ec.SECP256R1()) if kind == "ec" else rsa.generate_private_key(65537, 2048)
    iname, ikey = (issuer[0], issuer[1]) if issuer else (name(cn), key)
    b = (x509.CertificateBuilder().subject_name(name(cn)).issuer_name(iname).public_key(key.public_key())
         .serial_number(x509.random_serial_number()).not_valid_before(D(2000)).not_valid_after(D(until)))
    if ca is not None:
        b = b.add_extension(x509.BasicConstraints(ca=ca, path_length=path), True)
    if san:
        b = b.add_extension(x509.SubjectAlternativeName([x509.DNSName(s) for s in san]), False)
    if nc:
        b = b.add_extension(x509.NameConstraints([x509.DNSName(nc)], None), True)
    if eku:
        b = b.add_extension(x509.ExtendedKeyUsage([eku]), False)
    cert = b.sign(ikey, hashes.SHA256())
    open("test/certs/%s.der" % (out or cn), "wb").write(cert.public_bytes(serialization.Encoding.DER))
    return (name(cn), key)

root = make("root", ca=True, kind="rsa")
inter = make("inter", root, ca=True, path=0)
make("leaf", inter, ca=False, san=["mail.example.com", "*.wild.example.com"])
make("expired", inter, ca=False, san=["mail.example.com"], until=2001)
make("clientonly", inter, ca=False, san=["mail.example.com"], eku=E.CLIENT_AUTH)
notca = make("notca", root, ca=False, san=["x.example.com"])
make("under-notca", notca, ca=False, san=["mail.example.com"])
sub = make("sub", inter, ca=True)
make("too-deep", sub, ca=False, san=["mail.example.com"])
nc = make("constrained", root, ca=True, nc="allowed.test")
make("inside", nc, ca=False, san=["mail.allowed.test"])
make("outside", nc, ca=False, san=["mail.example.com"])
other = make("otherroot", ca=True)
# Same issuer name as "inter" but signed with a key of its own.
make("forged", (name("inter"), other[1]), ca=False, san=["mail.example.com"])
