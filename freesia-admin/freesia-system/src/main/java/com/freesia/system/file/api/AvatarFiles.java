package com.freesia.system.file.api;

import java.io.InputStream;
import java.util.UUID;
import java.util.function.Consumer;

/** The caller authorizes the account and supplies its current binding, never a user-supplied file id. */
public interface AvatarFiles {
    boolean available();
    /** Only the binding callback runs in the short registration transaction, after image verification. */
    UUID saveAvatar(UUID owner, InputStream png, long length, Consumer<UUID> bind);
    InputStream openAvatar(UUID owner, UUID boundFile);
}
