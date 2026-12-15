package com.freesia.system.file.api;

import com.freesia.common.error.ApiException;
import com.freesia.system.file.internal.management.dto.FileError;

import java.io.InputStream;
import java.util.UUID;
import java.util.function.Consumer;

/** The caller authorizes the account and supplies its current binding, never a user-supplied file id. */
public interface AvatarFiles {
    boolean available();
    /** Only the binding callback runs in the short registration transaction, after image verification. */
    UUID saveAvatar(UUID uploader, InputStream png, long length, Consumer<UUID> bind);
    /** IAM has checked the current account binding. The editor who uploaded it may be different. */
    InputStream openAvatar(UUID boundFile);

    /** A lost commit acknowledgment is not evidence of a failed binding. */
    static boolean unconfirmed(RuntimeException failure) {
        return failure instanceof ApiException api && api.errorCode() == FileError.UNCERTAIN;
    }
}
