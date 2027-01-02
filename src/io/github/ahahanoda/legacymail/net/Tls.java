package io.github.ahahanoda.legacymail.net;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.cert.CertificateException;
import java.util.HashMap;
import java.util.Vector;

import org.bouncycastle.tls.AlertDescription;
import org.bouncycastle.tls.CertificateRequest;
import org.bouncycastle.tls.CipherSuite;
import org.bouncycastle.tls.DefaultTlsClient;
import org.bouncycastle.tls.NameType;
import org.bouncycastle.tls.NamedGroup;
import org.bouncycastle.tls.ProtocolVersion;
import org.bouncycastle.tls.ServerName;
import org.bouncycastle.tls.TlsAuthentication;
import org.bouncycastle.tls.TlsClientProtocol;
import org.bouncycastle.tls.TlsCredentials;
import org.bouncycastle.tls.TlsFatalAlert;
import org.bouncycastle.tls.TlsNoCloseNotifyException;
import org.bouncycastle.tls.TlsServerCertificate;
import org.bouncycastle.tls.TlsSession;
import org.bouncycastle.tls.TlsUtils;
import org.bouncycastle.tls.crypto.TlsCertificate;
import org.bouncycastle.tls.crypto.impl.bc.BcTlsCrypto;

/** TLS 1.2 client (with SNI) on top of the Bouncy Castle lightweight API. */
public final class Tls {
    /* ChaCha20 first: no AES hardware on the target devices. RSA first: much
       cheaper to verify than ECDSA on an interpreter without JIT. */
    private static final int[] SUITES = {
        CipherSuite.TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256,
        CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256,
        CipherSuite.TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256,
        CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256,
        CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384,
        CipherSuite.TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384,
    };

    private static final class Cached {
        TlsSession session;
        Trust trust;
    }

    private static final HashMap<String, Cached> SESSIONS = new HashMap<String, Cached>();
    private static BcTlsCrypto crypto;

    private final TlsClientProtocol protocol;

    private Tls(TlsClientProtocol protocol) {
        this.protocol = protocol;
    }

    private static synchronized BcTlsCrypto crypto() {
        if (crypto == null) {
            crypto = new BcTlsCrypto(new UrandomSecureRandom());
        }
        return crypto;
    }

    public static synchronized void forgetSessions() {
        SESSIONS.clear();
    }

    private static synchronized TlsSession cached(String key, Trust trust) {
        Cached c = SESSIONS.get(key);
        return c != null && c.trust == trust && c.session.isResumable() ? c.session : null;
    }

    private static synchronized void remember(String key, Trust trust, TlsSession session) {
        Cached c = new Cached();
        c.session = session;
        c.trust = trust;
        SESSIONS.put(key, c);
    }

    public static Tls handshake(InputStream in, OutputStream out, final String host, int port,
            final Trust trust, final Log log) throws IOException {
        final String key = host + ":" + port;
        final String[] certError = new String[1];
        final TlsSession old = cached(key, trust);
        TlsClientProtocol protocol = new TlsClientProtocol(in, out);
        DefaultTlsClient client = new DefaultTlsClient(crypto()) {
            protected ProtocolVersion[] getSupportedVersions() {
                return ProtocolVersion.TLSv12.only();
            }

            protected int[] getSupportedCipherSuites() {
                return TlsUtils.getSupportedCipherSuites(getCrypto(), SUITES);
            }

            protected Vector getSupportedGroups(Vector namedGroupRoles) {
                Vector v = new Vector();
                v.addElement(Integer.valueOf(NamedGroup.x25519));
                v.addElement(Integer.valueOf(NamedGroup.secp256r1));
                v.addElement(Integer.valueOf(NamedGroup.secp384r1));
                return v;
            }

            protected Vector getSNIServerNames() {
                if (Trust.isIpLiteral(host)) {
                    return null;
                }
                Vector v = new Vector();
                try {
                    v.addElement(new ServerName(NameType.host_name, host.getBytes("US-ASCII")));
                } catch (java.io.UnsupportedEncodingException e) {
                    throw new IllegalStateException(e.getMessage());
                }
                return v;
            }

            public TlsSession getSessionToResume() {
                return old;
            }

            public void notifySelectedCipherSuite(int suite) {
                super.notifySelectedCipherSuite(suite);
                log.line(L.t("Cipher suite: 0x", "暗号スイート: 0x") + Integer.toHexString(suite));
            }

            public void notifyHandshakeComplete() throws IOException {
                super.notifyHandshakeComplete();
                TlsSession s = context.getSession();
                if (s != null) {
                    remember(key, trust, s);
                }
            }

            public TlsAuthentication getAuthentication() {
                return new TlsAuthentication() {
                    public void notifyServerCertificate(TlsServerCertificate server) throws IOException {
                        TlsCertificate[] list = server.getCertificate().getCertificateList();
                        byte[][] der = new byte[list.length][];
                        for (int i = 0; i < list.length; i++) {
                            der[i] = list[i].getEncoded();
                        }
                        try {
                            trust.verify(der, host, log);
                        } catch (CertificateException e) {
                            certError[0] = e.getMessage();
                            throw new TlsFatalAlert(AlertDescription.bad_certificate);
                        }
                    }

                    public TlsCredentials getClientCredentials(CertificateRequest request) {
                        return null;
                    }
                };
            }
        };
        long start = System.currentTimeMillis();
        log.line(L.t("TLS 1.2 handshake (SNI: ", "TLS 1.2 ハンドシェイク開始 (SNI: ") + host + ")");
        try {
            protocol.connect(client);
        } catch (IOException e) {
            synchronized (Tls.class) {
                SESSIONS.remove(key);
            }
            if (certError[0] != null) {
                throw new IOException(L.t("Certificate error: ", "証明書エラー: ") + certError[0]);
            }
            throw new IOException(L.t("TLS handshake failed: ", "TLSハンドシェイク失敗: ") + e.getMessage());
        }
        log.line(L.t("TLS handshake done (", "TLSハンドシェイク成功 (") + (System.currentTimeMillis() - start) + " ms)");
        return new Tls(protocol);
    }

    public InputStream getInputStream() {
        // Many servers drop the TCP connection without close_notify. IMAP and SMTP
        // delimit their own messages, so treat that as a normal end of stream.
        return new FilterInputStream(protocol.getInputStream()) {
            public int read() throws IOException {
                try {
                    return super.read();
                } catch (TlsNoCloseNotifyException e) {
                    return -1;
                }
            }

            public int read(byte[] b, int off, int len) throws IOException {
                try {
                    return super.read(b, off, len);
                } catch (TlsNoCloseNotifyException e) {
                    return -1;
                }
            }
        };
    }

    public OutputStream getOutputStream() {
        return protocol.getOutputStream();
    }

    public void close() throws IOException {
        protocol.close();
    }
}
