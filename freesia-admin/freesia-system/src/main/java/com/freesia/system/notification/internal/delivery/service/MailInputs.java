package com.freesia.system.notification.internal.delivery.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.api.*;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import com.freesia.system.notification.internal.template.dto.RenderedMail;
import com.freesia.system.notification.internal.template.service.HtmlMailContent;
import com.freesia.system.notification.internal.template.service.MailTemplates;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.*;
import java.util.regex.Pattern;

/** Resolve everything that could invalidate an async request before admitting it. No URL/path fetches. */
@Component
final class MailInputs {
    private static final int MAX_RESOURCE_BYTES = 8 * 1024 * 1024;
    private static final int MAX_BODY_CHARS = 512 * 1024;
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Pattern MEDIA_TYPE = Pattern.compile("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-]+");
    private final MailTemplates templates;

    MailInputs(MailTemplates templates) { this.templates = templates; }

    MailTransport.Envelope prepare(MailRequest request, boolean test, boolean async) {
        if (request == null || request.source() == null || request.purpose() == null
                || !("zh".equals(request.language()) || "en".equals(request.language()))
                || request.purpose() == MailPurpose.REGISTER_CODE
                || (request.purpose() == MailPurpose.ACCOUNT_TEST) != test
                || (test && request.source().actorId() == null)
                || (async && request.purpose().isCode())) throw invalid();
        List<MailTransport.Target> targets = recipients(request, test || request.purpose().isCode());
        RenderedMail content;
        if (request.purpose().isTemplate()) {
            if (request.subject() != null || request.text() != null || request.html() != null) throw invalid();
            content = templates.render(request.purpose(), request.language(), request.variables() == null ? Map.of() : request.variables());
        } else {
            if (request.variables() != null && !request.variables().isEmpty()) throw invalid();
            String text = request.text();
            if (request.html() != null) {
                if (request.html().length() > MAX_BODY_CHARS) throw invalid();
                String extracted = HtmlMailContent.plainText(request.html());
                if (text == null) text = extracted;
            }
            content = new RenderedMail(request.subject(), request.html(), text);
        }
        header(content.subject(), 500);
        if (content.text() == null || content.text().isBlank() || content.text().length() > MAX_BODY_CHARS
                || (content.html() != null && content.html().length() > MAX_BODY_CHARS)) throw invalid();
        return new MailTransport.Envelope(content.subject(), content.text(), content.html(), targets, resources(request.attachments()));
    }

    private static List<MailTransport.Target> recipients(MailRequest request, boolean single) {
        List<String> to = request.to(), cc = request.cc() == null ? List.of() : request.cc(),
                bcc = request.bcc() == null ? List.of() : request.bcc();
        if (to == null || to.isEmpty()) throw invalid();
        long entries = (long) to.size() + cc.size() + bcc.size();
        if (entries > 100 || (single && entries != 1)) throw invalid();
        var roles = new LinkedHashMap<String, String>();
        add(roles, "TO", to); add(roles, "CC", cc); add(roles, "BCC", bcc);
        var allocated = new HashSet<String>();
        var targets = new ArrayList<MailTransport.Target>();
        roles.forEach((address, role) -> {
            String code;
            do {
                var value = new StringBuilder(16);
                for (int i = 0; i < 16; i++) value.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
                code = value.toString();
            } while (!allocated.add(code));
            targets.add(new MailTransport.Target(code, role, address));
        });
        return targets;
    }

    private static void add(Map<String, String> roles, String role, List<String> addresses) {
        for (String input : addresses) {
            if (input == null || input.chars().anyMatch(c -> c < 32 || c > 126)) throw invalid();
            String raw = input.trim(); // only ordinary ASCII spaces survive the preceding check
            int at = raw.lastIndexOf('@');
            if (at < 1 || at > 64 || raw.length() > 254 || at == raw.length() - 1) throw invalid();
            try {
                var parsed = new InternetAddress(raw, true);
                parsed.validate();
                if (parsed.isGroup() || parsed.getPersonal() != null || !raw.equals(parsed.getAddress())) throw invalid();
            } catch (AddressException badAddress) { throw invalid(); }
            String canonical = raw.substring(0, at + 1) + raw.substring(at + 1).toLowerCase(Locale.ROOT);
            String previous = roles.putIfAbsent(canonical, role);
            if (previous != null && !previous.equals(role)) throw invalid();
        }
    }

    private static List<MailAttachment> resources(List<MailAttachment> parts) {
        if (parts == null || parts.isEmpty()) return List.of();
        if (parts.size() > 16) throw invalid();
        var ids = new HashSet<String>();
        var captured = new ArrayList<MailAttachment>();
        int remaining = MAX_RESOURCE_BYTES;
        for (var part : parts) {
            if (part == null || part.source() == null) throw invalid();
            header(part.filename(), 255);
            if (part.contentType() != null && !MEDIA_TYPE.matcher(part.contentType()).matches()) throw invalid();
            if (part.inline() && (!part.contentId().matches("[A-Za-z0-9._+@-]{1,200}") || !ids.add(part.contentId()))) throw invalid();
            // Unlike the old unbounded readAllBytes, even an incorrectly sized source is bounded and closed.
            try (InputStream stream = part.source().getInputStream()) {
                byte[] bytes = stream.readNBytes(remaining + 1);
                if (bytes.length > remaining) throw invalid();
                remaining -= bytes.length;
                captured.add(new MailAttachment(part.filename(), part.contentType(), () -> new ByteArrayInputStream(bytes), part.contentId()));
            } catch (IOException | RuntimeException unavailable) { throw invalid(); }
        }
        return List.copyOf(captured);
    }

    private static void header(String value, int max) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > max
                || value.codePoints().anyMatch(c -> Character.isISOControl(c) || c == 0x2028 || c == 0x2029)) throw invalid();
    }
    static ApiException invalid() { return new ApiException(MailErrorCode.INVALID_INPUT); }
}
