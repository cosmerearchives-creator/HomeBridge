package com.cosmerearchives.homebridge;

import java.io.*;
import java.util.*;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.cosmerearchives.homebridge.HomeBridgeProtocol.*;

public class FileOfferTest {
    private DataInputStream replies(String... values) throws Exception {
        var bytes = new ByteArrayOutputStream();
        for (var value : values) send(new DataOutputStream(bytes), new JSONObject().put("Status", value));
        return new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
    }

    @Test public void declineDoesNotOpenSources() throws Exception {
        var item = new FileOffer.Item("one", 1, () -> { throw new AssertionError(); });
        assertThrows(FileOffer.Refused.class, () -> FileOffer.sendBatch(replies("ready","declined"),
            new DataOutputStream(new ByteArrayOutputStream()), List.of(item), n -> fail()));
    }

    @Test public void sendsMetadataBeforeContentsAndTracksAcknowledgements() throws Exception {
        var bytes = new ByteArrayOutputStream();
        var done = new ArrayList<Integer>();
        var item = new FileOffer.Item("one", 2, () -> new ByteArrayInputStream(new byte[]{4,5}));
        var empty = new FileOffer.Item("two", 0, () -> new ByteArrayInputStream(new byte[0]));
        FileOffer.sendBatch(replies("ready","accepted","saved","saved"), new DataOutputStream(bytes),
            List.of(item, empty), done::add);
        var stream = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals("files-offer-v1", receive(stream).getString("Operation"));
        assertEquals(2, receive(stream).getInt("Count"));
        assertEquals("one", receive(stream).getString("Name"));
        assertEquals(0, receive(stream).getLong("Size"));
        assertArrayEquals(new byte[]{4,5}, stream.readAllBytes());
        assertEquals(List.of(1,2), done);
    }
}
