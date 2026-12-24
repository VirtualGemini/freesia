package com.freesia.system.iam.api;

import java.util.UUID;

/** Initialize the first administrator once. The caller owns and clears the password buffer. */
public interface AdministratorBootstrap {
    UUID initialize(String username, char[] password);
}
