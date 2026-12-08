package com.freesia.system.notification.internal.transport.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.SystemTestApplication;
import com.freesia.system.notification.api.*;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import com.freesia.system.notification.internal.delivery.service.MailTransport;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.builder.SpringApplicationBuilder;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Second S3 process, sharing only the dedicated fixture's PostgreSQL/Valkey, never the parent's Sa-Token context. */
public final class CompetingMailProcess {
    @TestConfiguration(proxyBeanMethods=false)
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="freesia.s3.crash-peer", havingValue="true")
    static class ExitFixture {
        static final AtomicInteger connections = new AtomicInteger();
        static volatile java.util.concurrent.CountDownLatch resultGate;
        @Bean @Primary MailTransport loopback() throws Exception {
            var trust = KeyStore.getInstance(Path.of(System.getenv("S3_TRUST_FILE")).toFile(), System.getenv("S3_TRUST_PIN").toCharArray());
            MailTransport actual = new SmtpEmailChannel(trust);
            return (account, password, envelope) -> {
                if (!"127.0.0.1".equals(account.host())) throw new AssertionError("Loopback fixture only");
                connections.incrementAndGet();
                var report = actual.deliver(account, password, envelope);
                var gate=resultGate;
                if (gate!=null) {
                    // Slow result boundary; cancelling the executor is not proof the transport returned.
                    boolean interrupted=false;
                    while(gate.getCount()!=0) try { gate.await(); } catch (InterruptedException stop) { interrupted=true; }
                    if (interrupted) Thread.currentThread().interrupt();
                }
                return report;
            };
        }
    }
    public static void main(String[] args) throws Exception {
        var application = new SpringApplicationBuilder(SystemTestApplication.class).web(WebApplicationType.NONE);
        if (System.getenv("S3_TRUST_FILE") != null) application.sources(ExitFixture.class);
        try (var app = application.run(args);
             var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            var sender = app.getBean(MailSender.class);
            System.out.println("S3:READY");
            for (String cmd; (cmd = input.readLine()) != null;) {
                var request = new MailRequest(MailPurpose.NOTIFICATION, "en", List.of("one@example.test"), null, null,
                        "S3 isolation", "S3 probe", null, null, null, MailSource.system());
                if ("SUBMIT".equals(cmd)) {
                    try { sender.sendAsync(request); System.out.println("S3:ADMITTED"); }
                    catch (ApiException rejected) {
                        if (rejected.errorCode()!=MailErrorCode.QUEUE_FULL) throw rejected;
                        System.out.println("S3:QUEUE_FULL");
                    }
                    continue;
                }
                if ("SEND".equals(cmd)) {
                    System.out.println("S3:RESULT:" + sender.send(request).id()); continue;
                }
                if ("HOLD_RESULTS".equals(cmd)) { ExitFixture.resultGate=new java.util.concurrent.CountDownLatch(1); System.out.println("S3:HOLDING"); continue; }
                if ("RELEASE_RESULTS".equals(cmd)) { ExitFixture.resultGate.countDown(); System.out.println("S3:RELEASED"); continue; }
                if ("STOP".equals(cmd)) {
                    Thread.startVirtualThread(() -> { app.stop(); System.out.println("S3:STOPPED"); });
                    System.out.println("S3:STOPPING"); continue;
                }
                if ("CONNECTIONS".equals(cmd)) {
                    System.out.println("S3:CALLS:" + ExitFixture.connections.get()); continue;
                }
                if (!"PROBE".equals(cmd)) throw new IllegalArgumentException("Unexpected S3 control frame");
                try {
                    sender.send(request);
                    System.out.println("S3:UNEXPECTED_TRANSPORT_RESULT");
                } catch (ApiException blocked) {
                    System.out.println(blocked.errorCode() == MailErrorCode.NO_ACCOUNT ? "S3:NO_ACCOUNT" : "S3:UNEXPECTED_ERROR");
                }
            }
        }
    }
}
