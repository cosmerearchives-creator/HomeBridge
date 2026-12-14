package com.cosmerearchives.homebridge;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;

final class PreviewFiles {
    static boolean photo(String ext) {
        return switch (ext) {
            case "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bmp" -> true;
            default -> false;
        };
    }

    static boolean video(String ext) {
        return switch (ext) {
            case "mp4", "m4v", "mov", "mkv", "webm", "3gp", "3gpp", "avi", "ts", "mpeg", "mpg" -> true;
            default -> false;
        };
    }

    // Bound the work even for large camera folders. Never traverse subfolders.
    static List<Path> covers(Path dir, BooleanSupplier cancelled) throws IOException {
        var result = new ArrayList<Path>();
        if (dir.getFileName().toString().startsWith(".") || Files.isSymbolicLink(dir)
                || !Files.notExists(dir.resolve(".nomedia"), LinkOption.NOFOLLOW_LINKS)) return result;
        try (var entries = Files.newDirectoryStream(dir)) {
            int scanned = 0;
            for (Path entry : entries) {
                if (cancelled.getAsBoolean() || ++scanned > 128) break;
                String name = entry.getFileName().toString();
                int dot = name.lastIndexOf('.');
                if (dot <= 0 || name.startsWith(".") || !photo(name.substring(dot + 1).toLowerCase(Locale.ROOT))) continue;
                if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) result.add(entry);
                if (result.size() == 3) break;
            }
        }
        return result;
    }
}
