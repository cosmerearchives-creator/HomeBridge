package com.cosmerearchives.homebridge;

import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class PhoneIdentityTest {
    private static KeyStore temporaryIdentity(String algorithm) throws Exception {
        var dir = Files.createTempDirectory("homebridge-tls");
        var file = dir.resolve("identity.p12");
        try {
            var exe = System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool";
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", exe).toString(),
                "-genkeypair", "-keyalg", algorithm, "-alias", "test", "-storetype", "PKCS12",
                "-keystore", file.toString(), "-storepass", "temporary", "-dname", "CN=" + algorithm)
                .redirectErrorStream(true).start();
            assertTrue(process.waitFor(30, TimeUnit.SECONDS));
            assertEquals(new String(process.getInputStream().readAllBytes()), 0, process.exitValue());
            return KeyStore.getInstance(file.toFile(), "temporary".toCharArray());
        } finally { Files.deleteIfExists(file); Files.deleteIfExists(dir); }
    }

    @Test public void ecPhoneAuthenticatesToPinnedRsaServerAndRejectsWrongPin() throws Exception {
        var pc = temporaryIdentity("RSA");
        var phone = temporaryIdentity("EC");
        var cert = (X509Certificate)phone.getCertificate("test");
        var identity = new PhoneIdentity((PrivateKey)phone.getKey("test", "temporary".toCharArray()), cert);
        assertNull(identity.chooseClientAlias(new String[]{"RSA"}, null, null));
        assertEquals("phone", identity.chooseEngineClientAlias(new String[]{"RSA","EC"},
            new Principal[]{((X509Certificate)pc.getCertificate("test")).getSubjectX500Principal()}, null));
        var serverKeys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        serverKeys.init(pc, "temporary".toCharArray());
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(phone);
        var tls = SSLContext.getInstance("TLSv1.2");
        tls.init(serverKeys.getKeyManagers(), trust.getTrustManagers(), null);
        var local = InetAddress.getLoopbackAddress();
        var pin = HomeBridgeProtocol.hex(HomeBridgeProtocol.hash(pc.getCertificate("test").getEncoded()));
        try (var listener = (SSLServerSocket)tls.getServerSocketFactory().createServerSocket(0, 2, local)) {
            listener.setNeedClientAuth(true);
            listener.setSoTimeout(10000);
            for (String expected : new String[]{pin, "0".repeat(64)}) {
                var accepted = CompletableFuture.supplyAsync(() -> {
                    try (var socket = (SSLSocket)listener.accept()) {
                        socket.setSoTimeout(10000);
                        socket.startHandshake();
                        return socket.getSession().getPeerCertificates()[0];
                    } catch (java.io.IOException ex) { return null; }
                });
                var client = new PairedDrive(new PairedDrive.Device(local.getHostAddress(), "pc", expected), new KeyManager[]{identity});
                if (expected.equals(pin)) {
                    try (var socket = client.handshake(local, listener.getLocalPort())) {
                        assertEquals(cert, socket.getSession().getLocalCertificates()[0]);
                        assertEquals(cert, accepted.get(10, TimeUnit.SECONDS));
                    }
                } else {
                    var error = assertThrows(SSLException.class, () -> client.handshake(local, listener.getLocalPort()));
                    assertTrue(PairedDrive.connectionProblem(error).contains("differs"));
                    assertNull(accepted.get(10, TimeUnit.SECONDS));
                }
            }
        }
    }

    @Test public void onlyCertificateDateFailuresSuggestClockChanges() {
        assertTrue(PairedDrive.connectionProblem(new SSLException(new java.security.cert.CertificateExpiredException())).contains("expired"));
        assertTrue(PairedDrive.connectionProblem(new SSLException(new InvalidKeyException())).contains("Android"));
        assertFalse(PairedDrive.connectionProblem(new SSLHandshakeException("failure")).contains("dates"));
    }
}
