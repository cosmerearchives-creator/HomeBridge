package com.cosmerearchives.homebridge;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Locale;
import org.json.JSONObject;

// Platform-independent wire primitives shared by the Android client and JVM tests.
final class HomeBridgeProtocol {
    static JSONObject receive(DataInputStream input) throws Exception {
        int size = input.readInt();
        if (size <= 0 || size > 4096) throw new IOException("Invalid HomeBridge message.");
        byte[] bytes = new byte[size];
        input.readFully(bytes);
        return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
    }
    static void send(DataOutputStream output, JSONObject message) throws Exception {
        byte[] bytes = message.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 4096) throw new IOException("HomeBridge message is too large.");
        output.writeInt(bytes.length);
        output.write(bytes);
        output.flush();
    }
    static byte[] hash(byte[] data) throws NoSuchAlgorithmException { return MessageDigest.getInstance("SHA-256").digest(data); }
    static String hex(byte[] data) {
        var result = new StringBuilder(data.length * 2);
        for (byte b : data) result.append(String.format(Locale.ROOT, "%02X", b & 255));
        return result.toString();
    }
    static byte[] unhex(String value) throws IOException {
        if (value == null || !value.matches("[0-9A-Fa-f]{64}")) throw new IOException("Invalid pairing nonce.");
        byte[] result = new byte[32];
        for (int i = 0; i < 32; i++) result[i] = (byte)Integer.parseInt(value.substring(i*2, i*2+2), 16);
        return result;
    }
    static String comparisonCode(String serverPin, String clientPin, byte[] clientNonce, byte[] serverNonce) throws Exception {
        String transcript = "HomeBridge nearby pairing v1|" + serverPin + "|" + clientPin + "|" + hex(clientNonce) + "|" + hex(serverNonce);
        long code = Integer.toUnsignedLong(java.nio.ByteBuffer.wrap(hash(transcript.getBytes(StandardCharsets.US_ASCII))).getInt()) % 100000000;
        String digits = String.format(Locale.ROOT, "%08d", code);
        return digits.substring(0, 4) + " " + digits.substring(4);
    }
}
