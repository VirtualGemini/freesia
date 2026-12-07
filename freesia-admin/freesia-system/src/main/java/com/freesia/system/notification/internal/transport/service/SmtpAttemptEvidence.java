package com.freesia.system.notification.internal.transport.service;

import com.freesia.system.notification.internal.delivery.service.MailTransport.Outcome;
import com.freesia.system.notification.internal.delivery.service.MailTransport.Reason;
import com.freesia.system.notification.internal.delivery.service.MailTransport.Report;
import com.freesia.system.notification.internal.delivery.service.MailTransport.Target;
import com.freesia.system.notification.internal.delivery.service.MailTransport.TargetResult;
import jakarta.mail.AuthenticationFailedException;

import javax.net.ssl.SSLException;
import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Safe replacement for Velox DefaultEmailExceptionTranslator: use actual replies, never regex a diagnostic. */
final class SmtpAttemptEvidence {
    private enum Phase { CONNECT, MAIL, RCPT, DATA, BODY, FINAL_REPLY }
    private final List<String> codes;
    private final Map<String, TargetResult> targets = new LinkedHashMap<>();
    private Phase phase = Phase.CONNECT;
    private int reply;
    private boolean awaiting;
    private int submittedRecipients;
    private boolean addressTemporary, addressPermanent;

    SmtpAttemptEvidence(List<Target> recipients) {
        codes = recipients.stream().map(Target::code).toList();
        codes.forEach(code -> targets.put(code, TargetResult.NOT_ATTEMPTED));
    }

    void command(String cmd) {
        // Never retain or parse diagnostic text, AUTH credentials, or the address in a command. Angus
        // issues one RCPT at a time in the order of the explicit, already validated envelope.
        if (cmd.startsWith("MAIL FROM:")) phase = Phase.MAIL;
        else if (cmd.startsWith("RCPT TO:")) {
            phase = Phase.RCPT;
            targets.put(codes.get(submittedRecipients++), TargetResult.NOT_ACCEPTED);
        } else if (cmd.equals("DATA")) phase = Phase.DATA;
        else if (cmd.equals(".")) phase = Phase.FINAL_REPLY;
        else {
            awaiting = false; // in particular, don't overwrite a rejection with the response to RSET/QUIT
            return;
        }
        awaiting = true;
        reply = 0;
    }

    void reply(int code) {
        if (!awaiting) return;
        awaiting = false;
        reply = code;
        if (phase == Phase.RCPT) {
            String target = codes.get(submittedRecipients - 1);
            if (code / 100 == 2) targets.put(target, TargetResult.RCPT_GRANTED);
            if (code / 100 == 4 || code / 100 == 5) {
                targets.put(target, TargetResult.RCPT_REJECTED);
                // 421 is service shutdown (not a bad recipient), even in reply to RCPT.
                if (code != 421) {
                    addressTemporary |= code / 100 == 4;
                    addressPermanent |= code / 100 == 5;
                }
            }
        } else if (phase == Phase.DATA && code == 354) {
            phase = Phase.BODY;
        }
    }

    Report completed() {
        return phase == Phase.FINAL_REPLY && reply == 250 ? accepted() : unknown();
    }

    Report failure(Exception failure, int connectReply) {
        if (phase == Phase.FINAL_REPLY) {
            if (reply == 250) return accepted();
            // Only an explicit negative final reply proves rejection. EOF, timeout, or an unexpected reply
            // after the terminator is *not* a safe retry, even if Angus calls the addresses validUnsent.
            if (reply / 100 != 4 && reply / 100 != 5) return unknown();
            return dataRejection();
        }
        if (phase == Phase.DATA && (reply / 100 == 4 || reply / 100 == 5)) return dataRejection();
        if (addressPermanent) return rejected(Reason.ADDRESS_PERMANENT);
        if (addressTemporary) return temporary(Reason.ADDRESS_TEMPORARY);
        if (phase == Phase.BODY) {
            // No terminating dot has been issued. A local read/serialization failure isn't an account fault.
            return connectionFailure(failure) ? temporary(Reason.ACCOUNT_TEMPORARY) : rejected(Reason.RESOURCE_FAILURE);
        }
        int code = phase == Phase.CONNECT ? connectReply : reply;
        if (causedBy(failure, SSLException.class)) return rejected(Reason.ACCOUNT_PERMANENT);
        if (code / 100 == 4) return temporary(Reason.ACCOUNT_TEMPORARY);
        if (code / 100 == 5 || failure instanceof AuthenticationFailedException) return rejected(Reason.ACCOUNT_PERMANENT);
        if (connectionFailure(failure) || code == -1) return temporary(Reason.ACCOUNT_TEMPORARY);
        // Before DATA ends the peer cannot have accepted. Do not retry unsupported TLS/protocol/config.
        return rejected(Reason.ACCOUNT_PERMANENT);
    }

    private Report dataRejection() {
        targets.replaceAll((code, result) -> TargetResult.NOT_ACCEPTED);
        if (reply == 421) return temporary(Reason.ACCOUNT_TEMPORARY);
        return reply / 100 == 4 ? temporary(Reason.MESSAGE_REJECTED) : rejected(Reason.MESSAGE_REJECTED);
    }

    private Report accepted() {
        targets.replaceAll((code, result) -> TargetResult.SMTP_ACCEPTED);
        return report(Outcome.SMTP_ACCEPTED, Reason.ACCEPTED);
    }

    private Report unknown() {
        targets.replaceAll((code, result) -> TargetResult.ACCEPTANCE_UNKNOWN);
        return report(Outcome.ACCEPTANCE_UNKNOWN, Reason.TRANSPORT_UNKNOWN);
    }

    Report rejected(Reason reason) { return report(Outcome.NOT_ACCEPTED_PERMANENT, reason); }
    private Report temporary(Reason reason) { return report(Outcome.NOT_ACCEPTED_TEMPORARY, reason); }

    private Report report(Outcome outcome, Reason reason) {
        // Report becomes observable only after the synchronous adapter returns through its close/finally.
        return new Report(outcome, reason, Map.copyOf(targets), true);
    }

    private static boolean connectionFailure(Throwable ex) {
        return causedBy(ex, SocketException.class) || causedBy(ex, SocketTimeoutException.class)
                || causedBy(ex, UnknownHostException.class) || causedBy(ex, java.io.EOFException.class);
    }

    private static boolean causedBy(Throwable failure, Class<? extends IOException> type) {
        // Adapt the original bounded-cause classification to exception types; never export getMessage().
        for (int depth = 0; failure != null && depth < 16; depth++, failure = failure.getCause()) {
            if (type.isInstance(failure)) return true;
        }
        return false;
    }
}
