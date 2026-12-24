package com.freesia.system.file.internal.storage.service;

import com.freesia.system.audit.api.Creator;
import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.storage.dto.Location;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import com.freesia.system.file.internal.storage.mapper.StorageWrites;
import com.freesia.system.file.internal.storage.query.StorageQueries;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public final class ObjectsOnStorage {
    private final Map<Integer, Storage> clients;
    private final StorageQueries queries;
    private final StorageWrites writes;

    public ObjectsOnStorage(List<Storage> clients, StorageQueries queries, StorageWrites writes) {
        this.clients = clients.stream().collect(Collectors.toUnmodifiableMap(Storage::type, Function.identity()));
        this.queries = queries; this.writes = writes;
    }
    Set<Integer> types() { return clients.keySet(); }
    public Storage client(int storage) {
        var client = clients.get(storage);
        if (client == null) throw FileError.INVALID.error();
        return client;
    }
    public boolean writable(Location location) {
        Storage storage = clients.get(location.storage());
        return storage != null && storage.writable(location);
    }
    public StoredObject start(Location location, String purpose) {
        return start(queries.allocate(), location, purpose);
    }
    public StoredObject start(UUID id, Location location, String purpose) {
        return start(id, location, purpose, Creator.current());
    }
    StoredObject start(UUID id, Location location, String purpose, Creator creator) {
        var object = new StoredObject(id, location);
        if (writes.start(object.id(), location.revisionId(), purpose, creator) != 1) {
            throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
        }
        return object;
    }
    public void transition(UUID id, String previous, String state) {
        if (writes.transition(id, previous, state) != 1) throw FileError.BUSY.error();
    }
    public void discard(StoredObject object) {
        // Claim only unregistered data. A committed READY object must never be removed by compensation.
        transition(object.id(), "WRITING", "CLEANUP");
        remove(object);
        transition(object.id(), "CLEANUP", "DELETED");
    }
    public void remove(StoredObject object) {
        try { client(object.location().storage()).remove(object); }
        catch (IOException | RuntimeException ex) { throw FileError.CLEANUP.error(); }
    }
    public void probe(StoredObject object) {
        Storage client = client(object.location().storage());
        byte[] expected = object.id().toString().getBytes(StandardCharsets.US_ASCII);
        FileError stage = FileError.WRITE;
        try {
            client.put(object, new ByteArrayInputStream(expected));
            stage = FileError.READ;
            try (var input = client.open(object, expected.length)) {
                if (!Arrays.equals(expected, input.readNBytes(expected.length + 1))) throw FileError.READ.error();
            }
        } catch (IOException | RuntimeException ex) {
            // An adapter reports connection/identity rejection only before dispatching any write.
            if (stage == FileError.WRITE && ex instanceof ApiException api && (api.errorCode() == FileError.CONNECT
                    || api.errorCode() == FileError.AUTH || api.errorCode() == FileError.HOST || api.errorCode() == FileError.SECRET)) {
                transition(object.id(), "WRITING", "DELETED");
                throw api;
            }
            try {
                discard(object);
            } catch (RuntimeException cleanup) {
                throw (stage == FileError.WRITE ? FileError.WRITE_CLEANUP : FileError.READ_CLEANUP).error();
            }
            throw (stage == FileError.WRITE ? FileError.PROBE_WRITE : FileError.PROBE_READ).error();
        }
        try { discard(object); }
        catch (ApiException cleanup) {
            if (cleanup.errorCode() == FileError.CLEANUP) throw FileError.PROBE_CLEANUP.error();
            throw cleanup;
        }
    }
}
