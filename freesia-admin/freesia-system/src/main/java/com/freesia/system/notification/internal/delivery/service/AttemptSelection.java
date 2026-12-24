package com.freesia.system.notification.internal.delivery.service;

import com.freesia.common.error.ApiException;
import com.freesia.framework.security.GlobalResourceAccess;
import com.freesia.system.notification.internal.account.dto.SenderAccount;
import com.freesia.system.notification.internal.account.query.MailAccounts;
import com.freesia.system.notification.internal.credential.service.MailCredentials;
import com.freesia.system.notification.internal.delivery.mapper.MailHealthWrites;
import com.freesia.system.notification.internal.delivery.query.DeliveryQueries;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import com.freesia.system.notification.internal.management.service.MailManagement;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.function.Consumer;

@Component
final class AttemptSelection implements com.freesia.system.notification.api.MailAvailability {
    private final MailManagement management;
    private final GlobalResourceAccess access;
    private final MailAccounts accounts;
    private final MailCredentials credentials;
    private final DeliveryQueries queries;
    private final MailHealthWrites health;
    private final DeliveryLedger ledger;
    private final String owner;

    AttemptSelection(MailManagement management, GlobalResourceAccess access, MailAccounts accounts, MailCredentials credentials,
                     DeliveryQueries queries, MailHealthWrites health, DeliveryLedger ledger, MailExecutionOwner owner) {
        this.management = management; this.access = access; this.accounts = accounts; this.credentials = credentials;
        this.queries = queries; this.health = health; this.ledger = ledger; this.owner = owner.id();
    }

    @Override public boolean available() {
        for (var candidate : accounts.availableCandidates()) {
            try {
                decrypt(candidate);
                return true;
            } catch (ApiException failure) {
                if (failure.errorCode() != MailErrorCode.SECRET_UNAVAILABLE) throw failure;
            }
        }
        return false;
    }

    private String decrypt(SenderAccount account) {
        return credentials.decrypt(account.id(), new MailCredentials.Sealed(account.secretKeyVersion(), account.secretCipher()));
    }

    record Prepared(DeliveryLedger.Attempt ticket, SenderAccount account, String password) {
        @Override public String toString() { return "Prepared[redacted]"; }
    }

    Prepared next(UUID message, UUID specified, UUID testActor, UUID sticky, Set<UUID> tried, int targetCount,
                  Consumer<DeliveryLedger.Attempt> beforeCommit) {
        // The whole selection, including the candidate order, takes the same shared lock as authorization
        // reads. Configuration/grant writers take its exclusive counterpart. No caller holds it over SMTP.
        return management.transaction(() -> {
            access.lockGrants(false);
            boolean test = specified != null;
            if (test) management.require(testActor, "system:mail-account:test");
            List<UUID> ids = test ? List.of(specified) : sticky != null ? List.of(sticky)
                    : accounts.candidates().stream().map(SenderAccount::id)
                            .sorted(Comparator.comparing(tried::contains)).toList();
            boolean missingKey = false;
            for (UUID id : ids) {
                SenderAccount account = accounts.getForAttempt(id, test);
                if (account == null) continue;
                String password;
                try { password = decrypt(account); }
                catch (ApiException failure) {
                    if (failure.errorCode() != MailErrorCode.SECRET_UNAVAILABLE || test) throw failure;
                    missingKey = true;
                    continue; // no claim, no transport and no health penalty
                }
                long epoch = 0;
                UUID trial = null;
                if (!test) {
                    var normal = queries.normalGeneration(id, account.configVersion());
                    if (normal.isPresent()) epoch = normal.get();
                    else {
                        trial = UUID.randomUUID();
                        Long claimed = health.claim(id, account.configVersion(), trial, owner);
                        if (claimed == null) continue;
                        epoch = claimed;
                    }
                }
                var ticket = ledger.prepare(message, account, epoch, trial, owner, test, targetCount);
                beforeCommit.accept(ticket);
                return new Prepared(ticket, account, password);
            }
            throw new ApiException(test ? MailErrorCode.NOT_FOUND : missingKey ? MailErrorCode.SECRET_UNAVAILABLE : MailErrorCode.NO_ACCOUNT);
        });
    }
}
