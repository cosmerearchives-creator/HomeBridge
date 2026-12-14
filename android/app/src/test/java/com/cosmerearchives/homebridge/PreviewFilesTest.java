package com.cosmerearchives.homebridge;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.nio.file.Files;
import java.util.List;
import static org.junit.Assert.*;

public class PreviewFilesTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void directPublicPhotosOnly() throws Exception {
        var dir = folder.getRoot().toPath();
        var photo = folder.newFile("IMG.JPG").toPath();
        folder.newFile(".secret.jpg");
        folder.newFile("video.mp4");
        folder.newFolder("folder.png");
        Files.createSymbolicLink(dir.resolve("link.jpg"), photo);
        assertEquals(List.of(photo), PreviewFiles.covers(dir, () -> false));
        folder.newFile(".nomedia");
        assertTrue(PreviewFiles.covers(dir, () -> false).isEmpty());
    }

    @Test public void limitsAndCancellation() throws Exception {
        var dir = folder.getRoot().toPath();
        for (int i=0; i<10; i++) folder.newFile(i + ".heic");
        assertEquals(3, PreviewFiles.covers(dir, () -> false).size());
        assertTrue(PreviewFiles.covers(dir, () -> true).isEmpty());
        assertTrue(PreviewFiles.video("mp4"));
        assertFalse(PreviewFiles.video("mp3"));
    }
}
