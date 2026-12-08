package com.freesia.system.notification.internal.delivery.service;

import java.io.IOException;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;

import static java.lang.foreign.ValueLayout.*;

/** flock(2) on an original private local inode. Unlike a classic POSIX fcntl process lock,
 * opening and closing another descriptor for the same inode cannot release this lock. */
final class KernelMailLock implements AutoCloseable {
    private static final String OS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
    private static final String ARCH = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
    private final int fd;
    private boolean closed;

    private KernelMailLock(int fd) { this.fd = fd; }

    static boolean supported() {
        return KernelMailLock.class.getModule().isNativeAccessEnabled() && ADDRESS.byteSize() == 8
                && (OS.equals("linux") || OS.equals("mac os x"))
                && (ARCH.equals("amd64") || ARCH.equals("x86_64") || ARCH.equals("aarch64") || ARCH.equals("arm64"));
    }

    private static final class Libc {
        private static final Linker LINKER = Linker.nativeLinker();
        private static final SymbolLookup LIBC = LINKER.defaultLookup();
        private static MethodHandle handle(String name, FunctionDescriptor signature, Linker.Option... options) {
            return LIBC.find(name).map(symbol -> LINKER.downcallHandle(symbol, signature, options)).orElse(null);
        }
        static final MethodHandle OPEN = handle("open", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT), Linker.Option.firstVariadicArg(2));
        static final MethodHandle FLOCK = handle("flock", FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT));
        static final MethodHandle PREAD = handle("pread", FunctionDescriptor.of(JAVA_LONG, JAVA_INT, ADDRESS, JAVA_LONG, JAVA_LONG));
        static final MethodHandle CLOSE = handle("close", FunctionDescriptor.of(JAVA_INT, JAVA_INT));
    }

    static KernelMailLock tryAcquire(Path file) throws IOException {
        if (!supported() || Libc.OPEN == null || Libc.FLOCK == null || Libc.PREAD == null || Libc.CLOSE == null) return null;
        // O_RDWR | O_NOFOLLOW | O_CLOEXEC, from the supported Darwin and Linux LP64 ABIs. Never O_CREAT.
        int flags = OS.equals("mac os x") ? 2 | 0x100 | 0x1000000 : 2 | 02000000
                | (ARCH.equals("aarch64") || ARCH.equals("arm64") ? 0100000 : 0400000);
        try (Arena memory = Arena.ofConfined()) {
            int fd = (int)Libc.OPEN.invokeExact(memory.allocateFrom(file.toString()), flags);
            if (fd < 0) return null;
            var candidate = new KernelMailLock(fd);
            boolean held = false;
            try {
                held = (int)Libc.FLOCK.invokeExact(fd, 6 /* LOCK_EX | LOCK_NB */) == 0;
                return held ? candidate : null;
            } finally { if (!held) candidate.close(); }
        } catch (Throwable failure) { throw unavailable(failure); }
    }

    boolean contains(String expected) throws IOException {
        byte[] text = expected.getBytes(StandardCharsets.US_ASCII);
        if (closed || text.length > 100) return false;
        long limit = text.length + 1L;
        try (Arena memory = Arena.ofConfined()) {
            var buffer = memory.allocate(limit);
            if ((long)Libc.PREAD.invokeExact(fd, buffer, limit, 0L) != text.length) return false;
            for (int i=0; i<text.length; i++) if (buffer.get(JAVA_BYTE, i) != text[i]) return false;
            return true;
        } catch (Throwable failure) { throw unavailable(failure); }
    }

    @Override public void close() throws IOException {
        if (closed) return;
        closed = true;
        try { int ignored = (int)Libc.CLOSE.invokeExact(fd); }
        catch (Throwable failure) { throw unavailable(failure); }
    }
    private static IOException unavailable(Throwable failure) {
        if (failure instanceof Error error) throw error;
        return new IOException("Local descriptor lock unavailable", failure);
    }
}
