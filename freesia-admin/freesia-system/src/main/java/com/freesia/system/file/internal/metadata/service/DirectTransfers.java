package com.freesia.system.file.internal.metadata.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.file.api.FileAuthority;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.management.service.FileActions;
import com.freesia.system.file.internal.metadata.dto.DirectUploadRequest;
import com.freesia.system.file.internal.metadata.dto.DirectUploadTicket;
import com.freesia.system.file.internal.metadata.dto.FileView;
import com.freesia.system.file.internal.metadata.mapper.FileWrites;
import com.freesia.system.file.internal.metadata.query.FileQueries;
import com.freesia.system.file.internal.storage.dto.Location;
import com.freesia.system.file.internal.storage.dto.SignedLink;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import com.freesia.system.file.internal.storage.query.StorageQueries;
import com.freesia.system.file.internal.storage.service.ObjectsOnStorage;
import com.freesia.system.file.internal.storage.service.S3Storage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Component
public final class DirectTransfers {
    private static final String UPLOAD = "system:file:upload";
    private static final String DOWNLOAD = "system:file:download";
    private final FileActions actions;
    private final FileAuthority authority;
    private final StorageQueries storage;
    private final ObjectsOnStorage objects;
    private final FileQueries files;
    private final FileWrites writes;
    private final FileUploads uploads;
    private final S3Storage s3;
    private final long limit;
    private final Duration ttl;

    DirectTransfers(FileActions actions, FileAuthority authority, StorageQueries storage, ObjectsOnStorage objects,
                    FileQueries files, FileWrites writes, FileUploads uploads, S3Storage s3,
                    @Value("${freesia.file.max-size:100MB}") DataSize limit,
                    @Value("${freesia.file.signature-seconds:1800}") int seconds) {
        this.actions = actions; this.authority = authority; this.storage = storage; this.objects = objects;
        this.files = files; this.writes = writes; this.uploads = uploads; this.s3 = s3; this.limit = limit.toBytes();
        if (seconds < 1 || seconds > 604800) throw new IllegalArgumentException("Invalid storage signature duration");
        this.ttl = Duration.ofSeconds(seconds);
    }

    public boolean available(String token) {
        UUID actor = actions.actor(token);
        return actions.inspect(() -> {
            authority.require(actor, UPLOAD);
            return limit > 0 && storage.current().filter(l -> l.storage() == 20).isPresent();
        });
    }
    public SignedLink download(String token, UUID id) {
        UUID actor = actions.actor(token);
        return actions.change(actor, DOWNLOAD, id, () -> {
            var entry = files.get(id, authority.require(actor, DOWNLOAD));
            if (entry.file().storage() != 20 || !entry.file().state().equals("READY")) throw FileError.MISSING.error();
            return s3.signDownload(entry.object(), entry.file().name(), ttl);
        });
    }
    public DirectUploadTicket apply(String token, DirectUploadRequest input) {
        UUID actor = actions.actor(token);
        UUID id = storage.allocate();
        return actions.change(actor, "file:direct:apply", id, () -> {
            authority.require(actor, UPLOAD);
            FileUploads.validateName(input.name());
            if (input.size() <= 0) throw FileError.UPLOAD_INVALID.error();
            if (input.size() > limit) throw new ApiException(CommonErrorCode.PAYLOAD_TOO_LARGE);
            Location target = storage.current().filter(l -> l.storage() == 20).orElseThrow(FileError.NO_TARGET::error);
            var stage = objects.start(id, target, "DIRECT", actions.creator(actor));
            var link = s3.signUpload(stage, input.size(), ttl);
            if (writes.reserve(id, actor, input.name(), input.size(), link.expiresAt()) != 1) {
                throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
            }
            // Keep this temporary key reserved until its signed PUT expires, including after a successful copy.
            objects.transition(id, "WRITING", "CLEANUP");
            return new DirectUploadTicket(id, link.url(), link.expiresAt());
        });
    }
    private void requireCurrent(FileQueries.Pending request) {
        if (!request.expiresAt().isAfter(Instant.now())) throw FileError.EXPIRED.error();
        if (request.size() > limit) throw new ApiException(CommonErrorCode.PAYLOAD_TOO_LARGE);
        var target = storage.current().orElseThrow(FileError.NO_TARGET::error);
        if (!target.equals(request.object().location())) throw FileError.BUSY.error();
    }
    private record Attempt(FileQueries.Pending pending, StoredObject copy, UUID fileId, FileView completed) {}
    private record Registration(FileView file, boolean won) {}
    public FileView complete(String token, UUID id) {
        UUID actor = actions.actor(token);
        Attempt attempt;
        try {
            attempt = actions.inspect(() -> {
                var scope = authority.require(actor, UPLOAD);
                var pending = files.direct(id, actor);
                if (pending.file() != null) return new Attempt(pending, null, null, files.get(pending.file(), scope).file());
                requireCurrent(pending);
                var copy = objects.start(pending.object().location(), "FILE", actions.creator(actor));
                return new Attempt(pending, copy, storage.allocate(), null);
            });
        } catch (RuntimeException failure) {
            actions.failed(actor, "file:direct:complete", id, failure);
            throw failure;
        }
        if (attempt.completed() != null) return attempt.completed();
        var copy = attempt.copy();
        var pending = attempt.pending();
        long size;
        String type;
        try {
            size = s3.promote(pending.object(), copy, pending.size(), limit);
            try (var stream = s3.open(copy, size)) {
                type = new UploadBody(stream, limit, size).contentType(pending.name());
            }
        } catch (IOException | RuntimeException failure) {
            var rejected = failure instanceof ApiException api ? api : FileError.READ.error();
            actions.failed(actor, "file:direct:complete", id, rejected);
            uploads.discard(actor, copy);
            throw FileError.uploadFailure(rejected);
        }
        // Concurrent completions use different destinations. Only the winner's copy can become readable.
        UUID fileId = attempt.fileId();
        Registration result;
        try {
            result = actions.changeOnce(actor, UPLOAD, fileId, () -> {
                authority.recheckAfterTransfer(token, actor);
                var scope = authority.require(actor, UPLOAD);
                var current = files.direct(id, actor);
                if (current.file() != null) return new Registration(files.get(current.file(), scope).file(), false);
                requireCurrent(current);
                if (writes.ready(copy.id(), size, type) != 1
                        || writes.register(fileId, copy.id(), pending.name(), actor, scope.organization()) != 1
                        || writes.complete(id, actor, fileId) != 1) throw FileError.BUSY.error();
                return new Registration(files.get(fileId, scope).file(), true);
            }, Registration::won);
        } catch (RuntimeException failure) {
            if (!FileError.unconfirmed(failure)) uploads.discard(actor, copy);
            throw failure;
        }
        if (!result.won()) uploads.discard(actor, copy);
        return result.file();
    }
}
