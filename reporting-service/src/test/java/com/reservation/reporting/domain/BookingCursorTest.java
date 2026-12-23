package com.reservation.reporting.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ValidationException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BookingCursorTest {

    private static final BookingCursor CURSOR = new BookingCursor(
            Instant.parse("2026-12-23T10:15:30.123Z"), UUID.fromString("019b4b2e-7c00-7000-8000-000000000001"));

    @Test
    void theCursorSurvivesTheRoundTrip() {
        String encoded = CURSOR.encode();

        assertThat(encoded).doesNotContain("=", "+", "/");
        assertThat(BookingCursor.decode(encoded)).isEqualTo(CURSOR);
    }

    @Test
    void theCursorIsOpaqueButReadable() {
        String plain = new String(Base64.getUrlDecoder().decode(CURSOR.encode()), StandardCharsets.UTF_8);

        assertThat(plain).isEqualTo("1798020930123~019b4b2e-7c00-7000-8000-000000000001");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "not base64!",
                "bm8tc2VwYXJhdG9y",
                "eH4wMTliNGIyZS03YzAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMDE",
                "MX5ub3QtYS11dWlk"
            })
    void anUnreadableCursorIsRejected(String value) {
        assertThatThrownBy(() -> BookingCursor.decode(value))
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        rejected -> assertThat(rejected.code()).isEqualTo("RPT-VAL-0003"));
    }
}
