package com.freesia.system.file.internal.storage.service;

import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.management.service.FileActions;
import com.freesia.system.file.internal.storage.query.StorageQueries;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Only signed staging keys expire. A lease crash can repeat a delete, never a registration or a PUT. */
@Component
@ConditionalOnWebApplication
final class ExpiredUploads {
    private static final String CLEAN = "file:direct:cleanup";
    private final FileActions actions;
    private final StorageQueries queries;
    private final ObjectsOnStorage objects;
    private final S3Storage s3;
    private final long grace;

    ExpiredUploads(FileActions actions, StorageQueries queries, ObjectsOnStorage objects, S3Storage s3,
                   @Value("${freesia.file.cleanup-grace-seconds:300}") long grace) {
        this.actions = actions; this.queries = queries; this.objects = objects; this.s3 = s3;
        this.grace = Math.max(0, grace);
    }

    @Scheduled(fixedDelayString = "${freesia.file.cleanup-ms:60000}")
    void cleanup() {
        for (int i = 0; i < 64; i++) {
            var stage = actions.inspect(() -> {
                var next = queries.expiredStage(grace);
                next.ifPresent(item -> objects.transition(item.id(), "CLEANUP", "CLEANUP"));
                return next.orElse(null);
            });
            if (stage == null) return;
            try { s3.removeExpired(stage); }
            catch (RuntimeException failure) {
                actions.failed(null, CLEAN, stage.id(), FileError.CLEANUP.error());
                continue;
            }
            actions.change(null, CLEAN, stage.id(), () -> {
                objects.transition(stage.id(), "CLEANUP", "DELETED");
                return true;
            });
        }
    }
}
