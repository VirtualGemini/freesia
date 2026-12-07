package com.freesia.system.notification.template;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Test-only wire fault: drops existing connections and refuses new ones without stopping the service. */
final class MailResilienceTcpProxy implements AutoCloseable {
    private final ServerSocket listener;
    private final AtomicReference<InetSocketAddress> destination;
    private final Set<Socket> connections = ConcurrentHashMap.newKeySet();
    private final AtomicInteger accepted = new AtomicInteger();
    private volatile boolean disconnected;

    static MailResilienceTcpProxy open(String host, int port) {
        try { return new MailResilienceTcpProxy(host, port); }
        catch (IOException unavailable) { throw new UncheckedIOException(unavailable); }
    }

    private MailResilienceTcpProxy(String host, int port) throws IOException {
        destination = new AtomicReference<>(new InetSocketAddress(host, port));
        listener = new ServerSocket(0, 32, InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
        Thread.ofVirtual().name("mail-resilience-listener").start(() -> {
            while (!listener.isClosed()) {
                try {
                    Socket client = listener.accept();
                    accepted.incrementAndGet();
                    connections.add(client);
                    Thread.ofVirtual().name("mail-resilience-forward").start(() -> forward(client));
                } catch (SocketException closed) {
                    if (!listener.isClosed()) throw new UncheckedIOException(closed);
                } catch (IOException unavailable) {
                    if (!listener.isClosed()) throw new UncheckedIOException(unavailable);
                }
            }
        });
    }

    int port() { return listener.getLocalPort(); }
    int acceptedConnections() { return accepted.get(); }

    /** Keeps the account's configured endpoint stable while selecting the next single-session SMTP peer. */
    void target(int port) {
        destination.set(new InetSocketAddress("127.0.0.1", port));
    }

    void disconnect() {
        disconnected = true;
        connections.forEach(MailResilienceTcpProxy::closeSocket);
    }

    void reconnect() { disconnected = false; }

    private void forward(Socket client) {
        try (client; var upstream = new Socket()) {
            connections.add(upstream);
            try {
                if (disconnected) return;
                upstream.connect(destination.get(), 1_000);
                if (disconnected) return;
                Thread returning = Thread.ofVirtual().name("mail-resilience-return")
                        .start(() -> copy(upstream, client));
                copy(client, upstream);
                returning.join();
            } finally { connections.remove(upstream); }
        } catch (IOException expectedWireFailure) {
            // Connection refusal/reset is the fault being injected, never a fabricated application result.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            connections.remove(client);
            closeSocket(client);
        }
    }

    private static void copy(Socket source, Socket target) {
        try {
            source.getInputStream().transferTo(target.getOutputStream());
            target.shutdownOutput();
        } catch (IOException closed) {
            closeSocket(source);
            closeSocket(target);
        }
    }

    private static void closeSocket(Socket socket) {
        try { socket.close(); } catch (IOException ignored) { /* Already disconnected. */ }
    }

    @Override public void close() throws IOException {
        listener.close();
        disconnect();
    }
}
