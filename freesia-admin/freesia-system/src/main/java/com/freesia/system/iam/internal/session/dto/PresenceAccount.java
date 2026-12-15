package com.freesia.system.iam.internal.session.dto;

import java.util.UUID;

/** Only the authorized account identity and its current session generation are needed for presence. */
public record PresenceAccount(UUID id, boolean enabled, long sessionVersion) {}
