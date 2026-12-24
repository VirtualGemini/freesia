package com.freesia.system.notification.internal.credential.service;

import com.freesia.common.error.ApiException;
import com.freesia.system.notification.internal.management.dto.MailErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class MailCredentialsTest {
    @Test
    void sealedPasswordRemainsBoundToAccountAndKeyVersion() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String encoded = Base64.getEncoder().encodeToString(key);
        var credentials = new MailCredentials(new MockEnvironment()
                .withProperty("freesia.mail.credentials.current", "v1")
                .withProperty("freesia.mail.credentials.keys.v1", encoded)
                .withProperty("freesia.mail.credentials.keys.v2", encoded));
        UUID account = UUID.randomUUID();
        String password = UUID.randomUUID().toString();
        var sealed = credentials.encrypt(account, password);

        assertThat(credentials.decrypt(account, sealed)).isEqualTo(password);
        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> credentials.decrypt(UUID.randomUUID(), sealed))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(MailErrorCode.SECRET_UNAVAILABLE));
        var otherVersion = new MailCredentials.Sealed("v2", sealed.cipher());
        assertThatExceptionOfType(ApiException.class).isThrownBy(() -> credentials.decrypt(account, otherVersion))
                .satisfies(error -> assertThat(error.errorCode()).isEqualTo(MailErrorCode.SECRET_UNAVAILABLE));
    }
}
