package com.cosmerearchives.homebridge;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.function.Consumer;
import me.zhanghai.android.libarchive.Archive;
import me.zhanghai.android.libarchive.ArchiveEntry;

final class ArchiveExtractor {
    private static final long MAX_BYTES = 16L << 30;
    private ArchiveExtractor() {}

    static Path resolve(Path root, String name) throws IOException {
        if (name == null || name.length() > 4096) throw new IOException("Invalid archive path.");
        String[] parts = name.replace('\\', '/').split("/", -1);
        if (parts.length > 65) throw new IOException("Archive folders are nested too deeply.");
        Path file = root;
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty() && i == parts.length - 1) continue;
            if (part.equals(".")) continue;
            file = PhoneFiles.child(file, part);
        }
        if (file.equals(root)) throw new IOException("Empty archive path.");
        return file;
    }

    private static void directories(Path root, Path dir) throws IOException {
        Path current = root;
        for (Path part : root.relativize(dir)) {
            current = current.resolve(part);
            if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(current);
        }
    }

    static void extract(Path source, Path target, Consumer<String> progress) throws IOException {
        Files.createDirectory(target);
        boolean finished = false;
        try {
            long handle = Archive.readNew();
            try {
                Archive.readSupportFormatZip(handle);
                Archive.readSupportFormat7zip(handle);
                Archive.readSupportFormatRar(handle);
                Archive.readSupportFormatRar5(handle);
                Archive.readOpenFileName(handle, source.toString().getBytes(StandardCharsets.UTF_8), 65536);
                ByteBuffer buffer = ByteBuffer.allocate(65536);
                long left = Math.min(MAX_BYTES, Math.max(0L, target.toFile().getUsableSpace() - (32L << 20)));
                int count = 0;
                for (long entry; (entry = Archive.readNextHeader(handle)) != 0;) {
                    if (++count > 20000) throw new IOException("Archive contains over 20,000 entries.");
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    if (ArchiveEntry.isEncrypted(entry)) throw new IOException("Encrypted archives are unsupported.");
                    int type = ArchiveEntry.filetype(entry);
                    if (ArchiveEntry.hardlink(entry) != null || ArchiveEntry.symlink(entry) != null
                        || (type != ArchiveEntry.AE_IFREG && type != ArchiveEntry.AE_IFDIR))
                        throw new IOException("This archive contains links or special files.");
                    String name = ArchiveEntry.pathnameUtf8(entry);
                    if (name == null && ArchiveEntry.pathname(entry) != null)
                        name = new String(ArchiveEntry.pathname(entry), StandardCharsets.UTF_8);
                    if (type == ArchiveEntry.AE_IFDIR && ("./".equals(name) || ".".equals(name))) continue;
                    Path file = resolve(target, name);
                    directories(target, type == ArchiveEntry.AE_IFDIR ? file : file.getParent());
                    if (type == ArchiveEntry.AE_IFDIR) continue;
                    long declared = ArchiveEntry.sizeIsSet(entry) ? ArchiveEntry.size(entry) : -1;
                    if (declared > left) throw new IOException("Insufficient storage or archive exceeds 16 GiB.");
                    if (count == 1 || count % 25 == 0) progress.accept("Extracting " + file.getFileName());
                    long written = 0;
                    try (var out = Files.newOutputStream(file, StandardOpenOption.CREATE_NEW)) {
                        while (true) {
                            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                            buffer.clear();
                            Archive.readData(handle, buffer);
                            int n = buffer.position();
                            if (n == 0) break;
                            if (n > left) throw new IOException("Extraction size limit reached.");
                            out.write(buffer.array(), 0, n);
                            written += n;
                            left -= n;
                        }
                    }
                    if (declared >= 0 && written != declared) throw new IOException("Incomplete archive entry.");
                }
            } finally { Archive.free(handle); }
            finished = true;
        } finally {
            if (!finished) try { PhoneFiles.delete(target.getParent(), target); } catch (IOException ignored) {}
        }
    }
}
