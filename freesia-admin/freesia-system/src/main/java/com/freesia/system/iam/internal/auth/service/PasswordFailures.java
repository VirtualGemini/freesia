package com.freesia.system.iam.internal.auth.service;

import com.freesia.system.iam.internal.verification.service.VerificationFailures;
import org.springframework.stereotype.Component;

/** Password login uses the same atomic transitions as other configured verification scenes. */
@Component
class PasswordFailures {
    private final VerificationFailures failures;
    PasswordFailures(VerificationFailures failures) { this.failures=failures; }
    void check(String username,String ip) { failures.check("password",username,ip); }
    void failed(String username,String ip) { failures.failed("password",username,ip); }
    void succeeded(String username,String ip) { failures.succeeded("password",username,ip); }
}
