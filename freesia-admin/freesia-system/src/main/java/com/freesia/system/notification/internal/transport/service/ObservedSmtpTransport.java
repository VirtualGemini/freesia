package com.freesia.system.notification.internal.transport.service;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import org.eclipse.angus.mail.smtp.SMTPTransport;

import java.util.logging.Logger;

/** Angus owns commands, TLS, authentication, escaping and the DATA stream; record only their boundaries. */
final class ObservedSmtpTransport extends SMTPTransport {
    // Angus uses the subclass package for JUL, independently of mail.debug. A parent logger at TRACE must
    // not enable its raw wire dump (which includes Bcc, body, and server text). Keep both loggers pinned.
    private static final Logger SMTP_LOG = privateLogger(ObservedSmtpTransport.class.getPackageName());
    private static final Logger WIRE_LOG = privateLogger(SMTP_LOG.getName() + ".protocol");
    private final SmtpAttemptEvidence evidence;

    ObservedSmtpTransport(Session session, SmtpAttemptEvidence evidence) {
        super(session, null);
        this.evidence = evidence;
    }

    private static Logger privateLogger(String name) {
        var logger = Logger.getLogger(name);
        logger.setFilter(ignored -> false);
        logger.setLevel(java.util.logging.Level.OFF);
        return logger;
    }

    @Override protected boolean ehlo(String domain) throws MessagingException {
        boolean ehlo = super.ehlo(domain);
        // Never reuse capabilities from the pre-TLS EHLO if post-upgrade negotiation fails.
        if (isSSL() && (!ehlo || !(supportsExtension("AUTH") || supportsExtension("AUTH=LOGIN")))) {
            throw new AuthenticationFailedException("AUTH not available over TLS");
        }
        return ehlo;
    }

    @Override protected void startTLS() throws MessagingException {
        // Angus may try STARTTLS a second time after an AUTH/530. That is not a new sending opportunity.
        if (isSSL()) throw new AuthenticationFailedException("AUTH rejected over TLS");
        super.startTLS();
    }

    @Override protected void sendCommand(String command) throws MessagingException {
        evidence.command(command);
        super.sendCommand(command);
    }

    @Override protected int readServerResponse() throws MessagingException {
        int code = super.readServerResponse();
        // The provider parses only the first reply code. Treat inconsistent/unfinished multiline
        // replies as protocol uncertainty instead of authorizing another submission after DATA.
        if (code >= 0 && !consistentReply(code, getLastServerResponse())) {
            evidence.reply(-1);
            throw new MessagingException("Unconfirmed SMTP reply");
        }
        evidence.reply(code);
        return code;
    }

    private static boolean consistentReply(int code, String raw) {
        if (raw == null || raw.isEmpty()) return false;
        String prefix = Integer.toString(code);
        if (prefix.length() != 3) return false;
        int start = 0;
        while (start < raw.length()) {
            int lf = raw.indexOf('\n', start);
            int end = lf < 0 ? raw.length() : lf;
            if (end > start && raw.charAt(end - 1) == '\r') end--;
            boolean last = lf < 0 || lf + 1 == raw.length();
            if (end - start < 3 || !raw.startsWith(prefix, start)) return false;
            if (end - start == 3) return last;
            if (raw.charAt(start + 3) != (last ? ' ' : '-')) return false;
            if (last) return true;
            start = lf + 1;
        }
        return false;
    }
}
