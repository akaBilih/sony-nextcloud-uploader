package com.github.akabilih.ncupload.net;

import com.github.akabilih.ncupload.bc.asn1.ASN1ObjectIdentifier;
import com.github.akabilih.ncupload.bc.asn1.pkcs.PKCSObjectIdentifiers;
import com.github.akabilih.ncupload.bc.asn1.x500.RDN;
import com.github.akabilih.ncupload.bc.asn1.x500.X500Name;
import com.github.akabilih.ncupload.bc.asn1.x500.style.BCStyle;
import com.github.akabilih.ncupload.bc.asn1.x500.style.IETFUtils;
import com.github.akabilih.ncupload.bc.asn1.x509.BasicConstraints;
import com.github.akabilih.ncupload.bc.asn1.x509.Extension;
import com.github.akabilih.ncupload.bc.asn1.x509.Extensions;
import com.github.akabilih.ncupload.bc.asn1.x509.GeneralName;
import com.github.akabilih.ncupload.bc.asn1.x509.GeneralNames;
import com.github.akabilih.ncupload.bc.asn1.x509.KeyPurposeId;
import com.github.akabilih.ncupload.bc.asn1.x509.ExtendedKeyUsage;
import com.github.akabilih.ncupload.bc.asn1.x9.X9ObjectIdentifiers;
import com.github.akabilih.ncupload.bc.cert.X509CertificateHolder;
import com.github.akabilih.ncupload.bc.operator.ContentVerifierProvider;
import com.github.akabilih.ncupload.bc.operator.DefaultDigestAlgorithmIdentifierFinder;
import com.github.akabilih.ncupload.bc.operator.bc.BcECContentVerifierProviderBuilder;
import com.github.akabilih.ncupload.bc.operator.bc.BcRSAContentVerifierProviderBuilder;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Minimal, strict X.509 chain validation for a TLS server certificate:
 * signatures up to a bundled root, validity dates, CA flags on intermediates, serverAuth usage, and the hostname.
 * <p>
 * Deliberately simple: no revocation checks, no name constraints and no path building beyond
 * "each certificate is signed by the next one, or by a trusted root".
 */
public final class CertificateValidator {
    private static final int MAX_CHAIN = 8;

    private final TrustStore trustStore;

    public CertificateValidator(TrustStore trustStore) {
        this.trustStore = trustStore;
    }

    /**
     * @param chain the chain as the server sent it, leaf first
     * @param host  the host name we connected to
     * @param now   current time (the camera clock)
     */
    public void validate(List<X509CertificateHolder> chain, String host, Date now) throws CertificateValidationException {
        if (chain.isEmpty())
            throw new CertificateValidationException("Server sent no certificate");
        if (chain.size() > MAX_CHAIN)
            throw new CertificateValidationException("Certificate chain too long (" + chain.size() + ")");

        X509CertificateHolder leaf = chain.get(0);
        checkHostname(leaf, host);
        checkServerAuth(leaf);

        for (int i = 0; i < chain.size(); i++) {
            X509CertificateHolder cert = chain.get(i);
            checkDates(cert, now, i);
            if (i > 0)
                checkIsCa(cert);

            // Is it a trusted root itself (some servers send the root)?
            if (i > 0 && isAnchor(cert))
                return;

            // Signed directly by one of our roots?
            for (X509CertificateHolder anchor : trustStore.getAnchors()) {
                if (anchor.getSubject().equals(cert.getIssuer()) && signedBy(cert, anchor)) {
                    if (!anchor.isValidOn(now))
                        throw new CertificateValidationException("Trusted root " + cn(anchor.getSubject()) + " has expired, or the camera clock is wrong");
                    return;
                }
            }

            // Otherwise the next certificate in the chain must be its issuer.
            if (i + 1 >= chain.size())
                throw new CertificateValidationException("Not issued by a trusted root: " + cn(cert.getIssuer()));
            X509CertificateHolder issuer = chain.get(i + 1);
            if (!issuer.getSubject().equals(cert.getIssuer()))
                throw new CertificateValidationException("Broken chain: " + cn(cert.getSubject()) + " is not issued by " + cn(issuer.getSubject()));
            if (!signedBy(cert, issuer))
                throw new CertificateValidationException("Bad signature on " + cn(cert.getSubject()));
        }
        throw new CertificateValidationException("Not issued by a trusted root");
    }

    private boolean isAnchor(X509CertificateHolder cert) {
        try {
            byte[] encoded = cert.getEncoded();
            for (X509CertificateHolder anchor : trustStore.getAnchors())
                if (Arrays.equals(encoded, anchor.getEncoded()))
                    return true;
        } catch (java.io.IOException e) {
            // fall through
        }
        return false;
    }

