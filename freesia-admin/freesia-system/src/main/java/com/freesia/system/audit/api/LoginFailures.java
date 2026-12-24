package com.freesia.system.audit.api;

import java.time.Instant;
import java.util.UUID;

/** Only the account's retained failed sign-ins, not a rate-limit counter or a lifetime total. */
public interface LoginFailures {
    record Summary(long count, Instant latest) {}
    Summary forAccount(UUID accountId);
}
