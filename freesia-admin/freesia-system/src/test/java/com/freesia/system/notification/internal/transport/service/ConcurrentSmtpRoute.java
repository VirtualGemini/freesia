package com.freesia.system.notification.internal.transport.service;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** A fixed, finite sequence of loopback peers behind one unchanged SMTP endpoint.
 * Bytes (including TLS) pass through unchanged; previously accepted sessions continue concurrently. */
final class ConcurrentSmtpRoute implements AutoCloseable {
    private final ServerSocket listener;
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final AtomicInteger accepted = new AtomicInteger();
    private final FutureTask<Void> finished;
    private volatile boolean closing;

    ConcurrentSmtpRoute(int... ports) throws IOException {
        if (ports.length == 0) throw new IllegalArgumentException("At least one peer is required");
        int[] destinations = ports.clone();
        InetAddress loopback = InetAddress.getByAddress(new byte[]{127, 0, 0, 1});
        listener = new ServerSocket(0, destinations.length, loopback);
        listener.setSoTimeout(15000);
        finished = new FutureTask<>(() -> {
            try (var forwards = Executors.newVirtualThreadPerTaskExecutor()) {
                var sessions = new ArrayList<Future<?>>();
                for (int port : destinations) {
                    Socket client = listener.accept();
                    sockets.add(client);
                    accepted.incrementAndGet();
                    sessions.add(forwards.submit(() -> {
                        forward(client, new InetSocketAddress(loopback, port));
                        return null;
                    }));
                }
                for (var session : sessions) session.get(15, TimeUnit.SECONDS);
            }
            return null;
        });
        Thread.ofVirtual().name("smtp-fixed-route").start(finished);
    }

    int port() { return listener.getLocalPort(); }
    int acceptedConnections() { return accepted.get(); }

    private void forward(Socket client, InetSocketAddress destination) throws Exception {
        try (client; var peer = new Socket()) {
            sockets.add(peer);
            try {
                peer.connect(destination, 1000);
                client.setSoTimeout(12000);
                peer.setSoTimeout(12000);
                var returning = new FutureTask<Void>(() -> { copy(peer, client); return null; });
                Thread.ofVirtual().name("smtp-fixed-route-return").start(returning);
                try { copy(client, peer); returning.get(15, TimeUnit.SECONDS); }
                finally { closeSocket(client); closeSocket(peer); }
            } finally { sockets.remove(peer); }
        } finally { sockets.remove(client); }
    }

    private static void copy(Socket source, Socket target) throws IOException {
        source.getInputStream().transferTo(target.getOutputStream());
        target.shutdownOutput();
    }

    void await() throws Exception {
        try { finished.get(15, TimeUnit.SECONDS); }
        catch (ExecutionException failed) {
            if (!closing) throw new AssertionError("Concurrent SMTP route failed", failed.getCause());
        }
    }

    private static void closeSocket(Socket socket) {
        try { socket.close(); } catch (IOException ignored) { /* Cleanup only. */ }
    }

    @Override public void close() throws Exception {
        closing = true;
        listener.close();
        sockets.forEach(ConcurrentSmtpRoute::closeSocket);
        await();
    }
}
