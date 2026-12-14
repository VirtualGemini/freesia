package com.freesia.system.file.internal.storage.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.file.internal.management.dto.FileError;
import com.freesia.system.file.internal.storage.dto.Location;
import com.freesia.system.file.internal.storage.dto.StoredObject;
import com.jcraft.jsch.*;
import org.springframework.stereotype.Component;

import java.io.*;
import java.util.Base64;
import java.util.Set;

@Component
final class SftpStorage implements Storage {
    private final StorageCredentials credentials;
    SftpStorage(StorageCredentials credentials) { this.credentials = credentials; }
    @Override public int type() { return 12; }
    @Override public String directory(String input) { return RemoteDirectory.validate(input); }

    static HostKey trustedKey(String value) {
        String[] parts = value.split(" +", 3);
        if (parts.length < 2 || !Set.of("ssh-ed25519", "ecdsa-sha2-nistp256", "ecdsa-sha2-nistp384",
                "ecdsa-sha2-nistp521", "ssh-rsa").contains(parts[0])) throw FileError.INVALID.error();
        try {
            var key = new HostKey("storage", Base64.getDecoder().decode(parts[1]));
            if (!key.getType().equals(parts[0])) throw FileError.INVALID.error();
            return key;
        } catch (JSchException | IllegalArgumentException | IndexOutOfBoundsException invalid) {
            throw FileError.INVALID.error();
        }
    }

    private record Connection(Session session, ChannelSftp sftp) implements AutoCloseable {
        @Override public void close() {
            try { sftp.disconnect(); } finally { session.disconnect(); }
        }
    }
    private Connection connect(Location location) {
        var login = credentials.open(location);
        var client = new JSch();
        var key = trustedKey(location.access().hostKey());
        client.getHostKeyRepository().add(key, null);
        Session session = null;
        try {
            session = client.getSession(login.identity(), location.target().endpoint(), location.target().port());
            session.setHostKeyAlias("storage");
            session.setConfig("StrictHostKeyChecking", "yes");
            session.setConfig("server_host_key", "ssh-rsa".equals(key.getType()) ? "rsa-sha2-512,rsa-sha2-256" : key.getType());
            session.setConfig("PreferredAuthentications", "password");
            session.setPassword(login.secret());
            session.setTimeout(10000);
            session.setServerAliveCountMax(1);
            session.connect(5000);
            var channel = (ChannelSftp) session.openChannel("sftp");
            channel.connect(5000);
            return new Connection(session, channel);
        } catch (JSchException | RuntimeException failure) {
            if (session != null) session.disconnect();
            if (failure instanceof JSchHostKeyException || failure instanceof JSchAlgoNegoFailException) throw FileError.HOST.error();
            if (String.valueOf(failure.getMessage()).startsWith("Auth fail")) throw FileError.AUTH.error();
            throw FileError.CONNECT.error();
        }
    }
    @Override public boolean writable(Location location) {
        try (var connection = connect(location)) { return connection.sftp.isConnected(); }
        catch (ApiException unavailable) { return false; }
    }
    private static void ensureDirectory(ChannelSftp sftp, String directory) throws SftpException, IOException {
        try {
            if (!sftp.lstat(directory).isDir()) throw new IOException("Not a directory");
        } catch (SftpException missing) {
            if (missing.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw missing;
            try { sftp.mkdir(directory); }
            catch (SftpException concurrent) { if (!sftp.lstat(directory).isDir()) throw concurrent; }
        }
    }
    @Override public void put(StoredObject object, InputStream content) throws IOException {
        try (var connection = connect(object.location())) {
            String path = RemoteDirectory.key(object);
            for (int i = path.indexOf('/', 1); i > 0; i = path.indexOf('/', i + 1)) {
                ensureDirectory(connection.sftp, path.substring(0, i));
            }
            long size;
            try (var stream = connection.sftp.put(path)) { size = content.transferTo(stream); }
            if (connection.sftp.lstat(path).getSize() != size) throw new IOException("SFTP length mismatch");
        } catch (SftpException failure) { throw new IOException("SFTP write failed"); }
    }
    @Override public InputStream open(StoredObject object, long expectedSize) throws IOException {
        Connection connection = connect(object.location());
        try {
            String path = RemoteDirectory.key(object);
            var attributes = connection.sftp.lstat(path);
            if (!attributes.isReg() || attributes.getSize() != expectedSize) throw new IOException("SFTP length mismatch");
            return new FilterInputStream(connection.sftp.get(path)) {
                @Override public void close() throws IOException {
                    try { super.close(); } finally { connection.close(); }
                }
            };
        } catch (SftpException | IOException | RuntimeException failure) {
            connection.close();
            throw new IOException("SFTP read failed");
        }
    }
    @Override public void remove(StoredObject object) throws IOException {
        try (var connection = connect(object.location())) {
            connection.sftp.rm(RemoteDirectory.key(object));
        } catch (SftpException failure) {
            if (failure.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw new IOException("SFTP removal failed");
        }
    }
}
