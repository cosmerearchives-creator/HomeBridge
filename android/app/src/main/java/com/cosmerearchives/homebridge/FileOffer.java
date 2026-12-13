package com.cosmerearchives.homebridge;

import java.io.*;
import java.util.List;
import java.util.function.IntConsumer;
import org.json.JSONObject;
import static com.cosmerearchives.homebridge.HomeBridgeProtocol.*;

final class FileOffer {
    interface Source { InputStream open() throws IOException; }
    record Item(String name, long size, Source source) {}
    static final class Refused extends IOException {
        Refused(String message) { super(message); }
    }

    static void sendBatch(DataInputStream in, DataOutputStream out, List<Item> items, IntConsumer saved) throws Exception {
        if (items.isEmpty() || items.size() > 2000) throw new Refused("Select between 1 and 2,000 files.");
        send(out, new JSONObject().put("Operation", "files-offer-v1"));
        var ready = receive(in);
        if (!ready.has("Status")) throw new Refused("Update HomeBridge on this PC to receive files directly.");
        if (!"ready".equals(ready.getString("Status"))) throw new Refused("This PC is busy. Try again shortly.");
        send(out, new JSONObject().put("Count", items.size()));
        for (var item : items) {
            if (item.size < 0 || item.size > 10L * 1024 * 1024 * 1024)
                throw new Refused("Choose files with known sizes up to 10 GiB.");
            send(out, new JSONObject().put("Name", item.name).put("Size", item.size));
        }
        switch (receive(in).getString("Status")) {
            case "accepted" -> {}
            case "declined" -> throw new Refused("The PC declined or the request expired.");
            case "duplicate" -> throw new Refused("A file already exists. Choose another folder on the PC.");
            case "invalid" -> throw new Refused("Check for duplicate or unsupported filenames.");
            default -> throw new Refused("The PC could not accept these files.");
        }
        byte[] buffer = new byte[65536];
        int count = 0;
        for (var item : items) {
            try (var source = item.source.open()) {
                if (source == null) throw new FileNotFoundException();
                long remaining = item.size;
                while (remaining > 0) {
                    int n = source.read(buffer, 0, (int)Math.min(buffer.length, remaining));
                    if (n < 0) throw new EOFException();
                    out.write(buffer, 0, n);
                    remaining -= n;
                }
                out.flush();
            }
            if (!"saved".equals(receive(in).getString("Status"))) throw new IOException("File not saved.");
            saved.accept(++count);
        }
    }
}
