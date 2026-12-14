package com.cosmerearchives.homebridge;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

final class PhoneFiles {
    private PhoneFiles() {}

    static boolean archive(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".zip") || lower.endsWith(".rar") || lower.endsWith(".7z");
    }

    static Path child(Path parent, String name) throws IOException {
        if (name.isBlank() || name.equals(".") || name.equals("..") || name.indexOf('/') >= 0
            || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0 || name.chars().anyMatch(Character::isISOControl))
            throw new IOException("Invalid file or folder name.");
        return parent.resolve(name);
    }

    static Path checked(Path root, Path path) throws IOException {
        Path normalized = path.normalize();
        if (!normalized.startsWith(root) || !normalized.equals(path)) throw new IOException("Outside phone storage.");
        Path current = root;
        for (Path part : root.relativize(path)) {
            current = current.resolve(part);
            if (Files.isSymbolicLink(current)) throw new IOException("Links are not supported.");
        }
        return path;
    }

    static Path unused(Path folder, String name) throws IOException {
        Path target = child(folder, name);
        if (Files.exists(target, NOFOLLOW_LINKS)) throw new IOException(name + " already exists. Choose another name.");
        return target;
    }

    static void transfer(Path root, Path from, Path folder, boolean cut) throws IOException {
        checked(root, from);
        checked(root, folder);
        if (folder.startsWith(from)) throw new IOException("Cannot paste a folder into itself.");
        Path target = unused(folder, from.getFileName().toString());
        if (cut) { Files.move(from, target); return; }
        Files.walkFileTree(from, new SimpleFileVisitor<Path>() {
            private Path destination(Path file) throws IOException {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                return checked(root, target.resolve(from.relativize(file)));
            }
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectory(destination(dir));
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (!attrs.isRegularFile()) throw new IOException("Cannot copy links or special files.");
                Files.copy(file, destination(file), NOFOLLOW_LINKS);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    static void delete(Path root, Path item) throws IOException {
        checked(root, item);
        if (root.equals(item)) throw new IOException("Cannot delete phone storage.");
        Files.walkFileTree(item, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path dir, IOException error) throws IOException {
                if (error != null) throw error;
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
