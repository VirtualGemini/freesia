package com.freesia.system.iam.internal.security.service;

import com.freesia.system.brand.api.ProductNames;
import com.freesia.common.error.ApiException;
import com.freesia.system.audit.api.OperationTransactions.RequiresConfirmedCommit;
import com.freesia.common.error.CommonErrorCode;
import com.freesia.system.audit.api.Creator;
import com.freesia.system.iam.internal.security.dto.SecurityChange;
import com.freesia.system.iam.internal.security.dto.SecurityError;
import com.freesia.system.iam.internal.security.dto.SecurityInputs;
import com.freesia.system.iam.internal.security.mapper.SecurityWrites;
import com.freesia.system.iam.internal.security.query.SecurityQueries;
import com.freesia.system.iam.internal.token.service.TokenDigests;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

@Component
public class TotpSettings {
    private final ProductNames products;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SecurityActions actions;
    private final SecurityQueries queries;
    private final SecurityWrites writes;
    private final SecurityProofs proofs;
    private final Factors factors;
    private final Totp totp;
    private final TotpSecrets secrets;
    private final SecuritySessions revocations;

    public TotpSettings(SecurityActions actions, SecurityQueries queries, SecurityWrites writes,
                        SecurityProofs proofs, Factors factors, Totp totp, TotpSecrets secrets,
                        SecuritySessions revocations, ProductNames products) {
        this.products = products;
        this.actions = actions;
        this.queries = queries;
        this.writes = writes;
        this.proofs = proofs;
        this.factors = factors;
        this.totp = totp;
        this.secrets = secrets;
        this.revocations = revocations;
    }

    public record ProvisionResult(String proofTicket, int expiresInSeconds, String secret, String otpAuthUri,
                                  String issuer, String accountName, int digits, int periodSeconds, String algorithm) implements RequiresConfirmedCommit {
        @Override public String toString() { return "ProvisionResult[redacted]"; }
    }

    public record RecoveryResult(List<String> recoveryCodes, boolean requiresLogin) {
        @Override public String toString() { return "RecoveryResult[redacted]"; }
    }

    public ProvisionResult provision(UUID owner, String access, SecurityInputs.Provision input, String trace) {
        return actions.run(owner, access, "iam:security:totp-provision", trace, current -> {
            if (input.mode() != null && !"enable".equals(input.mode())) throw new ApiException(CommonErrorCode.BAD_REQUEST);
            if (current.state().totpEnabled()) throw new ApiException(SecurityError.STATE_CHANGED);
            factors.requirePassword(current, input.currentPassword());
            if (current.state().hasFactor()) factors.verify(current, input.factor(), input.code(), "TOTP_ENABLE");
            String secret = totp.secret();
            var sealed = secrets.encrypt(owner, secret);
            String ticket = proofs.issue(current, "TOTP_ENABLE", sealed.cipher(), sealed.version());
            String issuer = products.forLanguage(current.language());
            return new ProvisionResult(ticket, SecurityProofs.TTL, secret, totp.uri(secret, current.username(), issuer),
                    issuer, current.username(), 6, 30, "SHA1");
        });
    }

    public RecoveryResult confirmTotp(UUID owner, String access, SecurityInputs.Confirm input, String trace) {
        return actions.run(owner, access, "iam:security:totp-bind", trace, current -> {
            var proof = proofs.require(input.proofTicket(), current, "TOTP_ENABLE");
            if (current.state().totpEnabled()) throw new ApiException(SecurityError.STATE_CHANGED);
            String secret = secrets.decrypt(owner, proof.keyVersion(), proof.cipher());
            long step = totp.verify(secret, input.code());
            // A pending proof may predate an operator rotation. Persist only under the current key,
            // and leave the proof unconsumed if that deployment key is unavailable.
            var sealed = secrets.encrypt(owner, secret);
            proofs.consume(input.proofTicket(), proof);
            var creator = new Creator(owner, current.username());
            writes.ensure(owner, creator);
            writes.bindTotp(owner, sealed.cipher(), sealed.version());
            UUID binding = queries.state(owner).bindingId();
            if (writes.consumeStep(binding, step, creator) != 1) throw new ApiException(SecurityError.CODE_REPLAYED);
            List<String> recovery = replaceRecovery(owner, binding, creator);
            revocations.revokeGeneration(owner);
            return new RecoveryResult(recovery, true);
        });
    }

    public SecurityChange disableTotp(UUID owner, String access, SecurityInputs.Proof input, String trace) {
        return actions.run(owner, access, "iam:security:totp-disable", trace, current -> {
            factors.requirePassword(current, input.currentPassword());
            factors.verify(current, "totp", input.code(), "TOTP_DISABLE");
            writes.clearRecovery(owner);
            writes.clearTotp(owner);
            revocations.revokeOthers(owner, access);
            return new SecurityChange(true, false, "NOT_REQUIRED");
        });
    }

    public RecoveryResult regenerate(UUID owner, String access, SecurityInputs.Proof input, String trace) {
        return actions.run(owner, access, "iam:security:recovery-regenerate", trace, current -> {
            factors.requirePassword(current, input.currentPassword());
            factors.verify(current, "totp", input.code(), "RECOVERY_REGENERATE");
            List<String> recovery = replaceRecovery(owner, current.state().bindingId(), new Creator(owner, current.username()));
            writes.advance(owner);
            return new RecoveryResult(recovery, false);
        });
    }

    private List<String> replaceRecovery(UUID owner, UUID binding, Creator creator) {
        var unique = new LinkedHashSet<String>();
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        while (unique.size() < 12) {
            StringBuilder code = new StringBuilder(9);
            for (int i = 0; i < 8; i++) {
                if (i == 4) code.append('-');
                code.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
            }
            unique.add(code.toString());
        }
        writes.clearRecovery(owner);
        for (String code : unique) writes.addRecovery(owner, binding, TokenDigests.digest(code), creator);
        return List.copyOf(unique);
    }
}
