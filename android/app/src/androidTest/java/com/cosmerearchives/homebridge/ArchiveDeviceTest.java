package com.cosmerearchives.homebridge;

import java.nio.file.*;
import java.util.Base64;
import junit.framework.TestCase;

public class ArchiveDeviceTest extends TestCase {
    // Each sample stores the text HomeBridge at folder/sample.txt.
    public void testZip() throws Exception {
        unpack("zip", "UEsDBBQAAAAIAIwAjl11HEugDAAAAAoAAAARAAAAZm9sZGVyL3NhbXBsZS50eHTzyM9NdSrKTElPBQBQSwECFAMUAAAACACMAI5ddRxLoAwAAAAKAAAAEQAAAAAAAAAAAAAAgAEAAAAAZm9sZGVyL3NhbXBsZS50eHRQSwUGAAAAAAEAAQA/AAAAOwAAAAAA");
    }
    public void testRar() throws Exception {
        unpack("rar", "UmFyIRoHAM+QcwAADQAAAAAAAAAE+3QAgDEACgAAAAoAAAADdRxLoAAAIVoUMBEApIEAAGZvbGRlci9zYW1wbGUudHh0SG9tZUJyaWRnZQSwewAABwA=");
    }
    public void testSevenZip() throws Exception {
        unpack("7z", "N3q8ryccAAOdPjiNFQAAAAAAAABWAAAAAAAAAG37Q64AJBvJpmh13JYEe9v3FsH//3SEAAABBAYAAQkVAAcLAQABIwMBAQVdAACAAAwKAAgKAXUcS6AAAAUBESUAZgBvAGwAZABlAHIALwBzAGEAbQBwAGwAZQAuAHQAeAB0AAAAFQYBACCApIEAAA==");
    }
    private void unpack(String ext, String data) throws Exception {
        Path dir = Files.createTempDirectory("hb-archive");
        try {
            Path input = Files.write(dir.resolve("sample." + ext), Base64.getDecoder().decode(data));
            Path destination = dir.resolve("output");
            ArchiveExtractor.extract(input, destination, message -> {});
            assertEquals("HomeBridge", new String(Files.readAllBytes(destination.resolve("folder/sample.txt")), "UTF-8"));
        } finally { PhoneFiles.delete(dir.getParent(), dir); }
    }
}
