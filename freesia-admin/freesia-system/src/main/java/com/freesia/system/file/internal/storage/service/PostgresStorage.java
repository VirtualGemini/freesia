package com.freesia.system.file.internal.storage.service;

import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.storage.dto.Location;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import com.freesia.system.file.internal.storage.mapper.ContentWrites;
import com.freesia.system.file.internal.storage.query.StorageQueries;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;

/** No cursor, connection or transaction survives a wait on the HTTP stream. */
@Component
final class PostgresStorage implements Storage {
    private static final int CHUNK = 256 * 1024;
    private final ContentWrites writes;
    private final StorageQueries queries;

    PostgresStorage(ContentWrites writes, StorageQueries queries) { this.writes = writes; this.queries = queries; }
    @Override public int type() { return 1; }
    @Override public String directory(String input) {
        if (!input.isEmpty()) throw FileError.INVALID.error();
        return "";
    }
    // The configuration and the content use the same database; no separate endpoint is required.
    @Override public boolean writable(Location location) { return location.basePath().isEmpty(); }
    @Override public void put(StoredObject object, InputStream content) throws IOException {
        // Acknowledging one row is not enough: verify the actual stored bytes and ordinal, per chunk.
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        int number = 0;
        long size = 0;
        for (;;) {
            byte[] bytes = content.readNBytes(CHUNK);
            if (bytes.length == 0) break;
            if (!Boolean.TRUE.equals(writes.append(object.id(), number++, bytes, digest.digest(bytes)))) {
                throw new IOException("Chunk not saved intact");
            }
            size += bytes.length;
        }
        // Individually committed blocks must still form the entire object at the end of the write.
        if (size > 0 && !queries.hasCompleteContent(object.id(), size, CHUNK)) {
            throw new IOException("Incomplete upload");
        }
    }
    @Override public InputStream open(StoredObject object, long expectedSize) throws IOException {
        if (!queries.hasCompleteContent(object.id(), expectedSize, CHUNK)) throw new IOException("Incomplete object");
        class Chunks extends InputStream {
            private long remaining = expectedSize;
            private int number;
            private ByteArrayInputStream current;
            private boolean fill() throws IOException {
                if (current != null && current.available() > 0) return true;
                if (remaining == 0) return false;
                byte[] bytes = queries.chunk(object.id(), number).orElseThrow(() -> new IOException("Missing chunk"));
                if (bytes.length != Math.min(remaining, CHUNK)) throw new IOException("Chunk size changed");
                remaining -= bytes.length;
                current = new ByteArrayInputStream(bytes);
                number++;
                return true;
            }
            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                Objects.checkFromIndexSize(offset, length, bytes.length);
                if (length == 0) return 0;
                return fill() ? current.read(bytes, offset, length) : -1;
            }
            @Override public int read() throws IOException { return fill() ? current.read() : -1; }
        }
        var chunks = new Chunks();
        chunks.fill();
        return chunks;
    }
    @Override public void remove(StoredObject object) throws IOException {
        writes.delete(object.id());
        // An already empty object is safe on retries. A partial delete is not.
        if (queries.hasContent(object.id())) throw new IOException("Stored content remains");
    }
}
