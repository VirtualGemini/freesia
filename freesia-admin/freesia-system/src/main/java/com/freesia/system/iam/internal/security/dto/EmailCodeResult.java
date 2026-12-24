package com.freesia.system.iam.internal.security.dto;

import java.util.UUID;

/** Public response for an accepted security code. Keep the existing receipt field names. */
public record EmailCodeResult(UUID id, String acceptance, String result, boolean recordConfirmed,
                              Boolean auditConfirmed, Integer attemptCount) {}
