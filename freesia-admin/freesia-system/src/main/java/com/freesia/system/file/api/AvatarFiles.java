package com.freesia.system.file.api;

import java.io.InputStream;
import java.util.UUID;

/** The caller authorizes the account and supplies its current binding, never a user-supplied file id. */
public interface AvatarFiles {
    boolean available();

    /**
     * Invoked at most once after transfer and verification, in the file registration transaction.
     * Recheck the session and target permissions here. Throw to roll back registration, binding and audit together.
     */
    @FunctionalInterface
    interface Binding {
        void bind(UUID fileId);
    }

    /** Start outside a transaction. Never replay the binding or delete the object on an unconfirmed commit. */
    UUID saveAvatar(UUID uploader, InputStream png, long length, Binding binding);
    /** IAM has checked the current account binding. The editor who uploaded it may be different. */
    InputStream openAvatar(UUID boundFile);

    /** A lost commit acknowledgment is not evidence of a failed binding. */
    boolean unconfirmed(RuntimeException failure);
}
