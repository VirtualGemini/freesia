package com.freesia.system.iam.internal.security.service;

import com.freesia.system.brand.api.ProductNames;
import com.freesia.framework.web.RuntimeLogMessages;
import com.freesia.system.iam.internal.security.dto.SecurityRecord;
import com.freesia.system.notification.api.MailPurpose;
import com.freesia.system.notification.api.MailRequest;
import com.freesia.system.notification.api.MailSender;
import com.freesia.system.notification.api.MailSource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class SecurityNotices {
    private final ProductNames products;
    private final MailSender mail;
    private final RuntimeLogMessages logs;

    public SecurityNotices(MailSender mail, RuntimeLogMessages logs, ProductNames products) {
        this.products = products;
        this.mail = mail;
        this.logs = logs;
    }

    String notify(SecurityRecord account, String email, MailPurpose purpose, MailSource source) {
        return notify(account.username(), account.language(), email, purpose, source);
    }

    public String notify(String username, String language, String email, MailPurpose purpose, MailSource source) {
        if (email == null) return "NOT_REQUIRED";
        var delivery = mail.deliver(new MailRequest(purpose, language, List.of(email), List.of(), List.of(),
                null, null, null, Map.of("username", username, "appName", products.forLanguage(language)), List.of(), source));
        if (delivery.receipt() != null) return delivery.receipt().result().name();
        String outcome = switch (delivery.failure()) {
            case REJECTED, ADMISSION_UNCONFIRMED -> "NOT_ATTEMPTED";
            case UNKNOWN -> "UNCONFIRMED";
        };
        org.slf4j.LoggerFactory.getLogger(SecurityNotices.class).warn(logs.resolve("iam.message.log.notice-failed",
                purpose, outcome, delivery.failure()));
        return outcome;
    }
}
