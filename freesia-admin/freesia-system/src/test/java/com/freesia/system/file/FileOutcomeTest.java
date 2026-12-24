package com.freesia.system.file;

import com.freesia.common.audit.OperationAudit;
import com.freesia.system.file.internal.management.dto.FileError;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FileOutcomeTest {
    @Test
    void onlyAnUnconfirmedCommitPreventsCompensationNotEveryUnavailableResponse() {
        var failure = FileError.UNCERTAIN.error();
        assertThat(FileError.unconfirmed(failure)).isTrue();
        assertThat(failure.errorCode().code()).isEqualTo(13008);
        assertThat(failure.errorCode().httpStatus()).isEqualTo(503);
        assertThat(failure.errorCode().i18nKey()).isEqualTo("file.error.uncertain");
        assertThat(OperationAudit.failure(failure)).isEqualTo("FILE_UNCERTAIN");
        assertThat(FileError.unconfirmed(FileError.NO_TARGET.error())).isFalse();
        assertThat(FileError.unconfirmed(new IllegalStateException())).isFalse();
    }
}
