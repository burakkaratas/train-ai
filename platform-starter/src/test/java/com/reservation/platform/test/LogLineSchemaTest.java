package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Yasak değer kalıpları (ADR-0060): kart numarası bulunur, rastgele kimlik kart sanılmaz. */
class LogLineSchemaTest {

    @ParameterizedTest
    @ValueSource(strings = {"4668915597624915", "4668-9155-9762-4915", "4668 9155 9762 4915", "5555555555554444"})
    void cardNumbersAreFound(String card) {
        assertThat(LogLineSchema.sensitiveValues("ödeme " + card + " ile")).containsExactly("kart numarası");
    }

    /** CI'da görülen satır (2026-12-28): Kafka'nın üye kimliğinin ilk dört parçası rakam ve 4 ile başlıyordu. */
    @Test
    void anAllDigitUuidPrefixIsNotACardNumber() {
        assertThat(LogLineSchema.sensitiveValues("member-id: booking-2-46689155-9762-4915-bea4-ed5850454a56"))
                .isEmpty();
    }

    /** CI'da görülen satır (2027-01-02): izin span kimliği yalnızca rakamdı ve 53 ile başlıyordu. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"span\":{\"id\":\"5365667946550652\"}}", "{\"span.id\":\"5365667946550652\"}"})
    void anAllDigitSpanIdIsNotACardNumber(String line) {
        assertThat(LogLineSchema.sensitiveValues(line)).isEmpty();
    }

    @Test
    void aCardNumberNextToASpanIdIsStillFound() {
        assertThat(LogLineSchema.sensitiveValues(
                        "{\"span\":{\"id\":\"5365667946550652\"},\"message\":\"5365667946550652\"}"))
                .containsExactly("kart numarası");
    }
}
