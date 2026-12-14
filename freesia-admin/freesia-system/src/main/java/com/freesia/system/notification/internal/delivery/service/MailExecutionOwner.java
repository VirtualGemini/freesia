package com.freesia.system.notification.internal.delivery.service;

import com.freesia.framework.web.RuntimeLogMessages;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** A persistent local-volume namespace, NOT a distributed lease. The deployer must not copy, replace,
 * unlink or restore its files while any worker may be active. Unknown/remote filesystems cannot attest exit. */
@Component
final class MailExecutionOwner {
    private static final Set<String> LOCAL = Set.of("ext4", "xfs", "btrfs", "apfs");
    private static final int PRIVATE = 0600;
    // This prefix only EXCLUDES our own JVM from probing. A PID or process timestamp is never exit evidence.
    private static final String JVM = digest(ProcessHandle.current().pid() + ":" + ManagementFactory.getRuntimeMXBean().getStartTime()).substring(0, 16);
    // Strong roots until the OS exits, including after Spring context shutdown. Never register a close hook.
    private static final Map<String, Held> LIFETIME = new HashMap<>();
    private record Held(String id, KernelMailLock lock, Node node) {}
    private record Node(long dev, long inode, int uid, int mode, int links) {}
    private record Volume(Path dir, Node node, String namespace) {}
    private final Volume volume;
    private final String id;

    MailExecutionOwner(@Value("${freesia.mail.owner-directory:}") String configured, RuntimeLogMessages logs) {
        Volume candidate = null;
        String incarnation = UUID.randomUUID().toString(); // no OS proof for this identity
        if (configured != null && !configured.isBlank()) {
            try {
                if (!KernelMailLock.supported()) throw new IOException("Descriptor locks not enabled");
                candidate = volume(Path.of(configured), true);
                incarnation = hold(candidate);
            } catch (IOException | RuntimeException unavailable) {
                candidate = null;
                LoggerFactory.getLogger(MailExecutionOwner.class).warn(
                        logs.resolve("notification.message.log.owner-unavailable"));
            }
        }
        volume = candidate; id = incarnation;
    }

    String id() { return id; }
    String namespace() { return volume == null ? null : volume.namespace(); }

    /** Never CREATE a missing evidence file. Acquiring this existing original inode, with the expected
     * immutable identity, positively excludes its original exclusive holder on the same local kernel. */
    boolean ended(String previous) {
        if (volume == null || previous == null || !previous.matches("[0-9a-f]{32}:[0-9a-f]{32}:[0-9a-f]{1,16}")) return false;
        var parts = previous.split(":");
        if (!parts[0].equals(volume.namespace) || parts[1].startsWith(JVM)) return false;
        synchronized (LIFETIME) {
            try {
                Volume now = volume(volume.dir, false);
                if (!now.equals(volume)) return false;
                Path file = volume.dir.resolve(parts[1] + ".lock");
                Node original = regular(file, now.node);
                if (!parts[2].equals(Long.toUnsignedString(original.inode, 16))
                        || LIFETIME.values().stream().anyMatch(h -> h.node.dev == original.dev && h.node.inode == original.inode)) return false;
                try (var proof = KernelMailLock.tryAcquire(file)) {
                    return proof != null && proof.contains(previous)
                            && regular(file, now.node).equals(original) && volume(volume.dir, false).equals(volume);
                }
            } catch (IOException | RuntimeException missingOrAmbiguous) { return false; }
        }
    }

    private static String hold(Volume v) throws IOException {
        synchronized (LIFETIME) {
            Held existing = LIFETIME.get(v.namespace);
            if (existing != null) return existing.id;
            String nonce = JVM + random().substring(0,16);
            Path path = v.dir.resolve(nonce + ".lock");
            try (var contents = create(path)) {
                var lock = KernelMailLock.tryAcquire(path);
                if (lock == null) throw new IOException("Incarnation lock unavailable");
                boolean published = false;
                try {
                    Node original = regular(path, v.node);
                    String id = v.namespace + ":" + nonce + ":" + Long.toUnsignedString(original.inode,16);
                    write(contents, id);
                    if (!lock.contains(id) || !regular(path, v.node).equals(original) || !volume(v.dir, false).equals(v)) {
                        throw new IOException("Changed namespace");
                    }
                    Held held = new Held(id, lock, original);
                    Runtime.getRuntime().addShutdownHook(new Thread(() -> java.lang.ref.Reference.reachabilityFence(held)));
                    LIFETIME.put(v.namespace, held);
                    published = true;
                    return id;
                } finally { if (!published) lock.close(); }
            }
        }
    }

