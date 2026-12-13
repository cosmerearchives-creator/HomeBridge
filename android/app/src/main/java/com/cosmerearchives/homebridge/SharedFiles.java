package com.cosmerearchives.homebridge;

import android.content.Intent;
import android.net.Uri;
import java.util.LinkedHashSet;
import java.util.List;

final class SharedFiles {
    private SharedFiles() {}

    // Android can mirror EXTRA_STREAM in ClipData. Read one representation only.
    @SuppressWarnings("deprecation")
    static List<Uri> read(Intent intent) {
        var files = new LinkedHashSet<Uri>();
        try {
            var clip = intent.getClipData();
            if (clip != null && clip.getItemCount() > 0) {
                for (int i = 0; i < clip.getItemCount(); i++)
                    files.add(clip.getItemAt(i).getUri());
            } else if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
                var streams = intent.<Uri>getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (streams != null) files.addAll(streams);
            } else if (Intent.ACTION_SEND.equals(intent.getAction())) {
                files.add(intent.getParcelableExtra(Intent.EXTRA_STREAM));
            } else {
                files.add(intent.getData());
            }
            for (Uri uri : files) {
                if (uri == null || !"content".equals(uri.getScheme())
                    || uri.getAuthority() == null || uri.getAuthority().isEmpty()) return List.of();
            }
            return List.copyOf(files);
        } catch (RuntimeException malformedIntent) {
            return List.of();
        }
    }
}