    private static void checkDates(X509CertificateHolder cert, Date now, int index) throws CertificateValidationException {
        if (cert.isValidOn(now))
            return;
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        String what = index == 0 ? "Server certificate" : "Certificate " + cn(cert.getSubject());
        String range = f.format(cert.getNotBefore()) + " .. " + f.format(cert.getNotAfter());
        if (now.before(cert.getNotBefore()))
            throw new CertificateValidationException(what + " is not valid yet (" + range + "). Is the camera clock wrong? Camera date: " + f.format(now));
        throw new CertificateValidationException(what + " has expired (" + range + "). Camera date: " + f.format(now));
    }

    private static void checkIsCa(X509CertificateHolder cert) throws CertificateValidationException {
        BasicConstraints bc = BasicConstraints.fromExtensions(cert.getExtensions());
        if (bc == null || !bc.isCA())
            throw new CertificateValidationException("Intermediate " + cn(cert.getSubject()) + " is not a CA");
    }

    private static void checkServerAuth(X509CertificateHolder leaf) throws CertificateValidationException {
        Extensions exts = leaf.getExtensions();
        if (exts == null)
            return;
        ExtendedKeyUsage eku = ExtendedKeyUsage.fromExtensions(exts);
        if (eku != null && !eku.hasKeyPurposeId(KeyPurposeId.id_kp_serverAuth) && !eku.hasKeyPurposeId(KeyPurposeId.anyExtendedKeyUsage))
            throw new CertificateValidationException("Server certificate is not meant for TLS servers");
    }

    static boolean signedBy(X509CertificateHolder cert, X509CertificateHolder issuer) throws CertificateValidationException {
        try {
            ASN1ObjectIdentifier keyAlg = issuer.getSubjectPublicKeyInfo().getAlgorithm().getAlgorithm();
            ContentVerifierProvider verifier;
            if (keyAlg.equals(PKCSObjectIdentifiers.rsaEncryption) || keyAlg.equals(PKCSObjectIdentifiers.id_RSASSA_PSS))
                verifier = new BcRSAContentVerifierProviderBuilder(new DefaultDigestAlgorithmIdentifierFinder()).build(issuer);
            else if (keyAlg.equals(X9ObjectIdentifiers.id_ecPublicKey))
                verifier = new BcECContentVerifierProviderBuilder(new DefaultDigestAlgorithmIdentifierFinder()).build(issuer);
            else
                throw new CertificateValidationException("Unsupported key type " + keyAlg + " in " + cn(issuer.getSubject()));
            return cert.isSignatureValid(verifier);
        } catch (CertificateValidationException e) {
            throw e;
        } catch (Exception e) {
            throw new CertificateValidationException("Could not check signature of " + cn(cert.getSubject()) + ": " + e, e);
        }
    }

    static void checkHostname(X509CertificateHolder leaf, String host) throws CertificateValidationException {
        String h = host.toLowerCase(Locale.US);
        if (h.endsWith("."))
            h = h.substring(0, h.length() - 1);
        GeneralNames sans = leaf.getExtensions() == null ? null
                : GeneralNames.fromExtensions(leaf.getExtensions(), Extension.subjectAlternativeName);
        StringBuilder seen = new StringBuilder();
        if (sans != null) {
            boolean anyDns = false;
            for (GeneralName name : sans.getNames()) {
                if (name.getTagNo() != GeneralName.dNSName)
                    continue;
                anyDns = true;
                String pattern = name.getName().toString();
                if (matches(pattern, h))
                    return;
                if (seen.length() < 200)
                    seen.append(seen.length() == 0 ? "" : ", ").append(pattern);
            }
            if (anyDns)
                throw new CertificateValidationException("Certificate is for " + seen + ", not " + host);
        }
        // Only if there are no DNS SANs at all: fall back to the subject CN (legacy).
        for (RDN rdn : leaf.getSubject().getRDNs(BCStyle.CN)) {
            String cn = IETFUtils.valueToString(rdn.getFirst().getValue());
            if (matches(cn, h))
                return;
        }
        throw new CertificateValidationException("Certificate does not name " + host);
    }

    /** RFC 6125 matching: case-insensitive, a single "*" allowed only as the whole left-most label. */
    static boolean matches(String pattern, String host) {
        String p = pattern.toLowerCase(Locale.US);
        if (p.endsWith("."))
            p = p.substring(0, p.length() - 1);
        if (!p.startsWith("*."))
            return p.equals(host);
        String suffix = p.substring(1); // ".example.com"
        if (suffix.indexOf('*') >= 0 || suffix.indexOf('.', 1) < 0)
            return false; // no "*.com"
        if (!host.endsWith(suffix))
            return false;
        String label = host.substring(0, host.length() - suffix.length());
        return label.length() > 0 && label.indexOf('.') < 0;
    }

    static String cn(X500Name name) {
        RDN[] rdns = name.getRDNs(BCStyle.CN);
        if (rdns.length > 0)
            return IETFUtils.valueToString(rdns[0].getFirst().getValue());
        return name.toString();
    }
}
