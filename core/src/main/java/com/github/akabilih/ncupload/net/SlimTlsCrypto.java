package com.github.akabilih.ncupload.net;

import com.github.akabilih.ncupload.bc.crypto.BlockCipher;
import com.github.akabilih.ncupload.bc.crypto.Digest;
import com.github.akabilih.ncupload.bc.crypto.digests.MD5Digest;
import com.github.akabilih.ncupload.bc.crypto.digests.SHA1Digest;
import com.github.akabilih.ncupload.bc.crypto.digests.SHA224Digest;
import com.github.akabilih.ncupload.bc.crypto.digests.SHA256Digest;
import com.github.akabilih.ncupload.bc.crypto.digests.SHA384Digest;
import com.github.akabilih.ncupload.bc.crypto.digests.SHA512Digest;
import com.github.akabilih.ncupload.bc.tls.AlertDescription;
import com.github.akabilih.ncupload.bc.tls.EncryptionAlgorithm;
import com.github.akabilih.ncupload.bc.tls.NamedGroup;
import com.github.akabilih.ncupload.bc.tls.TlsFatalAlert;
import com.github.akabilih.ncupload.bc.tls.crypto.CryptoHashAlgorithm;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsCipher;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsCryptoParameters;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsDHConfig;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsDHDomain;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsKemConfig;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsKemDomain;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsSRP6Client;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsSRP6Server;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsSRP6VerifierGenerator;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsSRPConfig;
import com.github.akabilih.ncupload.bc.tls.crypto.TlsSecret;
import com.github.akabilih.ncupload.bc.tls.crypto.impl.bc.BcTlsCrypto;

import java.io.IOException;
import java.math.BigInteger;
import java.security.SecureRandom;

/**
 * BouncyCastle's TLS crypto cut down to what the app offers (0.8.3): AES-GCM and ChaCha20-Poly1305, ECDHE on
 * x25519 / secp256r1 / secp384r1, SHA-1/2 (MD5 for old PRFs). No CBC, CCM, Camellia, ARIA, SEED, SM4, GOST, 3DES,
 * finite-field DH, SRP or post-quantum key exchange: R8 drops their code, because only this class is created
 * (the camera's /data partition, ~0.9 MB, holds the APK). Certificates are still checked by
 * {@link CertificateValidator} exactly as before.
 */
final class SlimTlsCrypto extends BcTlsCrypto {
    SlimTlsCrypto(SecureRandom random) {
        super(random);
    }

    @Override
    public boolean hasEncryptionAlgorithm(int a) {
        return a == EncryptionAlgorithm.AES_128_GCM || a == EncryptionAlgorithm.AES_256_GCM
                || a == EncryptionAlgorithm.CHACHA20_POLY1305;
    }

    @Override
    public TlsCipher createCipher(TlsCryptoParameters p, int encryptionAlgorithm, int macAlgorithm) throws IOException {
        switch (encryptionAlgorithm) {
            case EncryptionAlgorithm.AES_128_GCM:
                return createCipher_AES_GCM(p, 16, 16);
            case EncryptionAlgorithm.AES_256_GCM:
                return createCipher_AES_GCM(p, 32, 16);
            case EncryptionAlgorithm.CHACHA20_POLY1305:
                return createChaCha20Poly1305(p);
            default:
                throw new TlsFatalAlert(AlertDescription.internal_error);
        }
    }

    @Override
    protected BlockCipher createBlockCipher(int encryptionAlgorithm) throws IOException {
        throw new TlsFatalAlert(AlertDescription.internal_error);
    }

    @Override
    public boolean hasNamedGroup(int g) {
        return g == NamedGroup.x25519 || g == NamedGroup.secp256r1 || g == NamedGroup.secp384r1;
    }

    @Override
    public boolean hasDHAgreement() {
        return false;
    }

    @Override
    public TlsDHDomain createDHDomain(TlsDHConfig c) {
        throw new UnsupportedOperationException("no finite-field DH");
    }

    @Override
    public boolean hasKemAgreement() {
        return false;
    }

    @Override
    public TlsKemDomain createKemDomain(TlsKemConfig c) {
        throw new UnsupportedOperationException("no KEM");
    }

    @Override
    public TlsSecret createHybridSecret(TlsSecret a, TlsSecret b) {
        throw new UnsupportedOperationException("no hybrid key exchange");
    }

    @Override
    public boolean hasSRPAuthentication() {
        return false;
    }

    @Override
    public TlsSRP6Client createSRP6Client(TlsSRPConfig c) {
        throw new UnsupportedOperationException("no SRP");
    }

    @Override
    public TlsSRP6Server createSRP6Server(TlsSRPConfig c, BigInteger v) {
        throw new UnsupportedOperationException("no SRP");
    }

    @Override
    public TlsSRP6VerifierGenerator createSRP6VerifierGenerator(TlsSRPConfig c) {
        throw new UnsupportedOperationException("no SRP");
    }

    @Override
    public boolean hasCryptoHashAlgorithm(int h) {
        return h >= CryptoHashAlgorithm.md5 && h <= CryptoHashAlgorithm.sha512;
    }

    @Override
    public Digest createDigest(int h) {
        switch (h) {
            case CryptoHashAlgorithm.md5:
                return new MD5Digest();
            case CryptoHashAlgorithm.sha1:
                return new SHA1Digest();
            case CryptoHashAlgorithm.sha224:
                return new SHA224Digest();
            case CryptoHashAlgorithm.sha256:
                return new SHA256Digest();
            case CryptoHashAlgorithm.sha384:
                return new SHA384Digest();
            case CryptoHashAlgorithm.sha512:
                return new SHA512Digest();
            default:
                throw new IllegalArgumentException("invalid CryptoHashAlgorithm: " + h);
        }
    }

    @Override
    public Digest cloneDigest(int h, Digest d) {
        switch (h) {
            case CryptoHashAlgorithm.md5:
                return new MD5Digest((MD5Digest) d);
            case CryptoHashAlgorithm.sha1:
                return new SHA1Digest((SHA1Digest) d);
            case CryptoHashAlgorithm.sha224:
                return new SHA224Digest((SHA224Digest) d);
            case CryptoHashAlgorithm.sha256:
                return new SHA256Digest((SHA256Digest) d);
            case CryptoHashAlgorithm.sha384:
                return new SHA384Digest((SHA384Digest) d);
            case CryptoHashAlgorithm.sha512:
                return new SHA512Digest((SHA512Digest) d);
            default:
                throw new IllegalArgumentException("invalid CryptoHashAlgorithm: " + h);
        }
    }
}
