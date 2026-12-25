package com.freesia.system.audit;

import com.freesia.system.audit.api.OperationContext.Archive;
import com.freesia.system.audit.internal.operation.dto.OperationContexts;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OperationContextTest {
    private static final String TARGET = "LOG_ARCHIVE";
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    private static Archive snapshot(String name) {
        return new Archive("LOGIN", "AUTO", START, START.plusSeconds(1), name, 1, 0, null, null, null);
    }

    @Test void onlyCanonicalTypedSnapshotsAreReadable() {
        var context = snapshot("归档 01");
        var json = OperationContexts.encode(TARGET, context);
        assertThat(OperationContexts.read(TARGET, json)).isEqualTo(context);
        assertThat(OperationContexts.read("FILE", json)).isNull();
        assertThat(OperationContexts.read(TARGET, null)).isNull();
        assertThat(OperationContexts.encode(TARGET, null)).isNull();
        assertThatThrownBy(() -> OperationContexts.encode("FILE", context)).isInstanceOf(IllegalArgumentException.class);
        for (var invalid : List.of("{}", "[]", "null", "not json", "x".repeat(2049),
                json.replace("{", "{\"token\":\"secret\","), json.replace("归档 01", "https://user:pass@host"),
                json.replace("\"processedRecords\":0", "\"processedRecords\":\"0\""),
                json.replace("AUTO", "arbitrary"), json.replace("LOGIN", "API_KEY"))) {
            assertThat(OperationContexts.read(TARGET, invalid)).as(invalid).isNull();
        }
    }

    @Test void rejectInvalidCountsAndArbitraryFailuresAndOmitUnsafeDestinationLabels() {
        for (var name : List.of("secret=abc", "https://host/?signature=foo", "x".repeat(101), "a\nb")) {
            assertThat(OperationContexts.encode(TARGET, snapshot(name))).doesNotContain("storageName");
        }
        assertThatThrownBy(() -> new Archive("LOGIN", "AUTO", START, START.plusSeconds(1), null, 2, -1, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Archive("API", "MANUAL", START, START.plusSeconds(1), null, 1, 0, 1, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Archive("OPERATION", "AUTO", START, START.plusSeconds(1), null, 1, 0, 1, 1, "exception text"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
