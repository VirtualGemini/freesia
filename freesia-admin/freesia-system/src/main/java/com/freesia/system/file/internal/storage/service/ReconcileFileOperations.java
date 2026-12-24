package com.freesia.system.file.internal.storage.service;

import com.freesia.system.file.api.FileOperationRecovery;
import com.freesia.system.file.internal.management.service.FileActions;
import com.freesia.system.file.internal.storage.query.StorageQueries;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** Run only with all writers stopped. Do not infer liveness from timestamps or replay a user's deletion. */
@Component
public final class ReconcileFileOperations implements FileOperationRecovery {
    private static final String CLEAN = "file:reconcile:cleanup";
    private static final String RETRY = "file:reconcile:interrupted-delete";
    private final FileActions actions;
    private final StorageQueries queries;
    private final ObjectsOnStorage objects;

    ReconcileFileOperations(FileActions actions, StorageQueries queries, ObjectsOnStorage objects) {
        this.actions = actions;
        this.queries = queries;
        this.objects = objects;
    }

    @Override
    public Result run(UUID config) {
        long cleaned = 0, retryable = 0, failed = 0;
        UUID cursor = new UUID(0, 0);
        for (;;) {
            UUID after = cursor;
            var pending = actions.inspect(() -> {
                queries.requireDisabled(config);
                var next = queries.nextInterrupted(config, after);
                if (next != null && next.state().equals("WRITING")) {
                    objects.transition(next.object().id(), "WRITING", "CLEANUP");
                }
                return next;
            });
            if (pending == null) return new Result(cleaned, retryable, failed);
            var object = pending.object();
            cursor = object.id();
            if (pending.state().equals("DELETING")) {
                actions.change(null, RETRY, pending.fileId(), () -> {
                    queries.requireDisabled(config);
                    objects.transition(object.id(), "DELETING", "DELETE_FAILED");
                    return true;
                });
                retryable++;
                continue;
            }
            // No transaction spans removal. CLEANUP remains retryable if either step fails.
            try {
                objects.remove(object);
            } catch (RuntimeException failure) {
                actions.failed(null, CLEAN, object.id(), failure);
                failed++;
                continue;
            }
            actions.change(null, CLEAN, object.id(), () -> {
                objects.transition(object.id(), "CLEANUP", "DELETED");
                return true;
            });
            cleaned++;
        }
    }
}
