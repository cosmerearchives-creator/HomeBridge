package com.cosmerearchives.homebridge;

import java.io.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.util.*;

// Runs the production Android file client on a JVM with a temporary PKCS12 identity.
// AndroidKeyStore, the Activity and SAF are deliberately outside this test's scope.
public final class InteropProbe {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    private static void refused(Checked action) throws Exception {
        try { action.run(); } catch (IOException expected) { return; }
        throw new AssertionError("An unauthorized or duplicate request succeeded");
    }
    interface Checked { void run() throws Exception; }
    public static void main(String[] args) throws Exception {
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(Path.of(args[2]))) { keys.load(input, new char[0]); }
        var factory = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm());
        factory.init(keys, new char[0]);
        var managers = factory.getKeyManagers();
        var device = new PairedDrive.Device(args[0], "Interop host", args[1]);
        var client = new PairedDrive(device, managers);
        refused(() -> client.browse(List.of()));
        client.pair((name, code) -> {
            var codeFile = Path.of(args[3]);
            long deadline = System.nanoTime() + 5_000_000_000L;
            while (!Files.exists(codeFile) && System.nanoTime() < deadline) Thread.sleep(20);
            check(new String(Files.readAllBytes(codeFile), java.nio.charset.StandardCharsets.UTF_8).equals(code), "Android and Windows displayed different pairing codes");
            return true;
        });
        var roots = client.browse(List.of());
        check(roots.size() == 2, "Expected writable and read-only shares");
        check(client.acceptsUploads(List.of("shared")), "Writable share not recognized");
        check(!client.acceptsUploads(List.of("readonly")), "Read-only share recognized as writable");
        var files = client.browse(List.of("shared"));
        check(files.stream().anyMatch(e -> e.name().equals("unicode-雪.bin")), "Unicode file missing");
        byte[] expected = new byte[131077];
        for (int i = 0; i < expected.length; i++) expected[i] = (byte)(i * 31);
        var output = new ByteArrayOutputStream();
        long count = client.copy(List.of("shared", "unicode-雪.bin"), output, n -> {});
        check(count == expected.length && Arrays.equals(expected, output.toByteArray()), "Windows-to-Android bytes differ");
        client.upload(List.of("shared"), "android-upload.bin", new ByteArrayInputStream(expected), expected.length, n -> {});
        client.upload(List.of("shared"), "empty.bin", new ByteArrayInputStream(new byte[0]), 0, n -> {});
        refused(() -> client.upload(List.of("shared"), "android-upload.bin", new ByteArrayInputStream(new byte[]{9}), 1, n -> {}));
        refused(() -> client.upload(List.of("readonly"), "forbidden.bin", new ByteArrayInputStream(new byte[]{9}), 1, n -> {}));
        refused(() -> client.copy(List.of("shared", "..", "private.txt"), new ByteArrayOutputStream(), n -> {}));
        // A fresh client uses the same identity without repeating pairing.
        check(new PairedDrive(device, managers).browse(List.of()).size() == 2, "Remembered trust failed");
        var wrongPin = new PairedDrive(new PairedDrive.Device(args[0], "wrong", "0".repeat(64)), managers);
        refused(() -> wrongPin.browse(List.of()));
        Files.write(Path.of(args[4]), new byte[]{1});
        var ack = Path.of(args[5]); long deadline = System.nanoTime() + 5_000_000_000L;
        while (!Files.exists(ack) && System.nanoTime() < deadline) Thread.sleep(20);
        check(Files.exists(ack), "Revocation acknowledgement missing");
        refused(() -> client.browse(List.of()));
        System.out.println("PASS: real Android client / .NET mutual TLS, matching pairing codes, browse, Unicode, bidirectional multi-buffer bytes, empty file, duplicate refusal, read-only refusal, traversal refusal, remembered trust, pin mismatch and revocation");
    }
}
