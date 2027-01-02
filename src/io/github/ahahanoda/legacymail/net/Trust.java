package io.github.ahahanoda.legacymail.net;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.cert.CertificateException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.bouncycastle.asn1.ASN1Encoding;
import org.bouncycastle.asn1.ASN1ObjectIdentifier;
import org.bouncycastle.asn1.ASN1OctetString;
import org.bouncycastle.asn1.ASN1Primitive;
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers;
import org.bouncycastle.asn1.x500.RDN;
import org.bouncycastle.asn1.x500.style.BCStyle;
import org.bouncycastle.asn1.x509.BasicConstraints;
import org.bouncycastle.asn1.x509.Certificate;
import org.bouncycastle.asn1.x509.ExtendedKeyUsage;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.Extensions;
import org.bouncycastle.asn1.x509.GeneralName;
import org.bouncycastle.asn1.x509.GeneralNames;
import org.bouncycastle.asn1.x509.GeneralSubtree;
import org.bouncycastle.asn1.x509.KeyPurposeId;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.asn1.x509.NameConstraints;
import org.bouncycastle.asn1.x509.PKIXNameConstraintValidator;
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers;
import org.bouncycastle.crypto.Digest;
import org.bouncycastle.crypto.Signer;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.digests.SHA384Digest;
import org.bouncycastle.crypto.digests.SHA512Digest;
import org.bouncycastle.crypto.signers.DSADigestSigner;
import org.bouncycastle.crypto.signers.ECDSASigner;
import org.bouncycastle.crypto.signers.RSADigestSigner;
import org.bouncycastle.crypto.util.PublicKeyFactory;

/**
 * X.509 server certificate verification against the bundled (and user supplied)
 * roots. It works on DER bytes with the bundled crypto library, so that it does
 * not depend on the platform's certificate parser (no ECDSA on Android 1.5).
 */
public final class Trust {
    private static final int MAX_DEPTH = 8;

    private final List<Certificate> anchors = new ArrayList<Certificate>();
    private final boolean skipVerification;

    public Trust(boolean skipVerification) {
        this.skipVerification = skipVerification;
    }

    public boolean isSkipVerification() {
        return skipVerification;
    }

    public int size() {
        return anchors.size();
    }

