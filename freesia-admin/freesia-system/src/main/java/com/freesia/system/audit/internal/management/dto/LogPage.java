package com.freesia.system.audit.internal.management.dto;

import java.util.List;

/** Keep numbered jumps for the existing table and offer a keyset for adjacent pages. */
public record LogPage(List<LogRecord> records, long current, int size, long total, String nextCursor) {}
