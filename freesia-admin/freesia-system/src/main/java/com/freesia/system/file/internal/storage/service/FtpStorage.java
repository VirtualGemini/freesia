package com.freesia.system.file.internal.storage.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.storage.dto.Location;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import org.apache.commons.net.ftp.FTP;
import org.apache.commons.net.ftp.FTPClient;
import org.apache.commons.net.ftp.FTPCmd;
import org.apache.commons.net.ftp.FTPReply;
import org.springframework.stereotype.Component;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

@Component
final class FtpStorage implements Storage {
    private static final Duration DATA_TIMEOUT = Duration.ofSeconds(10);
    private final StorageCredentials credentials;
    FtpStorage(StorageCredentials credentials) { this.credentials = credentials; }
    @Override public int type() { return 11; }
    @Override public String directory(String input) { return RemoteDirectory.validate(input); }

    private static final class Connection extends FTPClient implements AutoCloseable {
        @Override public void close() throws IOException { disconnect(); }

        // SO_TIMEOUT limits reads, not writes. Interrupt only a stalled data write, not a slow HTTP reader.
        long store(String path, InputStream source) throws IOException {
            try (var data = _openDataConnection_(FTPCmd.STOR, path)) {
                if (data == null) throw new IOException("FTP write rejected");
                var output = data.getOutputStream();
                var deadline = new AtomicLong();
                var watchdog = Thread.ofVirtual().name("ftp-write-timeout").start(() -> {
                    try {
                        while (true) {
                            Thread.sleep(500);
                            long due = deadline.get();
                            if (due != 0 && System.nanoTime() - due >= 0 && deadline.compareAndSet(due, 0)) {
                                data.close();
                                return;
                            }
                        }
                    } catch (InterruptedException done) { Thread.currentThread().interrupt(); }
                    catch (IOException ignored) { /* Closing the transfer also closes its control connection. */ }
                });
                try {
                    long size = 0;
                    byte[] buffer = new byte[65536];
                    for (int n; (n = source.read(buffer)) != -1;) {
                        deadline.set(System.nanoTime() + DATA_TIMEOUT.toNanos());
                        output.write(buffer, 0, n);
                        deadline.set(0);
                        size += n;
                    }
                    return size;
                } finally { watchdog.interrupt(); }
            }
        }

        // NLST may cover a large directory. Never materialize it or accept a truncated response as proof.
        boolean confirmsMissing(String target) throws IOException {
            try (var data = _openDataConnection_(FTPCmd.NLST, null)) {
                if (data == null) return false;
                var input = new BufferedInputStream(data.getInputStream());
                var name = new StringBuilder();
                for (int next; (next = input.read()) != -1;) {
                    if (next == '\n') {
                        if (name.toString().equals(target)) return false;
                        name.setLength(0);
                    } else if (next == '/') name.setLength(0);
                    else if (next != '\r' && name.length() <= target.length()) name.append((char) next);
                }
                if (!name.isEmpty()) return false;
            }
            return completePendingCommand();
        }
    }

    private Connection connect(Location location) {
        var login = credentials.open(location);
        var target = location.target();
        Connection ftp = new Connection();
        ftp.setControlEncoding(StandardCharsets.UTF_8.name());
        ftp.setConnectTimeout(5000);
        ftp.setDefaultTimeout(10000);
        ftp.setDataTimeout(DATA_TIMEOUT);
        try {
            ftp.connect(target.endpoint(), target.port());
            if (!FTPReply.isPositiveCompletion(ftp.getReplyCode())) throw FileError.CONNECT.error();
            if (!ftp.login(login.identity(), login.secret())) throw FileError.AUTH.error();
            if (!ftp.setFileType(FTP.BINARY_FILE_TYPE)) throw FileError.CONNECT.error();
            if ("Passive".equals(target.mode())) ftp.enterLocalPassiveMode();
            else ftp.enterLocalActiveMode();
            return ftp;
        } catch (IOException | RuntimeException failure) {
            try { ftp.disconnect(); } catch (IOException ignored) { /* Already disconnected. */ }
            if (failure instanceof ApiException api) throw api;
            throw FileError.CONNECT.error();
        }
    }
    @Override public boolean writable(Location location) {
        try (var ftp = connect(location)) { return ftp.sendNoOp(); }
        catch (IOException | ApiException unavailable) { return false; }
    }
    @Override public void put(StoredObject object, InputStream content) throws IOException {
        try (var ftp = connect(object.location())) {
            String path = RemoteDirectory.key(object);
            for (int i = path.indexOf('/', 1); i > 0; i = path.indexOf('/', i + 1)) {
                String parent = path.substring(0, i);
                if (!ftp.changeWorkingDirectory(parent) && !ftp.makeDirectory(parent) && !ftp.changeWorkingDirectory(parent)) {
                    throw new IOException("Cannot create FTP directory");
                }
            }
            long size = ftp.store(path, content);
            if (!ftp.completePendingCommand() || !Long.toString(size).equals(ftp.getSize(path))) {
                throw new IOException("FTP write incomplete");
            }
        }
    }
    @Override public InputStream open(StoredObject object, long expectedSize) throws IOException {
        Connection ftp = connect(object.location());
        try {
            String path = RemoteDirectory.key(object);
            if (!Long.toString(expectedSize).equals(ftp.getSize(path))) throw new IOException("FTP length mismatch");
            InputStream data = ftp.retrieveFileStream(path);
            if (data == null) throw new IOException("FTP read rejected");
            return new FilterInputStream(data) {
                private boolean closed;
                @Override public void close() throws IOException {
                    if (closed) return;
                    closed = true;
                    try (ftp) {
                        super.close();
                        if (!ftp.completePendingCommand()) throw new IOException("FTP read incomplete");
                    }
                }
            };
        } catch (IOException | RuntimeException rejected) {
            ftp.close();
            throw rejected;
        }
    }
    @Override public void remove(StoredObject object) throws IOException {
        try (var ftp = connect(object.location())) {
            String path = RemoteDirectory.key(object);
            if (ftp.deleteFile(path)) return;
            // 550 also means permission denied. Require a successful listing before treating a retry as absent.
            if (ftp.getReplyCode() == 550 && ftp.changeWorkingDirectory(object.location().basePath())
                    && ftp.confirmsMissing(object.id().toString())) return;
            throw new IOException("FTP deletion not confirmed");
        }
    }
}
