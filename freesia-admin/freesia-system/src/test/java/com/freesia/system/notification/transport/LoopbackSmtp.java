package com.freesia.system.notification.transport;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Bounded external peer: ephemeral IPv4 loopback port, no resolver, relay, or outbound connection. */
public final class LoopbackSmtp implements AutoCloseable {
    public static final String HOST = "127.0.0.1";
    public static final String USER = "fixture-user";
    public static final String PASSWORD = " fixture-only password ";
    private static final String RAW_DIAGNOSTIC = "fixture-private-reply 250 550 one@example.test";

    public record Identity(SSLContext server, KeyStore trustedClient) {}

    /** Mint a fresh short-lived key, trust only its public certificate, leave the JVM defaults untouched. */
    public static Identity identity(Path directory, String san) throws Exception {
        Path file = directory.resolve(UUID.randomUUID() + ".p12");
        String pin = UUID.randomUUID().toString();
        var build = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "smtp", "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "2",
                "-dname", "CN=fixture.invalid", "-ext", "SAN=" + san, "-ext", "EKU=serverAuth", "-storetype", "PKCS12",
                "-keystore", file.toString(), "-storepass:env", "FIXTURE_STORE_PIN", "-noprompt");
        build.environment().put("FIXTURE_STORE_PIN", pin);
        var keytool = build.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if (!keytool.waitFor(20, TimeUnit.SECONDS) || keytool.exitValue() != 0) {
            keytool.destroyForcibly();
            throw new IOException("Cannot issue ephemeral SMTP certificate");
        }
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(file)) { keys.load(input, pin.toCharArray()); }
        var km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        km.init(keys, pin.toCharArray());
        var server = SSLContext.getInstance("TLS");
        server.init(km.getKeyManagers(), null, null);
        var trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        trust.setCertificateEntry("fixture", keys.getCertificate("smtp"));
        return new Identity(server, trust);
    }

    public static final class Script {
        public boolean offerStartTls = true, offerAuth = true;
        public int authReply = 235, mailReply = 250, dataReply = 354;
        public List<Integer> rcptReplies = List.of();
        public boolean failUpgradedEhlo;
        /** null drops the connection after the terminating dot. */
        public String finalReply = "250 OK";
        public boolean closeAfterFinalReply;
        public CountDownLatch finalReplyGate;
        /** Optional per-session observation, before waiting for permission to send the final reply. */
        public CountDownLatch dotSeen;
    }

    private final ServerSocket listener;
    private final Identity identity;
    private final boolean implicit;
    private final List<Script> scripts;
    private final FutureTask<Void> finished;
    private volatile Socket incoming;
    private final ByteArrayOutputStream message = new ByteArrayOutputStream();
    public final List<String> recipients = new ArrayList<>(), clearCommands = new ArrayList<>();
    public final AtomicInteger connections = new AtomicInteger();
    public final CountDownLatch dotSeen = new CountDownLatch(1);
    public boolean authenticated, tlsEstablished;
    public int authCommands, dataCommands, submissions;
    public String from;

    public LoopbackSmtp(Identity identity, boolean implicit) throws IOException {
        this(identity, implicit, ignored -> {});
    }

    public LoopbackSmtp(Identity identity, boolean implicit, Consumer<Script> configure) throws IOException {
        this(identity, implicit, 1, (session, script) -> configure.accept(script));
    }

    /** Scripts are fixed before accepting any connection; session numbers start at one.
     * Counters and recipients accumulate; message() exposes the most recent DATA submission. */
    public LoopbackSmtp(Identity identity, boolean implicit, int sessions, BiConsumer<Integer, Script> configure) throws IOException {
        if (sessions < 1) throw new IllegalArgumentException("At least one SMTP session is required");
        this.identity = identity;
        this.implicit = implicit;
        var configured = new ArrayList<Script>();
        for (int session = 1; session <= sessions; session++) {
            var script = new Script();
            configure.accept(session, script);
            configured.add(script);
        }
        scripts = List.copyOf(configured);
        listener = new ServerSocket(0, 1, InetAddress.getByAddress(new byte[]{127, 0, 0, 1}));
        listener.setSoTimeout(15000);
        finished = new FutureTask<>(() -> {
            for (var script : scripts) {
                if (listener.isClosed()) break;
                serve(script);
            }
            return null;
        });
        Thread.ofVirtual().name("loopback-smtp").start(finished);
    }

    public int port() { return listener.getLocalPort(); }
    public String wireMessage() { return message.toString(StandardCharsets.ISO_8859_1); }
    public MimeMessage message() throws Exception {
        return new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(message.toByteArray()));
    }

    public void await() throws Exception {
        try { finished.get(15, TimeUnit.SECONDS); }
        catch (ExecutionException failed) { throw new AssertionError("Loopback SMTP fixture failed", failed.getCause()); }
    }

    private void serve(Script script) throws Exception {
        try (var socket = listener.accept()) {
            incoming = socket;
            connections.incrementAndGet();
            authenticated = false;
            tlsEstablished = false;
            int recipientOffset = recipients.size();
            socket.setSoTimeout(10000);
            Socket channel = implicit ? handshake(socket) : socket;
            if (channel == null) return;
            var input = reader(channel);
            var output = channel.getOutputStream();
            line(output, "220 fixture ESMTP");
            for (String command; (command = input.readLine()) != null;) {
                String verb = command.split(" ", 2)[0];
                if (!tlsEstablished) clearCommands.add(verb);
                switch (verb) {
                    case "EHLO" -> {
                        if (tlsEstablished && !implicit && script.failUpgradedEhlo) { line(output, "502 No ESMTP"); break; }
                        line(output, "250-fixture");
                        if (!tlsEstablished && script.offerStartTls) line(output, "250-STARTTLS");
                        if (script.offerAuth) line(output, "250-AUTH PLAIN"); // deliberately offered before upgrade too
                        line(output, "250 SIZE 1048576");
                    }
                    case "HELO", "NOOP", "RSET" -> line(output, "250 OK");
                    case "STARTTLS" -> {
                        if (tlsEstablished || !script.offerStartTls) { line(output, "504 Unavailable"); break; }
                        line(output, "220 Begin TLS");
                        channel = handshake(socket);
                        if (channel == null) return;
                        input = reader(channel);
                        output = channel.getOutputStream();
                    }
                    case "AUTH" -> {
                        authCommands++;
                        String expected = Base64.getEncoder().encodeToString((USER + "\0" + USER + "\0" + PASSWORD)
                                .getBytes(StandardCharsets.UTF_8));
                        int code = tlsEstablished && command.equals("AUTH PLAIN " + expected) ? script.authReply : 535;
                        authenticated = code == 235;
                        response(output, code);
                    }
                    case "MAIL" -> {
                        from = path(command);
                        // Intentionally permissive, so an erroneous anonymous client would be observable.
                        response(output, script.mailReply);
                    }
                    case "RCPT" -> {
                        int index = recipients.size() - recipientOffset;
                        recipients.add(path(command));
                        response(output, index < script.rcptReplies.size() ? script.rcptReplies.get(index) : 250);
                    }
                    case "DATA" -> {
                        dataCommands++;
                        response(output, script.dataReply);
                        if (script.dataReply == 354) {
                            message.reset();
                            if (!readData(input)) return;
                            submissions++;
                            dotSeen.countDown();
                            if (script.dotSeen != null) script.dotSeen.countDown();
                            if (script.finalReplyGate != null && !script.finalReplyGate.await(10, TimeUnit.SECONDS)) {
                                throw new IOException("Fixture final reply barrier timed out");
                            }
                            if (script.finalReply == null) return;
                            line(output, script.finalReply);
                            if (script.closeAfterFinalReply) return;
                        }
                    }
                    case "QUIT" -> {
                        line(output, "221 Bye");
                        // The client sends TLS close_notify without waiting for 221. Closing the raw socket
                        // with that record still in flight can reset the loopback relay. Keep the read timeout.
                        if (tlsEstablished && input.read() != -1) throw new IOException("Unexpected data after QUIT");
                        return;
                    }
                    default -> throw new IOException("Unexpected client command");
                }
            }
        } catch (SocketException closed) {
            if (!listener.isClosed() && (incoming == null || !incoming.isClosed())) throw closed;
        }
    }

    private Socket handshake(Socket socket) throws IOException {
        var tls = (SSLSocket) identity.server().getSocketFactory().createSocket(socket, HOST, port(), true);
        tls.setUseClientMode(false);
        try {
            tls.startHandshake();
            tlsEstablished = true;
            return tls;
        } catch (SSLException rejectedByClient) {
            // Untrusted and wrong-identity tests deliberately abort during the JSSE handshake.
            return null;
        }
    }

    private static BufferedReader reader(Socket socket) throws IOException {
        return new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
    }

    private static String path(String command) throws IOException {
        int begin = command.indexOf('<'), end = command.indexOf('>');
        if (begin < 0 || end <= begin) throw new IOException("Expected bracketed envelope address");
        return command.substring(begin + 1, end);
    }

    private static void response(OutputStream out, int code) throws IOException {
        line(out, code + " " + (code / 100 >= 4 ? RAW_DIAGNOSTIC : "OK"));
    }

    private static void line(OutputStream out, String text) throws IOException {
        out.write((text + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private boolean readData(BufferedReader input) throws IOException {
        for (String line; (line = input.readLine()) != null;) {
            if (line.equals(".")) return true;
            if (line.startsWith("..")) line = line.substring(1);
            if (line.length() > 65536 || message.size() + line.length() > 1024 * 1024) throw new IOException("Fixture DATA limit");
            message.write((line + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
        }
        return false;
    }

    @Override public void close() throws Exception {
        listener.close();
        if (incoming != null) incoming.close();
        for (var script : scripts) if (script.finalReplyGate != null) script.finalReplyGate.countDown();
        await();
    }
}
