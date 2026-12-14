package com.freesia.system.file.internal.storage.service;

import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.storage.dto.Location;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.Channels;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

@Component
final class LocalStorage implements Storage {
    private final Path root;
    LocalStorage(@Value("${freesia.file.root:${user.home}/.freesia/files}") String root) {
        if (root.isBlank()) throw new IllegalArgumentException("A private storage root is required");
        this.root = Path.of(root).toAbsolutePath().normalize();
    }
    @Override public int type() { return 10; }

    @Override public String directory(String input) {
        if (input == null || input.isBlank() || input.length() > 500 || input.contains("\\") || input.contains(":")) {
            throw FileError.INVALID.error();
        }
        for (String part : input.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..") || part.chars().anyMatch(Character::isISOControl)) {
                throw FileError.INVALID.error();
            }
        }
        return input;
    }

    @Override public boolean writable(Location location) {
        String basePath = location.basePath();
        Path current = root;
        if (Files.notExists(current, NOFOLLOW_LINKS)) {
            // A private root may be created on the first upload, not while checking availability.
            do { current = current.getParent(); }
            while (current != null && Files.notExists(current, NOFOLLOW_LINKS));
            return current != null && Files.isDirectory(current) && Files.isExecutable(current) && Files.isWritable(current);
        }
        if (!Files.isDirectory(current) || !Files.isExecutable(current)) return false;
        for (String part : directory(basePath).split("/")) {
            Path child = current.resolve(part);
            if (Files.notExists(child, NOFOLLOW_LINKS)) break;
            if (!Files.isDirectory(child, NOFOLLOW_LINKS) || !Files.isExecutable(child)) return false;
            current = child;
        }
        return Files.isWritable(current);
    }

    // Root is an operator-controlled private volume. Never interpret a browser file name as a path.
    private Path path(StoredObject object, boolean create) throws IOException {
        if (create) {
            if (root.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.createDirectories(root, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            } else Files.createDirectories(root);
        }
        Path current = root.toRealPath();
        for (String part : directory(object.location().basePath()).split("/")) {
            current = current.resolve(part);
            if (create && Files.notExists(current, NOFOLLOW_LINKS)) {
                try { Files.createDirectory(current); }
                catch (FileAlreadyExistsException raced) { /* another writer; verify below */ }
            }
            if (!Files.isDirectory(current, NOFOLLOW_LINKS)) throw new IOException("Invalid storage directory");
        }
        return current.resolve(object.id().toString());
    }

    @Override public void put(StoredObject object, InputStream content) throws IOException {
        long written;
        try (var out = Files.newOutputStream(path(object, true), StandardOpenOption.CREATE_NEW, NOFOLLOW_LINKS)) {
            written = content.transferTo(out);
        }
        // An unlinked file can still accept writes on an open descriptor. Verify the final location.
        var saved = Files.readAttributes(path(object, false), BasicFileAttributes.class, NOFOLLOW_LINKS);
        if (!saved.isRegularFile() || saved.size() != written) throw new IOException("Incomplete upload");
    }
    @Override public InputStream open(StoredObject object, long expectedSize) throws IOException {
        Path file = path(object, false);
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw new IOException("Object not found");
        var channel = Files.newByteChannel(file, StandardOpenOption.READ, NOFOLLOW_LINKS);
        try {
            if (channel.size() != expectedSize) throw new IOException("Object size changed");
            return Channels.newInputStream(channel);
        } catch (IOException | RuntimeException failure) {
            channel.close();
            throw failure;
        }
    }
    @Override public void remove(StoredObject object) throws IOException {
        Files.deleteIfExists(path(object, false));
    }
}
