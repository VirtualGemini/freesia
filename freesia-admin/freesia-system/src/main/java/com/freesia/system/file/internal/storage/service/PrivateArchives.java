package com.freesia.system.file.internal.storage.service;

import com.freesia.system.audit.api.Creator;
import com.freesia.system.audit.api.ArchiveStorage;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.management.service.FileLocks;
import com.freesia.system.file.internal.storage.mapper.StorageWrites;
import com.freesia.system.file.internal.storage.query.StorageQueries;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.UUID;

/** ARCHIVE objects never receive a sys_file entry or a public download URL. */
@Component
final class PrivateArchives implements ArchiveStorage {
    private final FileLocks files;
    private final StorageQueries queries;
    private final StorageWrites writes;
    private final ObjectsOnStorage objects;

    PrivateArchives(StorageQueries queries, StorageWrites writes, ObjectsOnStorage objects, FileLocks files) {
        this.files = files;
        this.queries = queries;
        this.writes = writes;
        this.objects = objects;
    }

    public List<Destination> destinations() { return queries.archiveTargets(null); }
    public Destination enabled(UUID config) {
        if (config == null) return null;
        // Lock before the configuration row. A concurrent delete must see a newly reserved object
        // in its statement snapshot, not just wait for the row lock after evaluating NOT EXISTS.
        if (TransactionSynchronizationManager.isActualTransactionActive()) files.stabilize();
        return queries.archiveTargets(config).stream().findFirst().orElse(null);
    }
    public UUID start(UUID config, Creator creator) {
        if (enabled(config) == null) throw FileError.SETTINGS_UNAVAILABLE.error();
        return objects.start(queries.allocate(), queries.location(config), "ARCHIVE", creator).id();
    }
    public void upload(UUID id, byte[] data) throws IOException {
        var object = queries.archive(id, true);
        objects.client(object.location().storage()).put(object, new ByteArrayInputStream(data));
    }
    public byte[] read(UUID id, int length) throws IOException {
        var object = queries.archive(id, false);
        try (var input = objects.client(object.location().storage()).open(object, length)) {
            var bytes = input.readNBytes(length + 1);
            if (bytes.length != length) throw new IOException("Incomplete archive");
            return bytes;
        }
    }
    public void register(UUID object, int length) {
        if (writes.registerArchive(object, length) != 1) throw FileError.BUSY.error();
    }
    public void discard(UUID id) { objects.discard(queries.archive(id, true)); }
}