    /** Adds every certificate of a PEM file, or a single DER certificate. */
    public int add(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[2048];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > 512 * 1024) {
                throw new IOException(L.t("Certificate file is too large", "証明書ファイルが大きすぎます"));
            }
        }
        byte[] data = bos.toByteArray();
        String text = new String(data, "ISO-8859-1");
        int count = 0;
        int at = 0;
        while (true) {
            int begin = text.indexOf("-----BEGIN CERTIFICATE-----", at);
            if (begin < 0) {
                break;
            }
            int end = text.indexOf("-----END CERTIFICATE-----", begin);
            if (end < 0) {
                break;
            }
            addDer(io.github.ahahanoda.legacymail.mail.Base64Codec.decode(text.substring(begin + 27, end)));
            count++;
            at = end + 25;
        }
        if (count == 0) {
            addDer(data);
            count = 1;
        }
        return count;
    }

    private void addDer(byte[] der) throws IOException {
        try {
            anchors.add(parse(der));
        } catch (RuntimeException e) {
            throw new IOException(L.t("Cannot read certificate: ", "証明書を読み込めません: ") + e.getMessage());
        }
    }

    private static Certificate parse(byte[] der) throws IOException {
        return Certificate.getInstance(ASN1Primitive.fromByteArray(der));
    }

    /** @param chain DER certificates as sent by the server, leaf first. */
    public void verify(byte[][] chain, String host, Log log) throws CertificateException {
        if (skipVerification) {
            log.line(L.t("WARNING: certificate verification skipped", "警告: 証明書の検証をスキップしました"));
            return;
        }
        if (chain.length == 0) {
            throw new CertificateException(L.t("The server sent no certificate", "サーバーが証明書を送りませんでした"));
        }
        try {
            List<Certificate> sent = new ArrayList<Certificate>();
            for (int i = 0; i < chain.length && i < 12; i++) {
                sent.add(parse(chain[i]));
                log.line("  cert[" + i + "] " + sent.get(i).getSubject());
            }
            Certificate leaf = sent.get(0);
            Date now = new Date();
            checkDates(leaf, now);
            checkExtensions(leaf);
            checkServerAuth(leaf);
            checkHost(leaf, host);
            if (isAnchor(leaf)) {
                log.line(L.t("  trusted: matches a stored server certificate", "  信頼: 登録済みのサーバー証明書と一致"));
                return;
            }
            List<Certificate> path = new ArrayList<Certificate>();
            path.add(leaf);
            int[] budget = new int[] {64};
            String[] why = new String[] {null};
            if (!build(path, sent, now, budget, why)) {
                throw new CertificateException(why[0] != null ? why[0]
                        : L.t("No trusted root certificate (issuer: ", "信頼できるルート証明書に到達できません (発行者: ") + leaf.getIssuer() + ")");
            }
            log.line(L.t("  trusted: ", "  信頼: ") + path.get(path.size() - 1).getSubject());
        } catch (CertificateException e) {
            throw e;
        } catch (Exception e) {
            throw new CertificateException(L.t("Certificate verification failed: ", "証明書の検証に失敗: ") + e);
        }
    }

    private boolean isAnchor(Certificate c) throws IOException {
        byte[] der = c.getEncoded(ASN1Encoding.DER);
        for (Certificate a : anchors) {
            if (java.util.Arrays.equals(der, a.getEncoded(ASN1Encoding.DER))) {
                return true;
            }
        }
        return false;
    }

    /** Depth first search from the last element of path up to a trusted root. */
    private boolean build(List<Certificate> path, List<Certificate> sent, Date now, int[] budget, String[] why)
            throws IOException {
        Certificate cur = path.get(path.size() - 1);
        for (Certificate anchor : anchors) {
            if (anchor.getSubject().equals(cur.getIssuer()) && signedBy(cur, anchor)) {
                path.add(anchor);
                try {
                    checkNameConstraints(path);
                    return true;
                } catch (CertificateException e) {
                    why[0] = e.getMessage();
                    path.remove(path.size() - 1);
                }
            }
        }
        if (path.size() >= MAX_DEPTH) {
            return false;
        }
        for (int i = 1; i < sent.size(); i++) {
            Certificate ca = sent.get(i);
            if (!ca.getSubject().equals(cur.getIssuer()) || path.contains(ca) || --budget[0] < 0) {
                continue;
            }
            try {
                checkDates(ca, now);
                checkExtensions(ca);
                checkServerAuth(ca);
                checkIsCa(ca, path.size() - 1);
            } catch (CertificateException e) {
                why[0] = e.getMessage();
                continue;
            }
            if (signedBy(cur, ca)) {
                path.add(ca);
                if (build(path, sent, now, budget, why)) {
                    return true;
                }
                path.remove(path.size() - 1);
            }
        }
        return false;
    }

    private static void checkDates(Certificate c, Date now) throws CertificateException {
        if (now.before(c.getStartDate().getDate()) || now.after(c.getEndDate().getDate())) {
            throw new CertificateException(L.t("Certificate expired or not yet valid (check the device date and time): ", "証明書の有効期間外です (端末の日付と時刻も確認してください): ")
                    + c.getSubject());
        }
    }

    private static Extension ext(Certificate c, ASN1ObjectIdentifier oid) {
        Extensions e = c.getTBSCertificate().getExtensions();
        return e == null ? null : e.getExtension(oid);
    }

    private static void checkExtensions(Certificate c) throws CertificateException {
        Extensions e = c.getTBSCertificate().getExtensions();
        if (e == null) {
            return;
        }
        ASN1ObjectIdentifier[] critical = e.getCriticalExtensionOIDs();
        for (int i = 0; i < critical.length; i++) {
            ASN1ObjectIdentifier o = critical[i];
            if (!(o.equals(Extension.basicConstraints) || o.equals(Extension.keyUsage)
                    || o.equals(Extension.extendedKeyUsage) || o.equals(Extension.subjectAlternativeName)
                    || o.equals(Extension.nameConstraints) || o.equals(Extension.certificatePolicies)
                    || o.equals(Extension.policyConstraints) || o.equals(Extension.policyMappings)
                    || o.equals(Extension.inhibitAnyPolicy))) {
                throw new CertificateException(L.t("Unsupported critical extension: ", "未対応の必須拡張: ") + o);
            }
        }
    }

    private static void checkServerAuth(Certificate c) throws CertificateException {
        Extension e = ext(c, Extension.extendedKeyUsage);
        if (e == null) {
            return;
        }
        ExtendedKeyUsage eku = ExtendedKeyUsage.getInstance(e.getParsedValue());
        if (!eku.hasKeyPurposeId(KeyPurposeId.id_kp_serverAuth)
                && !eku.hasKeyPurposeId(KeyPurposeId.anyExtendedKeyUsage)) {
            throw new CertificateException(L.t("Certificate not valid for server authentication: ", "サーバー認証に使えない証明書です: ") + c.getSubject());
        }
    }

    private static void checkIsCa(Certificate ca, int intermediatesBelow) throws CertificateException {
        Extension e = ext(ca, Extension.basicConstraints);
        BasicConstraints bc = e == null ? null : BasicConstraints.getInstance(e.getParsedValue());
        if (bc == null || !bc.isCA()) {
            throw new CertificateException(L.t("Issuer is not a CA: ", "CAではない証明書が発行者になっています: ") + ca.getSubject());
        }
        if (bc.getPathLenConstraint() != null && bc.getPathLenConstraint().intValue() < intermediatesBelow) {
            throw new CertificateException(L.t("Path length constraint exceeded: ", "パス長の制限を超えています: ") + ca.getSubject());
        }
        Extension ku = ext(ca, Extension.keyUsage);
        if (ku != null && !KeyUsage.getInstance(ku.getParsedValue()).hasUsages(KeyUsage.keyCertSign)) {
            throw new CertificateException(L.t("Key may not sign certificates: ", "証明書の署名に使えない鍵です: ") + ca.getSubject());
        }
    }

    private static void checkNameConstraints(List<Certificate> path) throws CertificateException {
        PKIXNameConstraintValidator v = new PKIXNameConstraintValidator();
        try {
            for (int i = path.size() - 1; i >= 0; i--) {
                Certificate c = path.get(i);
                if (i < path.size() - 1) {
                    v.checkPermittedDN(c.getSubject());
                    v.checkExcludedDN(c.getSubject());
                    Extension san = ext(c, Extension.subjectAlternativeName);
                    if (san != null) {
                        GeneralName[] names = GeneralNames.getInstance(san.getParsedValue()).getNames();
                        for (int j = 0; j < names.length; j++) {
                            v.checkPermitted(names[j]);
                            v.checkExcluded(names[j]);
                        }
                    }
                }
                Extension e = ext(c, Extension.nameConstraints);
                if (e != null && i > 0) {
                    NameConstraints nc = NameConstraints.getInstance(e.getParsedValue());
                    if (nc.getPermittedSubtrees() != null) {
                        v.intersectPermittedSubtree(nc.getPermittedSubtrees());
                    }
                    GeneralSubtree[] ex = nc.getExcludedSubtrees();
                    for (int j = 0; ex != null && j < ex.length; j++) {
                        v.addExcludedSubtree(ex[j]);
                    }
                }
            }
        } catch (Exception e) {
            throw new CertificateException(L.t("Name constraint violated: ", "名前の制約に違反しています: ") + e.getMessage());
        }
    }

    private static boolean signedBy(Certificate c, Certificate issuer) {
        try {
            ASN1ObjectIdentifier alg = c.getSignatureAlgorithm().getAlgorithm();
            Signer s;
            if (alg.equals(PKCSObjectIdentifiers.sha256WithRSAEncryption)) {
                s = rsa(new SHA256Digest());
            } else if (alg.equals(PKCSObjectIdentifiers.sha384WithRSAEncryption)) {
                s = rsa(new SHA384Digest());
            } else if (alg.equals(PKCSObjectIdentifiers.sha512WithRSAEncryption)) {
                s = rsa(new SHA512Digest());
            } else if (alg.equals(X9ObjectIdentifiers.ecdsa_with_SHA256)) {
                s = ecdsa(new SHA256Digest());
            } else if (alg.equals(X9ObjectIdentifiers.ecdsa_with_SHA384)) {
                s = ecdsa(new SHA384Digest());
            } else if (alg.equals(X9ObjectIdentifiers.ecdsa_with_SHA512)) {
                s = ecdsa(new SHA512Digest());
            } else {
                return false;
            }
            s.init(false, PublicKeyFactory.createKey(issuer.getSubjectPublicKeyInfo()));
            byte[] tbs = c.getTBSCertificate().getEncoded(ASN1Encoding.DER);
            s.update(tbs, 0, tbs.length);
            return s.verifySignature(c.getSignature().getOctets());
        } catch (Exception e) {
            return false;
        }
    }

    private static Signer rsa(Digest d) {
        return new RSADigestSigner(d);
    }

    private static Signer ecdsa(Digest d) {
        return new DSADigestSigner(new ECDSASigner(), d);
    }

    static boolean isIpLiteral(String host) {
        return host.indexOf(':') >= 0 || host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}");
    }

    private static void checkHost(Certificate leaf, String host) throws Exception {
        String h = host.toLowerCase(java.util.Locale.US);
        boolean ip = isIpLiteral(h);
        Extension san = ext(leaf, Extension.subjectAlternativeName);
        if (san != null) {
            GeneralName[] names = GeneralNames.getInstance(san.getParsedValue()).getNames();
            for (int i = 0; i < names.length; i++) {
                if (!ip && names[i].getTagNo() == GeneralName.dNSName) {
                    if (matches(names[i].getName().toString(), h)) {
                        return;
                    }
                } else if (ip && names[i].getTagNo() == GeneralName.iPAddress) {
                    byte[] a = ASN1OctetString.getInstance(names[i].getName()).getOctets();
                    // host is a literal here, so this does not query DNS.
                    if (java.util.Arrays.equals(a, java.net.InetAddress.getByName(h).getAddress())) {
                        return;
                    }
                }
            }
        } else {
            RDN[] cn = leaf.getSubject().getRDNs(BCStyle.CN);
            if (cn.length > 0 && matches(cn[cn.length - 1].getFirst().getValue().toString(), h)) {
                return;
            }
        }
        throw new CertificateException(L.t("Certificate does not match host name: ", "証明書のホスト名が一致しません: ") + host);
    }

    static boolean matches(String pattern, String host) {
        String p = pattern.toLowerCase(java.util.Locale.US);
        if (p.startsWith("*.")) {
            int dot = host.indexOf('.');
            String suffix = p.substring(1);
            return dot > 0 && suffix.indexOf('.', 1) > 0 && host.substring(dot).equals(suffix);
        }
        return p.equals(host);
    }
}
