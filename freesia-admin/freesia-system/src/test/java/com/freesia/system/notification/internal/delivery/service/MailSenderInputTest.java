package com.freesia.system.notification.internal.delivery.service;

import com.freesia.common.audit.OperationAudit;
import com.freesia.common.error.ApiException;
import com.freesia.system.brand.api.ProductNames;
import com.freesia.system.notification.api.*;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** Fast public-boundary checks. Persistence and the transport are intentionally absent: invalid input must not reach either. */
class MailSenderInputTest {
    private static final ProductNames PRODUCTS = () -> new ProductNames.Snapshot("Freesia", "Freesia");

    private final MailSender sender = new DeliverMail(new MailInputs(null), new ManagedMailExecutor(), null, null, null, null, null, PRODUCTS);

    @Test void synchronousFailuresUseErrorIdentityNotSharedCodes() {
        var invalid = sender.deliver(request(List.of("invalid"), null, List.of()));
        assertEquals(MailDelivery.Transport.NOT_ACCEPTED, invalid.transport());
        assertEquals(MailDelivery.Failure.ADMISSION_UNCONFIRMED,
                DeliverMail.classify(new ApiException(MailErrorCode.PERSISTENCE_UNCONFIRMED)));
        for (var error : List.of(MailErrorCode.SAVE_UNCONFIRMED, MailErrorCode.DELETE_UNCONFIRMED)) {
            assertEquals(MailErrorCode.PERSISTENCE_UNCONFIRMED.code(), error.code());
            assertEquals(MailDelivery.Failure.UNKNOWN, DeliverMail.classify(new ApiException(error)));
        }
        assertEquals(MailDelivery.Failure.UNKNOWN, DeliverMail.classify(new IllegalStateException()));
    }

    @Test void invalidPurposeAndSourceKeepTheSamePublicErrorAndAuditIdentity() {
        denied(() -> MailPurpose.require(null));
        denied(() -> MailPurpose.require("UNKNOWN"));
        denied(() -> new MailSource(null, "not-an-ip", null));
        denied(() -> new MailSource(null, null, "short"));
        var error = MailInputError.INVALID_INPUT;
        assertEquals(12001, error.code());
        assertEquals(400, error.httpStatus());
        assertEquals("notification.error.invalid-input", error.i18nKey());
        assertEquals("MAIL_INVALID_INPUT", OperationAudit.failure(new ApiException(error)));
    }

    @Test void rejectsThe101stEntryBeforeDeduplicationAlsoInAsyncMode() {
        denied(() -> sender.sendAsync(request(Collections.nCopies(101, "target@example.test"), null, List.of())));
    }
    @Test void rejectsAmbiguousAddressesBeforeAnyAuditOrQueueAdmission() {
        for (String address : Arrays.asList(null, "", "\r\naddr@example.test", "addr@example.test\t", "xx <addr@example.test>",
                "addr@example.test,second@example.test", "addr@例子.test", "a..b@example.test", "missing-domain@")) {
            denied(() -> sender.send(request(Collections.singletonList(address), null, List.of())));
        }
        denied(() -> sender.send(request(List.of("Case@EXAMPLE.test"), List.of("Case@example.TEST"), List.of())));
    }
    @Test void rejectsMissingToEvenWhenCopiesExistBeforeSyncSendOrAsyncAcceptance() {
        for (List<String> to : Arrays.<List<String>>asList(null, List.of())) {
            for (var copies : List.of(
                    List.of(List.of("copy@example.test"), List.<String>of()),
                    List.of(List.<String>of(), List.of("blind@example.test")),
                    List.of(List.<String>of(), List.<String>of()))) {
                var request = new MailRequest(MailPurpose.NOTIFICATION, "en", to, copies.get(0), copies.get(1),
                        "title", "text", null, null, List.of(), MailSource.system());
                denied(() -> sender.send(request));
                denied(() -> sender.sendAsync(request));
            }
        }
    }
    @Test void historicalRegistrationPurposeCannotSendNewMail() {
        var request = new MailRequest(MailPurpose.REGISTER_CODE, "en", List.of("one@example.test"), null, null,
                null, null, null, Map.of("code", "123456"), List.of(), MailSource.system());
        denied(() -> sender.send(request));
        denied(() -> sender.sendAsync(request));
    }
    @Test void refusesAsyncCodesAndNonCanonicalLanguageAtThePublicSeam() {
        denied(() -> sender.sendAsync(new MailRequest(MailPurpose.LOGIN_CODE, "en", List.of("one@example.test"), null, null,
                null, null, null, Map.of(), null, MailSource.system())));
        denied(() -> sender.send(new MailRequest(MailPurpose.NOTIFICATION, "zh-CN", List.of("one@example.test"), null, null,
                "title", "text", null, null, null, MailSource.system())));
    }
    @Test void closesTheResourceEvenWhenItsSuppliedLengthWouldExhaustThePerMessageBudget() {
        var closed = new AtomicBoolean();
        var part = MailAttachment.attachment("large.bin", () -> new ByteArrayInputStream(new byte[8 * 1024 * 1024 + 1]) {
            @Override public void close() { closed.set(true); }
        }, "application/octet-stream");
        denied(() -> sender.sendAsync(request(List.of("first@example.test"), null, List.of(part))));
        assertTrue(closed.get());
    }
    @Test void preservesKnownSmtpResultAlongsideIndependentConfirmationFlagsOnTheWire() {
        var id = UUID.randomUUID();
        var json = JsonMapper.builder().build().valueToTree(new MailResult(id, MailResult.Acceptance.ACCEPTED,
                MailResult.Result.SMTP_ACCEPTED, false, false, 1));
        assertEquals(id.toString(), json.path("id").asString());
        assertEquals("SMTP_ACCEPTED", json.path("result").asString());
        assertEquals("ACCEPTED", json.path("acceptance").asString());
        assertFalse(json.path("recordConfirmed").asBoolean());
        assertFalse(json.path("auditConfirmed").asBoolean());
        assertTrue(json.path("attemptCount").isIntegralNumber());
    }
    private static MailRequest request(List<String> to, List<String> bcc, List<MailAttachment> parts) {
        return new MailRequest(MailPurpose.NOTIFICATION, "en", to, null, bcc, "title", "text", null, null, parts, MailSource.system());
    }
    private static void denied(Runnable call) {
        assertSame(MailInputError.INVALID_INPUT, assertThrows(ApiException.class, call::run).errorCode());
    }
}
