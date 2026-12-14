package com.freesia.system.file.internal.metadata.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.file.api.FileAuthority;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.management.service.FileActions;
import com.freesia.system.file.internal.metadata.mapper.FileWrites;
import com.freesia.system.file.internal.metadata.query.FileQueries;
import com.freesia.system.file.internal.storage.service.ObjectsOnStorage;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
public final class ManageFiles {
    private static final String PUBLISH = "system:file:publish";
    private static final String DELETE = "system:file:delete";
    private final FileActions actions;
    private final FileAuthority authority;
    private final FileQueries files;
    private final FileWrites writes;
    private final ObjectsOnStorage objects;

    ManageFiles(FileActions actions, FileAuthority authority, FileQueries files, FileWrites writes, ObjectsOnStorage objects) {
        this.actions = actions; this.authority = authority; this.files = files; this.writes = writes; this.objects = objects;
    }
    public record Visibility(UUID id, String visibility) {}
    public record Result(UUID id, boolean deleted, int code) {}

    public boolean publish(String token, Visibility input) {
        var actor = actions.actor(token);
        return actions.change(actor, PUBLISH, input.id(), () -> {
            if (input.id() == null || !("public".equals(input.visibility()) || "private".equals(input.visibility()))) {
                throw FileError.INVALID_INPUT.error();
            }
            var entry = files.get(input.id(), authority.require(actor, PUBLISH));
            if (!entry.file().state().equals("READY") || writes.visibility(input.id(), input.visibility()) != 1) {
                throw FileError.BUSY.error();
            }
            return true;
        });
    }
    public List<Result> batch(String token, List<UUID> ids) {
        if (ids.isEmpty() || ids.size() > 200 || ids.stream().anyMatch(Objects::isNull)) throw FileError.INVALID_INPUT.error();
        var actor = actions.actor(token);
        var results = new ArrayList<Result>();
        for (UUID id : new LinkedHashSet<>(ids)) {
            try { results.add(new Result(id, delete(token, actor, id), 200)); }
            catch (ApiException failure) {
                actions.logBatchFailure(id, failure);
                results.add(new Result(id, false, failure.errorCode().code()));
            }
        }
        return results;
    }
    public boolean delete(String token, UUID id) { return delete(token, actions.actor(token), id); }
    private boolean delete(String token, UUID actor, UUID id) {
        // The reservation is the authorization point. It hides the bytes before external removal;
        // a rejected final audit leaves a visible, retryable tombstone, never a readable phantom.
        FileQueries.Entry entry;
        try {
            entry = actions.inspect(() -> {
                // A batch can span several external calls. Recheck the session for each reservation.
                if (!actor.equals(actions.actor(token))) throw FileError.INVALID_INPUT.error();
                var found = files.get(id, authority.require(actor, DELETE));
                if (found.file().state().equals("DELETING")) throw FileError.BUSY.error();
                objects.transition(found.object().id(), found.file().state(), "DELETING");
                return found;
            });
        } catch (RuntimeException denied) {
            actions.failed(actor, DELETE, id, denied);
            throw denied;
        }
        var objectId = entry.object().id();
        try {
            objects.remove(entry.object());
        } catch (ApiException rejected) {
            actions.failed(actor, DELETE, id, rejected);
            objects.transition(objectId, "DELETING", "DELETE_FAILED");
            throw rejected;
        }
        try {
            return actions.change(actor, DELETE, id, () -> {
                objects.transition(objectId, "DELETING", "DELETED");
                if (writes.deleted(id) != 1) throw FileError.BUSY.error();
                return true;
            });
        } catch (RuntimeException failure) {
            if (!(failure instanceof ApiException api && api.errorCode() == FileError.UNCERTAIN)) {
                objects.transition(objectId, "DELETING", "DELETE_FAILED");
            }
            throw failure;
        }
    }
}
