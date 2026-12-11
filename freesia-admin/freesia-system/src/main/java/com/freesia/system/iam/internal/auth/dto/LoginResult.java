package com.freesia.system.iam.internal.auth.dto;

import com.freesia.system.iam.internal.session.dto.SessionCredentials;
import java.util.List;

/** Internal outcome: credentials are projected through BrowserSessions, never serialized wholesale. */
public record LoginResult(SessionCredentials credentials, Challenge challenge) {
    public record Challenge(String mfaChallenge, List<String> mfaMethods, String mfaType,
                            String mfaEmailMasked, int mfaTotpDigits, int expiresInSeconds) {
        @Override public String toString() { return "Challenge[redacted]"; }
    }
    @Override public String toString() { return "LoginResult[redacted]"; }
}
