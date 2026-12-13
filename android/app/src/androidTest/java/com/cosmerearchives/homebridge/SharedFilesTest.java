package com.cosmerearchives.homebridge;

import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import java.util.ArrayList;
import java.util.List;
import junit.framework.TestCase;

public class SharedFilesTest extends TestCase {
    private final Uri first = Uri.parse("content://photos/1");
    private final Uri second = Uri.parse("content://photos/2");

    public void testSingleStreamAndPickerResult() {
        assertEquals(List.of(first), SharedFiles.read(new Intent(Intent.ACTION_SEND)
            .putExtra(Intent.EXTRA_STREAM, first)));
        assertEquals(List.of(second), SharedFiles.read(new Intent().setData(second)));
    }

    public void testMultipleStreamsKeepOrderAndRemoveDuplicates() {
        var intent = new Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(
            Intent.EXTRA_STREAM, new ArrayList<>(List.of(second, first, second)));
        assertEquals(List.of(second, first), SharedFiles.read(intent));
    }

    public void testClipDataAndMirroredStream() {
        var intent = new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, first);
        intent.setClipData(ClipData.newRawUri("file", first));
        assertEquals(List.of(first), SharedFiles.read(intent));
    }

    public void testRejectTextAndUnsafeBatch() {
        assertTrue(SharedFiles.read(new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "hello")).isEmpty());
        var intent = new Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(
            Intent.EXTRA_STREAM, new ArrayList<>(List.of(first, Uri.parse("file:///private"))));
        assertTrue(SharedFiles.read(intent).isEmpty());
    }
}
