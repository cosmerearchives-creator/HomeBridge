package com.cosmerearchives.homebridge;

import java.io.IOException;
import java.nio.file.*;
import org.junit.*;
import static org.junit.Assert.*;

public class PhoneFilesTest {
    private Path root;
    @Before public void setup() throws Exception { root = Files.createTempDirectory("hb-files"); }
    @After public void cleanup() throws Exception { PhoneFiles.delete(root.getParent(), root); }

    @Test public void rejectsEscapesAndInvalidNames() throws Exception {
        for (String name : new String[]{"../secret", "a/../../escape", "/abs", "C:/temp", "a\\..\\bad", "//host", ".", "", "a//b"})
            assertThrows(IOException.class, () -> ArchiveExtractor.resolve(root, name));
        assertEquals(root.resolve("nested/α.txt"), ArchiveExtractor.resolve(root, "./nested/α.txt"));
        assertTrue(PhoneFiles.archive("photos.RAR"));
        assertFalse(PhoneFiles.archive("something.rar.txt"));
    }

    @Test public void copiesNestedFilesMovesAndProtectsExistingData() throws Exception {
        Path src = Files.createDirectory(root.resolve("src"));
        Path sub = Files.createDirectory(src.resolve("nested"));
        Path file = Files.write(sub.resolve("note"), "original".getBytes());
        Path dest = Files.createDirectory(root.resolve("dest"));
        PhoneFiles.transfer(root, src, dest, false);
        assertEquals("original", new String(Files.readAllBytes(dest.resolve("src/nested/note"))));
        assertThrows(IOException.class, () -> PhoneFiles.transfer(root, src, dest, false));
        assertThrows(IOException.class, () -> PhoneFiles.transfer(root, src, sub, false));
        PhoneFiles.transfer(root, file, dest, true);
        assertFalse(Files.exists(file));
        assertEquals("original", new String(Files.readAllBytes(dest.resolve("note"))));
        assertThrows(IOException.class, () -> PhoneFiles.delete(root, root));
    }

    @Test public void blocksLinksAndExistingExtractionFolders() throws Exception {
        Path folder = Files.createDirectory(root.resolve("existing"));
        Path link = root.resolve("link");
        try { Files.createSymbolicLink(link, folder); }
        catch (UnsupportedOperationException | FileSystemException unavailable) { Assume.assumeNoException(unavailable); }
        assertThrows(IOException.class, () -> PhoneFiles.checked(root, link.resolve("inside")));
        assertThrows(FileAlreadyExistsException.class, () -> ArchiveExtractor.extract(root.resolve("test.zip"), folder, s -> {}));
        assertTrue(Files.exists(folder));
    }
}