    private static Volume volume(Path dir, boolean initialize) throws IOException {
        if (!dir.isAbsolute() || !dir.equals(dir.toRealPath()) || !Files.isDirectory(dir, NOFOLLOW_LINKS)
                || !LOCAL.contains(Files.getFileStore(dir).type())) throw new IOException("Unsupported owner directory");
        Node root = directoryIdentity(dir);
        if ((root.mode & 0777) != 0700) throw new IOException("Owner directory must be private (0700)");
        Path marker = dir.resolve(".id");
        if (initialize && Files.notExists(marker, NOFOLLOW_LINKS)) {
            // Publish complete immutable contents atomically, without rename-overwrite. A concurrent
            // initializer cannot see a partial .id or replace the winning namespace. Only staging files
            // are unlinked; neither .id nor any incarnation lock file is ever removed by this code.
            String nonce = random();
            Path staging = dir.resolve(".init-" + nonce);
            try (var ch = create(staging)) { write(ch, nonce); }
            try { Files.createLink(marker, staging); }
            catch (FileAlreadyExistsException winner) { /* inspect the winner, not our staging contents */ }
            finally { Files.delete(staging); }
        }
        Node identity = namespaceMarker(marker, root);
        String value;
        try (var ch = FileChannel.open(marker, READ, NOFOLLOW_LINKS)) { value = read(ch, 32); }
        if (!value.matches("[0-9a-f]{32}") || !sameInode(identity, namespaceMarker(marker, root))
                || !directoryIdentity(dir).equals(root)) {
            throw new IOException("Invalid namespace marker");
        }
        if (namespaceMarker(marker, root).links == 2) {
            // Only the atomic publisher's own staging link is expected. It may disappear between stats.
            boolean publishing;
            try { publishing = sameInode(identity, node(dir.resolve(".init-" + value))); }
            catch (NoSuchFileException unlinked) { publishing = false; }
            if (!publishing && namespaceMarker(marker, root).links != 1) throw new IOException("Unexpected namespace alias");
        }
        return new Volume(dir, root, digest("flock-v1:" + value + ":" + root.dev + ":" + root.inode + ":" + identity.inode));
    }
    private static Node directoryIdentity(Path dir) throws IOException {
        var n = node(dir);
        // APFS directory nlink can change on creation of *files*. It is not part of directory identity.
        return new Node(n.dev,n.inode,n.uid,n.mode,0);
    }
    private static Node namespaceMarker(Path file, Node root) throws IOException {
        Node identity = privateFile(file, root);
        if (identity.links < 1 || identity.links > 2) throw new IOException("Unexpected namespace aliases");
        // Never even read/close a descriptor of an incumbent lock if the marker was accidentally replaced.
        synchronized (LIFETIME) {
            for (Held held : LIFETIME.values()) if (held.node.inode == identity.inode && held.node.dev == identity.dev) {
                throw new IOException("Owner file cannot be a namespace marker");
            }
        }
        return identity;
    }
    private static boolean sameInode(Node a, Node b) { return a.inode == b.inode && a.dev == b.dev; }
    private static Node regular(Path file, Node parent) throws IOException {
        Node n = privateFile(file, parent);
        if (n.links != 1) throw new IOException("Unexpected evidence file alias");
        return n;
    }
    private static Node privateFile(Path file, Node parent) throws IOException {
        Node n = node(file);
        if ((n.mode & 0170000) != 0100000 || (n.mode & 0777) != PRIVATE || n.dev != parent.dev || n.uid != parent.uid) {
            throw new IOException("Not an original private owner file");
        }
        return n;
    }
    private static Node node(Path file) throws IOException {
        var a = Files.readAttributes(file,"unix:dev,ino,uid,mode,nlink", NOFOLLOW_LINKS);
        return new Node((long)a.get("dev"),(long)a.get("ino"),(int)a.get("uid"),(int)a.get("mode"),(int)a.get("nlink"));
    }
    private static FileChannel create(Path file) throws IOException {
        return FileChannel.open(file, Set.of(CREATE_NEW, READ, WRITE, NOFOLLOW_LINKS),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
    }
    private static String read(FileChannel ch, int size) throws IOException {
        if (ch.size() != size || size > 100) throw new IOException("Invalid owner file size");
        var buf = ByteBuffer.allocate(size);
        while (buf.hasRemaining()) if (ch.read(buf) <= 0) throw new IOException("Incomplete owner file");
        return new String(buf.array(), StandardCharsets.US_ASCII);
    }
    private static void write(FileChannel ch, String value) throws IOException {
        var buf = ByteBuffer.wrap(value.getBytes(StandardCharsets.US_ASCII));
        while (buf.hasRemaining()) ch.write(buf);
        ch.force(true);
    }
    private static String random() { return UUID.randomUUID().toString().replace("-", ""); }
    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)), 0, 16); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
