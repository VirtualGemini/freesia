package com.freesia.system.file.internal.metadata.service;

import com.freesia.common.error.ApiException;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.file.api.AvatarFiles;
import com.freesia.system.file.api.FileAuthority;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.management.service.FileActions;
import com.freesia.system.file.internal.metadata.dto.FileView;
import com.freesia.system.file.internal.metadata.mapper.FileWrites;
import com.freesia.system.file.internal.metadata.query.FileQueries;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import com.freesia.system.file.internal.storage.query.StorageQueries;
import com.freesia.system.file.internal.storage.service.ObjectsOnStorage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.UUID;

@Component
public final class FileUploads implements AvatarFiles {
    private static final String UPLOAD = "system:file:upload";
    private final FileActions actions;
    private final FileAuthority authority;
    private final StorageQueries storage;
    private final ObjectsOnStorage objects;
    private final FileWrites writes;
    private final FileQueries queries;
    private final FileReads reads;
    private final long limit;

    FileUploads(FileActions actions, FileAuthority authority, StorageQueries storage, ObjectsOnStorage objects,
                FileWrites writes, FileQueries queries, FileReads reads, @Value("${freesia.file.max-size:100MB}") DataSize limit) {
        this.actions = actions; this.authority = authority; this.storage = storage; this.objects = objects;
        this.writes = writes; this.queries = queries; this.reads = reads; this.limit = limit.toBytes();
    }
    public FileView save(String token, String name, InputStream input, long length) {
        return upload(actions.actor(token), token, name, input, length, null);
    }
    @Override public boolean available() { return limit > 0 && storage.current().filter(objects::writable).isPresent(); }
    @Override public boolean unconfirmed(RuntimeException failure) { return FileError.unconfirmed(failure); }
    @Override public InputStream openAvatar(UUID fileId) {
        return reads.open(queries.avatar(fileId));
    }
    @Override public UUID saveAvatar(UUID uploader, InputStream png, long length, Binding binding) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Avatar transfer requires a completed caller transaction");
        }
        return upload(uploader, null, "avatar.png", png, length, Objects.requireNonNull(binding)).id();
    }
    static void validateName(String name) {
        if (name == null || name.isBlank() || name.length() > 255 || name.contains("/") || name.contains("\\")
                    || name.chars().anyMatch(Character::isISOControl)) throw FileError.UPLOAD_INVALID.error();
    }
    private void requireUpload(UUID actor, boolean avatar) {
        if (avatar) authority.activeOrganization(actor);
        else authority.require(actor, UPLOAD);
    }

    private FileView upload(UUID actor, String token, String name, InputStream input, long length, Binding binding) {
        boolean avatar = binding != null;
        String action = avatar ? "account:avatar:save" : UPLOAD;
        StoredObject object;
        UUID id;
        UploadBody body;
        try {
            validateName(name);
            body = new UploadBody(input, avatar ? Math.min(limit, AvatarImage.MAX_BYTES) : limit, length);
            var target = actions.inspect(() -> {
                requireUpload(actor, avatar);
                return storage.current().orElseThrow(FileError.NO_TARGET::error);
            });
            if (!objects.writable(target)) throw FileError.NO_TARGET.error();
            id = storage.allocate();
            object = actions.inspect(() -> {
                // Readiness is checked outside the lock. Recheck current grants before any bytes are written.
                requireUpload(actor, avatar);
                if (!target.equals(storage.current().orElseThrow(FileError.NO_TARGET::error))) throw FileError.BUSY.error();
                return objects.start(target, avatar ? "AVATAR" : "FILE", actions.creator(actor));
            });
        } catch (RuntimeException failure) {
            actions.failed(actor, action, null, failure);
            throw failure;
        }
        String type;
        long size;
        try {
            type = body.contentType(name);
            var client = objects.client(object.location().storage());
            client.put(object, body);
            size = body.verifiedSize(length);
            if (avatar) {
                if (!"image/png".equals(type)) throw FileError.UPLOAD_INVALID.error();
                try (var content = client.open(object, size)) { AvatarImage.verify(content, size); }
            }
        } catch (IOException | RuntimeException failure) {
            var rejected = failure instanceof ApiException api ? api : FileError.WRITE.error();
            actions.failed(actor, action, id, rejected);
            discard(actor, object);
            if (rejected.errorCode() == FileError.INVALID || rejected.errorCode() == FileError.UPLOAD_INVALID) {
                throw (avatar ? FileError.AVATAR_INVALID : FileError.UPLOAD_INVALID).error();
            }
            throw FileError.uploadFailure(rejected);
        }
        try {
            return actions.change(actor, action, id, () -> {
                // The transfer can outlive a session or an assignment. Take the ownership snapshot
                // at registration under the grants lock. The IAM avatar binder rechecks its own session.
                if (!avatar) authority.recheckAfterTransfer(token, actor);
                var scope = avatar ? null : authority.require(actor, UPLOAD);
                UUID organization = avatar ? authority.activeOrganization(actor) : scope.organization();
                if (writes.ready(object.id(), size, type) != 1) throw FileError.BUSY.error();
                if (writes.register(id, object.id(), name, actor, organization) != 1) {
                    throw new ApiException(CommonErrorCode.SERVICE_UNAVAILABLE);
                }
                if (avatar) {
                    var result = queries.avatar(id).file();
                    binding.bind(id);
                    return result;
                }
                return queries.get(id, scope).file();
            });
        } catch (RuntimeException failure) {
            if (!FileError.unconfirmed(failure)) discard(actor, object);
            throw failure;
        }
    }

    void discard(UUID actor, StoredObject object) {
        try {
            objects.discard(object);
        } catch (RuntimeException failure) {
            // The original rejection is audited against the file. Keep a separate, safe recovery
            // signal against the unregistered object even if the cleanup ledger could not be updated.
            var incomplete = FileError.CLEANUP.error();
            actions.failed(actor, "file:object:cleanup", object.id(), incomplete);
            throw incomplete;
        }
    }
}
