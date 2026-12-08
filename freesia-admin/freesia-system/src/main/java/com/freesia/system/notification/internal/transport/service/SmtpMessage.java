package com.freesia.system.notification.internal.transport.service;

import com.freesia.system.notification.api.MailAttachment;
import com.freesia.system.notification.internal.account.dto.SenderAccount;
import com.freesia.system.notification.internal.delivery.service.MailTransport.Envelope;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.springframework.mail.javamail.MimeMessageHelper;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** Adapted from Velox SmtpEmailChannel's address, body, attachment and inline-resource helpers. */
record SmtpMessage(MimeMessage message, InternetAddress[] recipients) {
    private static final String UTF_8 = StandardCharsets.UTF_8.name();
    private static final String DEFAULT_INLINE_CONTENT_TYPE = "application/octet-stream";

    static SmtpMessage compose(Session session, SenderAccount account, Envelope envelope)
            throws MessagingException, UnsupportedEncodingException {
        var message = new MimeMessage(session);
        boolean inline = envelope.attachments().stream().anyMatch(MailAttachment::inline);
        boolean attached = envelope.attachments().stream().anyMatch(part -> !part.inline());
        int mode = inline ? (attached ? MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED : MimeMessageHelper.MULTIPART_MODE_RELATED)
                : (attached ? MimeMessageHelper.MULTIPART_MODE_MIXED : MimeMessageHelper.MULTIPART_MODE_NO);
        var helper = new MimeMessageHelper(message, mode, UTF_8);
        var recipients = applyAddresses(helper, account, envelope);
        helper.setSubject(header(envelope.subject()));
        applyContent(helper, envelope.text(), envelope.html());
        // Add CID parts after the body, so the body remains the related root.
        for (MailAttachment part : envelope.attachments()) {
            String type = part.contentType() == null || part.contentType().isBlank() ? null : header(part.contentType());
            if (part.inline()) {
                String cid = header(part.contentId());
                if (cid.isBlank() || cid.indexOf('<') >= 0 || cid.indexOf('>') >= 0) throw invalidHeader();
                helper.addInline(cid, part.source(), type == null ? DEFAULT_INLINE_CONTENT_TYPE : type);
            } else if (type == null) {
                helper.addAttachment(header(part.filename()), part.source());
            } else {
                helper.addAttachment(header(part.filename()), part.source(), type);
            }
        }
        message.saveChanges();
        return new SmtpMessage(message, recipients);
    }

    private static InternetAddress[] applyAddresses(MimeMessageHelper helper, SenderAccount account, Envelope envelope)
            throws MessagingException, UnsupportedEncodingException {
        var from = mailbox(account.fromAddress());
        if (account.fromName() != null && !account.fromName().isBlank()) from.setPersonal(header(account.fromName()), UTF_8);
        helper.setFrom(from);
        if (account.replyTo() != null && !account.replyTo().isBlank()) helper.setReplyTo(mailbox(account.replyTo()));
        var recipients = new ArrayList<InternetAddress>();
        for (var target : envelope.targets()) {
            var address = mailbox(target.address());
            switch (target.role()) {
                case "TO" -> helper.addTo(address);
                case "CC" -> helper.addCc(address);
                case "BCC" -> { /* envelope only; never create a Bcc header */ }
                default -> throw invalidHeader();
            }
            recipients.add(address);
        }
        return recipients.toArray(InternetAddress[]::new);
    }

    private static void applyContent(MimeMessageHelper helper, String textBody, String htmlBody) throws MessagingException {
        if (textBody == null) throw new MessagingException("Plain text is required");
        if (htmlBody == null) {
            helper.setText(textBody, false);
        } else if (helper.isMultipart()) {
            helper.setText(textBody, htmlBody);
        } else {
            // The old helper.setText(text, html) requires multipart, even with no resources.
            var alternative = new MimeMultipart("alternative");
            var plain = new MimeBodyPart();
            plain.setText(textBody, UTF_8);
            var rich = new MimeBodyPart();
            rich.setText(htmlBody, UTF_8, "html");
            alternative.addBodyPart(plain);
            alternative.addBodyPart(rich);
            helper.getMimeMessage().setContent(alternative);
        }
    }

    private static InternetAddress mailbox(String raw) throws MessagingException {
        if (!StandardCharsets.US_ASCII.newEncoder().canEncode(header(raw))) throw invalidHeader();
        var address = new InternetAddress(raw, true);
        address.validate();
        if (address.isGroup() || address.getPersonal() != null || !raw.equals(address.getAddress())) throw invalidHeader();
        return address;
    }

    private static String header(String value) throws MessagingException {
        if (value == null || value.codePoints().anyMatch(c -> Character.isISOControl(c) || c == 0x2028 || c == 0x2029)) {
            throw invalidHeader();
        }
        return value;
    }

    private static MessagingException invalidHeader() {
        return new MessagingException("Invalid mail header");
    }

    @Override public String toString() { return "SmtpMessage[redacted]"; }
}
