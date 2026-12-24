package com.freesia.system.iam.internal.token.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TokenDigestsTest {
    @Test
    void existingRecoveryCodesAndScopedKeysKeepTheirUtf8LowercaseHexEncoding() {
        assertThat(TokenDigests.digest("ABCD-0123"))
                .isEqualTo("ecf487894c9bd06255239e9c75ddfcfbb900ea4d12f3acca6ef114279cb1fb5e");
        assertThat(TokenDigests.digest("测试\0::1"))
                .isEqualTo("e2de943b2783afc7810577c5c30f75ff68362c380709c3b44112e22a149b6be9");
    }
}
