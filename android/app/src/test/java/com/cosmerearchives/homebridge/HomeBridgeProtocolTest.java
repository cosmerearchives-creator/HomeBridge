package com.cosmerearchives.homebridge;

import static org.junit.Assert.*;
import static com.cosmerearchives.homebridge.HomeBridgeProtocol.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.*;
import org.junit.Test;

public class HomeBridgeProtocolTest {
    private JSONObject vectors() throws Exception {
        try (var input = getClass().getResourceAsStream("/homebridge-v1.json")) {
            assertNotNull(input);
            return new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
    @Test public void matchesWindowsPairingTranscript() throws Exception {
        var v = vectors().getJSONObject("pairing");
        byte[] client = unhex(v.getString("clientNonce")), server = unhex(v.getString("serverNonce"));
        assertEquals(v.getString("clientCommitment"), hex(hash(client)));
        assertEquals(v.getString("serverCommitment"), hex(hash(server)));
        assertEquals(v.getString("code"), comparisonCode(v.getString("serverPin"), v.getString("clientPin"), client, server));
        assertNotEquals(v.getString("code"), comparisonCode(v.getString("clientPin"), v.getString("serverPin"), client, server));
    }
    @Test public void readsWindowsFramesIncludingUnicodeAnd64BitSizes() throws Exception {
        var frames = vectors().getJSONArray("frames");
        for (int n = 0; n < frames.length(); n++) {
            var vector = frames.getJSONObject(n);
            byte[] frame = java.util.Base64.getDecoder().decode(vector.getString("base64"));
            var input = new DataInputStream(new ByteArrayInputStream(frame));
            same(vector.getJSONObject("message"), receive(input));
            assertEquals(-1, input.read());
            var bytes = new ByteArrayOutputStream();
            send(new DataOutputStream(bytes), vector.getJSONObject("message"));
            same(vector.getJSONObject("message"), receive(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))));
        }
    }
    private static void same(JSONObject expected, JSONObject actual) throws Exception {
        assertEquals(expected.length(), actual.length());
        var names = expected.keys();
        while (names.hasNext()) {
            var name = names.next();
            assertEquals(expected.get(name).toString(), actual.get(name).toString());
        }
    }
    @Test public void rejectsInvalidFrameLengthsAndTruncation() throws Exception {
        for (int length : new int[]{0, -1, 4097, Integer.MAX_VALUE}) {
            var bytes = new ByteArrayOutputStream();
            new DataOutputStream(bytes).writeInt(length);
            assertThrows(IOException.class, () -> receive(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()))));
        }
        assertThrows(EOFException.class, () -> receive(new DataInputStream(new ByteArrayInputStream(new byte[]{0,0,0,3,123}))));
        assertThrows(IOException.class, () -> send(new DataOutputStream(new ByteArrayOutputStream()), new JSONObject().put("Name", "x".repeat(4096))));
    }
    @Test public void rejectsMalformedPairingNonces() {
        for (String input : new String[]{null, "", "00", "G".repeat(64), "0".repeat(66)})
            assertThrows(IOException.class, () -> unhex(input));
    }
}
