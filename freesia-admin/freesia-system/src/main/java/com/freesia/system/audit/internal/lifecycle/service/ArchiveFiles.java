package com.freesia.system.audit.internal.lifecycle.service;

import com.freesia.system.audit.api.Creator;
import com.freesia.system.audit.api.OperationAudits;
import com.freesia.system.audit.api.ArchiveStorage;
import com.freesia.system.audit.api.AuditAuthority;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.audit.internal.lifecycle.dto.ArchiveError;
import com.freesia.system.audit.internal.lifecycle.dto.Archives.ArchiveJob;
import com.freesia.system.audit.internal.lifecycle.dto.Archives.ArchiveVolume;
import com.freesia.system.audit.internal.lifecycle.mapper.ArchiveWrites;
import com.freesia.system.audit.internal.lifecycle.query.ArchiveQueries;
import com.freesia.system.audit.internal.management.dto.LogRecord;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.zip.*;

/** One bounded volume at a time. A digest only becomes authoritative after a complete storage read-back. */
@Component
final class ArchiveFiles {
    private final GlobalResourceAccess grants;
    private final AuditAuthority authority;
    private final ArchiveStorage storage;
    private final ArchiveWrites writes;
    private final ArchiveQueries queries;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final OperationAudits operations;

    ArchiveFiles(ArchiveStorage storage, ArchiveWrites writes, ArchiveQueries queries, JsonMapper json,
                 PlatformTransactionManager manager, GlobalResourceAccess grants, AuditAuthority authority,
                 OperationAudits operations) {
        this.operations = operations;
        this.authority = authority;
        this.grants = grants;
        this.storage = storage; this.writes = writes; this.queries = queries; this.json = json;
        tx = new TransactionTemplate(manager);
    }
    private record Manifest(int version, UUID archiveId, String kind, int part, String startInclusive,
                            String endExclusive, int records, String logsSha256) {}
    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    private byte[] encode(ArchiveJob job, int part, List<LogRecord.Detail> rows) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var content = digest();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry("logs.jsonl"));
            for (var row : rows) {
                var at = row.summary().createTime();
                if (at.isBefore(job.startAt()) || !at.isBefore(job.endAt())) throw ArchiveError.INTEGRITY.error();
                byte[] line = json.writeValueAsBytes(row);
                content.update(line); content.update((byte) '\n');
                zip.write(line); zip.write('\n');
            }
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(json.writeValueAsBytes(new Manifest(1, job.id(), job.kind(), part, job.startAt().toString(),
                    job.endAt().toString(), rows.size(), HexFormat.of().formatHex(content.digest()))));
            zip.closeEntry();
        }
        return bytes.toByteArray();
    }
    private void authorize(ArchiveJob job) {
        var actor = job.retryActor() != null ? job.retryActor() : job.actorId();
        if (actor != null) {
            grants.stabilizeGrants();
            grants.requirePermission(actor, job.type().permission("query"));
            grants.requirePermission(actor, job.type().permission("archive"));
            if (job.retryActor() != null) {
                grants.requirePermission(actor, "system:log:archive:query");
                grants.requirePermission(actor, "system:log:archive:retry");
            }
        }
        var policy = queries.policy(true);
        if (!job.configId().equals(policy.configId()) || storage.enabled(job.configId()) == null
                || (actor == null && (!policy.cleanupEnabled() || !policy.autoArchive())))
            throw ArchiveError.DESTINATION.error();
    }
    void store(ArchiveJob job, UUID lease, List<LogRecord.Detail> rows) throws IOException {
        int part = queries.nextPart(job.id());
        byte[] data = encode(job, part, rows);
        var ids = rows.stream().map(r -> r.summary().id()).toList();
        var creator = job.retryActor() != null ? Creator.forActor(authority, job.retryActor())
                : job.actorId() == null ? Creator.SYSTEM : new Creator(job.actorId(), job.username());
        UUID object = tx.execute(status -> {
            authorize(job);
            return storage.start(job.configId(), creator);
        });
        try {
            storage.upload(object, data);
            if (!Arrays.equals(data, storage.read(object, data.length))) throw ArchiveError.INTEGRITY.error();
            var volume = new ArchiveVolume(object, job.id(), part, rows.size(), data.length,
                    HexFormat.of().formatHex(digest().digest(data)), true);
            tx.executeWithoutResult(status -> {
                authorize(job);
                if (writes.advance(job.id(), lease, ids.size(), data.length) != 1) throw ArchiveError.BUSY.error();
                storage.register(object, data.length);
                if (writes.register(volume, creator) != 1) throw ArchiveError.INTEGRITY.error();
                if (writes.cover(job.kind(), object, ids, creator) != ids.size()) throw ArchiveError.INTEGRITY.error();
            });
        } catch (IOException | RuntimeException failure) {
            // Discard may only claim WRITING objects, never a successful or ambiguous READY commit.
            try { storage.discard(object); } catch (RuntimeException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }
    byte[] verified(ArchiveVolume volume) {
        try {
            var data = storage.read(volume.objectId(), volume.sizeBytes());
            if (volume.sha256().equals(HexFormat.of().formatHex(digest().digest(data)))) return data;
        } catch (IOException | RuntimeException unavailable) {
            // Temporary storage outage is not proof that the archive is corrupt. Fail closed and retry later.
            throw ArchiveError.INTEGRITY.error();
        }
        tx.executeWithoutResult(status -> {
            queries.policy(true);
            if (writes.invalidate(volume.objectId()) == 1) {
                // Earlier cleanup may already have removed some or all of the volume's online rows.
                int remaining = queries.coverage(volume.objectId());
                if (writes.uncover(volume.objectId()) != remaining || writes.damaged(volume) != 1)
                    throw ArchiveError.INTEGRITY.error();
                var job = queries.job(volume.archiveId());
                operations.inTransaction(ArchiveAudit.system(job.type().permission("archive-damaged"),
                        job.id(), "ARCHIVE_INTEGRITY", UUID.randomUUID()), ArchiveAudit.snapshot(job, volume));
            }
        });
        throw ArchiveError.INTEGRITY.error();
    }
}
