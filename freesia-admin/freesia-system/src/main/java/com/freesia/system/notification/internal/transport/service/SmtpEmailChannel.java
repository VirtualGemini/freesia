package com.freesia.system.notification.internal.transport.service;

import com.freesia.system.notification.internal.account.dto.SenderAccount;
import com.freesia.system.notification.internal.delivery.service.MailTransport;
import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Properties;

/** One synchronous, authenticated SMTP submission. No pooling, retry or speculative background send. */
@Component
public final class SmtpEmailChannel implements MailTransport {
    private final SSLSocketFactory socketFactory;

    /** Production uses the JSSE deployment trust store. */
    public SmtpEmailChannel() {
        this.socketFactory = null;
    }

    /** Use explicit trust anchors without changing JVM-wide trust or hostname verification. */
    SmtpEmailChannel(KeyStore trustAnchors) throws GeneralSecurityException {
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trustAnchors);
        var tls = SSLContext.getInstance("TLS");
        tls.init(null, trust.getTrustManagers(), null);
        this.socketFactory = tls.getSocketFactory();
    }

    @Override
    public Report deliver(SenderAccount account, String password, Envelope envelope) {
        var evidence = new SmtpAttemptEvidence(envelope.targets());
        if (!("TLS".equals(account.tlsMode()) || "STARTTLS".equals(account.tlsMode())) ||
                account.host() == null || account.host().isBlank() || account.port() < 1 || account.port() > 65535 ||
                account.username() == null || account.username().isBlank() || password == null || password.isEmpty()) {
            return evidence.rejected(Reason.ACCOUNT_PERMANENT);
        }
        Session session = session(account);
        SmtpMessage submission;
        try {
            submission = SmtpMessage.compose(session, account, envelope);
        } catch (Exception invalidContent) {
            return evidence.rejected(Reason.RESOURCE_FAILURE);
        }
        var smtp = new ObservedSmtpTransport(session, evidence);
        try {
            smtp.connect(account.host(), account.port(), account.username(), password);
            // Angus treats mail.smtp.auth as optional when the peer omits AUTH. Require actual AUTH success.
            if (!smtp.isSSL() || smtp.getLastReturnCode() != 235) {
                throw new AuthenticationFailedException("Authenticated TLS is required");
            }
            smtp.sendMessage(submission.message(), submission.recipients());
        } catch (MessagingException | RuntimeException failure) {
            return evidence.failure(failure, smtp.getLastReturnCode());
        } finally {
            // No asynchronous sender survives this call. QUIT failure cannot reverse a final 250 (or 5xx).
            try {
                smtp.close();
            } catch (MessagingException | RuntimeException closeFailure) {
                // Angus detaches the socket in finally. No raw SMTP text or exception chain crosses the adapter.
            }
        }
        return evidence.completed();
    }

    private Session session(SenderAccount account) {
        boolean implicit = "TLS".equals(account.tlsMode());
        var properties = new Properties();  // never inherit arbitrary JVM mail/debug/trust/sendpartial settings
        properties.setProperty("mail.smtp.ssl.enable", Boolean.toString(implicit));
        properties.setProperty("mail.smtp.starttls.enable", Boolean.toString(!implicit));
        properties.setProperty("mail.smtp.starttls.required", Boolean.toString(!implicit));
        properties.setProperty("mail.smtp.ssl.protocols", "TLSv1.3 TLSv1.2");
        properties.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        properties.setProperty("mail.smtp.socketFactory.fallback", "false");
        if (socketFactory != null) properties.put("mail.smtp.ssl.socketFactory", socketFactory);
        properties.setProperty("mail.smtp.auth", "true");
        properties.setProperty("mail.smtp.auth.mechanisms", "PLAIN LOGIN");
        properties.setProperty("mail.debug.auth.username", "false");
        properties.setProperty("mail.smtp.sendpartial", "false");
        properties.setProperty("mail.smtp.connectiontimeout", "5000");
        properties.setProperty("mail.smtp.timeout", "10000");
        properties.setProperty("mail.smtp.writetimeout", "10000");
        properties.setProperty("mail.smtp.quitwait", "false");
        // MAIL FROM is the mailbox, not the auth username or a host environment default.
        properties.setProperty("mail.smtp.from", account.fromAddress());
        return Session.getInstance(properties);
    }
}
