package com.freesia.system.file.internal.management.service;

import com.freesia.framework.data.TransactionLock;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** File reservations and archive registration must exclude configuration deletion and default switches. */
@Component
public final class FileLocks {
    private static final TransactionLock FILES = new TransactionLock(3);
    private final JdbcClient jdbc;

    public FileLocks(JdbcClient jdbc) { this.jdbc = jdbc; }

    public void stabilize() { FILES.shared(jdbc); }
    void change() { FILES.exclusive(jdbc); }
}
