package com.freesia.system.audit.api;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

/** Storage port owned by audit. Pass the creator snapshot with new objects, never storage credentials. */
public interface ArchiveStorage {
    record Destination(UUID id, String name) {}
    List<Destination> destinations();
    Destination enabled(UUID config);
    UUID start(UUID config, Creator creator);
    void upload(UUID object, byte[] data) throws IOException;
    byte[] read(UUID object, int length) throws IOException;
    void register(UUID object, int length);
    void discard(UUID object);
}
