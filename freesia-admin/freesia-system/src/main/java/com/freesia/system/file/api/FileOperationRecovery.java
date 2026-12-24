package com.freesia.system.file.api;

import java.util.UUID;

/** Recover interrupted operations on a disabled storage configuration with all writers stopped. */
public interface FileOperationRecovery {
    record Result(long cleaned, long retryable, long failed) {}

    Result run(UUID config);
}
