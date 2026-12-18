package com.reservation.platform.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.ValidationException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class IdempotencyKeyTest {

    @ParameterizedTest(name = "[{0}]")
    @ValueSource(strings = {"a", "5f0c9a2e-8f3b-4c4e-9a51-0b6f3d2a7c11", "!~", "  padded\t"})
    void visibleAsciiIsAKey(String header) {
        assertThat(IdempotencyKey.fromHeader(header).value()).isEqualTo(header.strip());
    }

    @Test
    void aKeyIsAtMost255Characters() {
        assertThat(IdempotencyKey.fromHeader("k".repeat(255)).value()).hasSize(255);
        invalid("k".repeat(256));
    }

    @ParameterizedTest(name = "[{0}]")
    @NullSource
    @ValueSource(strings = {"", "   ", "iki kelime", "anahtarı", "tab\tinside"})
    void anythingElseIsRejected(@Nullable String header) {
        invalid(header);
    }

    private static void invalid(@Nullable String header) {
        assertThatThrownBy(() -> IdempotencyKey.fromHeader(header))
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        e -> assertThat(e.code()).isEqualTo(PlatformErrorCodes.IDEMPOTENCY_KEY_INVALID));
    }
}
