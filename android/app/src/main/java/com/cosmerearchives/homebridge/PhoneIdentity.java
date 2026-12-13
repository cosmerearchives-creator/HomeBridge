package com.cosmerearchives.homebridge;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.net.Socket;
import java.security.*;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.Date;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.security.auth.x500.X500Principal;

// Expose only the selected HomeBridge identity, even when the PC sends a list
// of Windows certificate authorities that excludes our self-signed certificate.
final class PhoneIdentity extends X509ExtendedKeyManager {
    private static final String LEGACY = "HomeBridge identity";
    private static final String CURRENT = "HomeBridge EC identity";
    private final PrivateKey key;
    private final X509Certificate certificate;

    static PhoneIdentity load(boolean legacy) throws GeneralSecurityException, java.io.IOException {
        var keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        String alias = legacy ? LEGACY : CURRENT;
        if (!keys.containsAlias(alias)) {
            if (legacy) throw new InvalidKeyException("Previous phone identity is missing.");
            var generator = KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                // Conscrypt can pass an already hashed TLS transcript to NONEwithECDSA.
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                    KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .setCertificateSubject(new X500Principal("CN=HomeBridge Android"))
                .setCertificateNotAfter(new Date(System.currentTimeMillis() + 315360000000L)).build());
            generator.generateKeyPair();
        }
        return new PhoneIdentity((PrivateKey)keys.getKey(alias, null), (X509Certificate)keys.getCertificate(alias));
    }

    PhoneIdentity(PrivateKey key, X509Certificate certificate) throws InvalidKeyException {
        if (key == null || certificate == null) throw new InvalidKeyException("Missing phone identity.");
        this.key = key;
        this.certificate = certificate;
    }

    @Override public String[] getClientAliases(String type, Principal[] issuers) {
        return key.getAlgorithm().equalsIgnoreCase(type) ? new String[]{"phone"} : null;
    }
    @Override public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) {
        if (types != null)
            for (String type : types) if (getClientAliases(type, issuers) != null) return "phone";
        return null;
    }
    @Override public String chooseEngineClientAlias(String[] types, Principal[] issuers, SSLEngine engine) {
        return chooseClientAlias(types, issuers, null);
    }
    @Override public PrivateKey getPrivateKey(String alias) { return "phone".equals(alias) ? key : null; }
    @Override public X509Certificate[] getCertificateChain(String alias) {
        return "phone".equals(alias) ? new X509Certificate[]{certificate} : null;
    }
    @Override public String[] getServerAliases(String type, Principal[] issuers) { return null; }
    @Override public String chooseServerAlias(String type, Principal[] issuers, Socket socket) { return null; }
}
