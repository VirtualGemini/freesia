package com.freesia.system.notification.internal.transport.service;

import com.freesia.system.notification.internal.account.dto.SenderAccount;
import com.freesia.system.notification.internal.delivery.service.MailTransport;
import com.freesia.system.notification.internal.delivery.service.MailTransport.Envelope;
import com.freesia.system.notification.internal.delivery.service.MailTransport.Outcome;
import com.freesia.system.notification.internal.delivery.service.MailTransport.Target;
import com.freesia.system.notification.transport.LoopbackSmtp;
import jakarta.mail.Message;
import jakarta.mail.internet.InternetAddress;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SmtpProtocolTest {
    private static LoopbackSmtp.Identity identity;

    @BeforeAll
    static void issueLocalCertificate(@TempDir Path directory) throws Exception {
        identity = LoopbackSmtp.identity(directory, "IP:127.0.0.1");
    }

    @Test
    void submitsOnePlainMessageWithBlindCopiesOnlyInTheEnvelope() throws Exception {
        try (var peer = new LoopbackSmtp(identity, true)) {
            var report = submit(peer, "TLS", mail());
            assertEquals(Outcome.SMTP_ACCEPTED, report.outcome());
            assertTrue(report.executionEnded());
            assertTrue(peer.authenticated);
            assertEquals("sender@example.test", peer.from);
            assertEquals(List.of("one@example.test", "copy@example.test", "blind@example.test"), peer.recipients);
            var message = peer.message();
            assertTrue(message.isMimeType("text/plain"));
            assertEquals("通知", message.getSubject());
            assertEquals("发件人", ((InternetAddress) message.getFrom()[0]).getPersonal());
            assertEquals("reply@example.test", message.getReplyTo()[0].toString());
            assertEquals("one@example.test", message.getRecipients(Message.RecipientType.TO)[0].toString());
            assertEquals("copy@example.test", message.getRecipients(Message.RecipientType.CC)[0].toString());
            assertNull(message.getHeader("Bcc"));
            assertFalse(peer.wireMessage().contains("blind@example.test"));
            assertEquals("收件通知", ((String) message.getContent()).stripTrailing());
            assertEquals(1, peer.submissions);
        }
    }

    @Test void inconsistentFinalReplyIsUnknownRatherThanPermissionToRetry() throws Exception {
        try (var peer = new LoopbackSmtp(identity, true, script -> script.finalReply = "451-Processing\r\n250 Finished")) {
            var result = submit(peer, "TLS", mail());
            assertEquals(Outcome.ACCEPTANCE_UNKNOWN, result.outcome());
            assertEquals(1, peer.submissions);
        }
    }

    @Test void upgradesBeforeAuthAndRejectsServersWithoutMandatoryTls() throws Exception {
        try (var peer = new LoopbackSmtp(identity, false)) {
            assertEquals(Outcome.SMTP_ACCEPTED, submit(peer, "STARTTLS", mail()).outcome());
            assertTrue(peer.authenticated);
            assertTrue(peer.clearCommands.contains("STARTTLS"));
            assertFalse(peer.clearCommands.contains("AUTH"));
        }
        try (var peer = new LoopbackSmtp(identity, false, s -> s.offerStartTls = false)) {
            assertNotEquals(Outcome.SMTP_ACCEPTED, submit(peer, "STARTTLS", mail()).outcome());
            assertEquals(0, peer.authCommands); assertEquals(0, peer.submissions);
        }
    }

    @Test void neitherBadAuthenticationNorPartialEnvelopeAcceptanceSubmitsData() throws Exception {
        try (var peer = new LoopbackSmtp(identity, true, s -> s.authReply=535)) {
            assertEquals(Outcome.NOT_ACCEPTED_PERMANENT, submit(peer,"TLS",mail()).outcome());
            assertFalse(peer.authenticated); assertEquals(0,peer.dataCommands);
        }
        try (var peer = new LoopbackSmtp(identity, true, s -> s.rcptReplies=List.of(250,550,250))) {
            var result=submit(peer,"TLS",mail());
            assertEquals(Outcome.NOT_ACCEPTED_PERMANENT,result.outcome());
            assertEquals(MailTransport.TargetResult.RCPT_REJECTED,result.targets().get("B"));
            assertNotEquals(MailTransport.TargetResult.SMTP_ACCEPTED,result.targets().get("A"));
            assertEquals(0,peer.dataCommands); assertEquals(0,peer.submissions);
        }
    }

    @Test void certAndHostnameAreCheckedBeforeAnyAuthentication(@TempDir Path directory) throws Exception {
        var wrong=LoopbackSmtp.identity(directory, "DNS:other.invalid");
        for (var trusts : List.of(wrong.trustedClient(), identity.trustedClient())) {
            try (var peer=new LoopbackSmtp(wrong,true)) {
                var result=new SmtpEmailChannel(trusts).deliver(account(peer,"TLS"),LoopbackSmtp.PASSWORD,mail());
                assertNotEquals(Outcome.SMTP_ACCEPTED,result.outcome());
                peer.await(); assertEquals(0,peer.authCommands); assertEquals(0,peer.dataCommands);
            }
        }
    }

    private static Envelope mail() {
        return new Envelope("通知", "收件通知", null, List.of(new Target("A", "TO", "one@example.test"),
                new Target("B", "CC", "copy@example.test"), new Target("C", "BCC", "blind@example.test")), List.of());
    }

    private static MailTransport.Report submit(LoopbackSmtp peer, String mode, Envelope envelope) throws Exception {
        MailTransport adapter = new SmtpEmailChannel(identity.trustedClient());
        var report = adapter.deliver(account(peer, mode), LoopbackSmtp.PASSWORD, envelope);
        peer.await();
        return report;
    }

    private static SenderAccount account(LoopbackSmtp peer, String mode) {
        return new SenderAccount(UUID.randomUUID(), UUID.randomUUID(), "fixture", LoopbackSmtp.USER, null, null,
                "sender@example.test", "发件人", "reply@example.test", "127.0.0.1", peer.port(), mode,
                100, true, true, 1L, Instant.EPOCH);
    }
}
