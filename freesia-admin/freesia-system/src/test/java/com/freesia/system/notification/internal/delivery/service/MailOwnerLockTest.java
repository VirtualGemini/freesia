package com.freesia.system.notification.internal.delivery.service;

import com.freesia.framework.web.RuntimeLogMessages;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.context.support.StaticMessageSource;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Real JVMs, same kernel and original inodes. No database, PID check, timeout or heartbeat as exit evidence. */
class MailOwnerLockTest {
    private static final RuntimeLogMessages LOGS = new RuntimeLogMessages(new StaticMessageSource());

    @Test void closedContextIsNotAnExitedOwnerAndForeignOrMissingFilesNeverProveExit(@TempDir Path temp) throws Exception {
        Path dir = privateDir(temp,"owners");
        String cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var child = new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(), "--enable-native-access=ALL-UNNAMED", "-cp", cp,
                Child.class.getName(), dir.toString()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            var output = child.inputReader(); String ready;
            do { ready=output.readLine(); assertNotNull(ready, "owner process did not publish evidence"); } while (!ready.startsWith("CLOSED:"));
            String owner = ready.substring("CLOSED:".length());
            assertTrue(owner.matches("[0-9a-f]{32}:[0-9a-f]{32}:[0-9a-f]{1,16}"), "requires a supported local filesystem");
            var observer = new MailExecutionOwner(dir.toString(), LOGS);
            assertFalse(observer.ended(owner), "Spring context closed but the original process is still alive");
            assertFalse(observer.ended(observer.id())); assertFalse(observer.ended("historical-no-file"));
            child.destroyForcibly(); assertTrue(child.waitFor(8, TimeUnit.SECONDS));
            assertTrue(observer.ended(owner), "a fresh exclusive kernel lock is now obtainable on the same inode");
            assertFalse(new MailExecutionOwner("", LOGS).ended(owner));
            Path copy = privateDir(temp,"copy");
            Files.copy(dir.resolve(".id"),copy.resolve(".id"),StandardCopyOption.COPY_ATTRIBUTES);
            assertFalse(new MailExecutionOwner(copy.toString(), LOGS).ended(owner));
            Path file = dir.resolve(owner.split(":")[1]+".lock"), saved=dir.resolve("original");
            Files.move(file,saved); assertFalse(observer.ended(owner)); assertFalse(Files.exists(file));
            Files.copy(saved,file,StandardCopyOption.COPY_ATTRIBUTES); assertFalse(observer.ended(owner), "same bytes are not the same lock");
        } finally { if (child.isAlive()) { child.destroyForcibly(); child.waitFor(8, TimeUnit.SECONDS); } }
    }
    private static Path privateDir(Path temp, String name) throws IOException {
        return Files.createDirectory(temp.resolve(name),PosixFilePermissions.asFileAttribute(
                PosixFilePermissions.fromString("rwx------"))).toRealPath();
    }
    public static class Child {
        public static void main(String[] args) throws Exception {
            String id;
            try (var context = new GenericApplicationContext()) {
                context.registerBean(MailExecutionOwner.class, () -> new MailExecutionOwner(args[0], LOGS)); context.refresh();
                id = context.getBean(MailExecutionOwner.class).id();
            }
            // An ordinary read in the *holding JVM* must not release the kernel lock.
            if (!Files.readString(Path.of(args[0], id.split(":")[1]+".lock")).equals(id)) throw new IOException("Wrong identity");
            System.gc(); System.out.println("CLOSED:" + id); System.out.flush(); System.in.read();
        }
    }
}
