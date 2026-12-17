package com.reservation.platform.concurrency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** {@code If-Match} başlığının anlamı (RFC 9110, 13.1.1; ADR-0028). HTTP'li hâli {@code ConditionalRequestIT}'de. */
class ExpectedVersionTest {

    @Test
    void withoutTheHeaderEveryVersionMatches() {
        assertThat(ExpectedVersion.fromIfMatch(null).matches(0)).isTrue();
        assertThat(ExpectedVersion.fromIfMatch(null).matches(41)).isTrue();
        assertThat(ExpectedVersion.any().matches(7)).isTrue();
    }

    @Test
    void starMatchesAnyCurrentVersion() {
        assertThat(ExpectedVersion.fromIfMatch(" * ").matches(12)).isTrue();
    }

    @Test
    void oneOfTheListedVersionsIsEnough() {
        ExpectedVersion expected = ExpectedVersion.fromIfMatch("\"2\", \"5\",\"9\"");

        assertThat(expected.matches(5)).isTrue();
        assertThat(expected.matches(9)).isTrue();
        assertThat(expected.matches(3)).isFalse();
    }

    /** Güçlü karşılaştırma: W/ önekli etiket aynı sayıyı taşısa da tutmaz. Listedeki güçlü etiket yine sayılır. */
    @Test
    void weakTagsNeverMatch() {
        assertThat(ExpectedVersion.fromIfMatch("W/\"3\"").matches(3)).isFalse();
        assertThat(ExpectedVersion.fromIfMatch("W/\"3\", \"4\"").matches(4)).isTrue();
    }

    @ParameterizedTest(name = "If-Match: [{0}]")
    @ValueSource(
            strings = {
                "",
                "3",
                "\"3",
                "\"3\" x",
                // Geçerli bir etiketten sonra bozukluk: baştaki "3" de sayılmamalı.
                "\"3\", x",
                "\"3\", \"4\" x",
                "\"3\";\"4\"",
                "\"abc\"",
                "\"-1\"",
                "\"3.0\"",
                "\"99999999999999999999\""
            })
    void malformedOrForeignTagsMatchNothing(String header) {
        ExpectedVersion expected = ExpectedVersion.fromIfMatch(header);

        assertThat(expected.matches(3)).isFalse();
        assertThat(expected.matches(0)).isFalse();
    }

    @Test
    void staleVersionIsAPreconditionFailure() {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> ExpectedVersion.fromIfMatch("\"2\"").check(3))
                .satisfies(exception -> {
                    assertThat(exception.reason()).isEqualTo(Reason.PRECONDITION_FAILED);
                    assertThat(exception.code()).isEqualTo("PLT-BUS-0002");
                    assertThat(exception.args()).containsExactly("\"2\"", "\"3\"");
                });
    }

    @Test
    void matchingVersionPassesTheCheck() {
        ExpectedVersion.oneOf(Set.of(3L)).check(3);
        ExpectedVersion.any().check(3);
    }

    @Test
    void everyDigitAndTheLongestVersionAreAccepted() {
        // 18 hane: long'a her zaman sığan en uzun sayı. 0 ve 9 rakam aralığının iki ucu.
        assertThat(ExpectedVersion.fromIfMatch("\"900000000000000000\"").matches(900_000_000_000_000_000L))
                .isTrue();
        assertThat(ExpectedVersion.fromIfMatch("\"0\"").matches(0)).isTrue();
        assertThat(ExpectedVersion.fromIfMatch("\"9\"").matches(9)).isTrue();
    }

    @Test
    void toStringShowsTheHeader() {
        // Mockito "argüman tutmadı" derken bunu yazar: hangi If-Match'in geldiği görünsün.
        assertThat(ExpectedVersion.fromIfMatch("\"2\", \"5\"")).hasToString("ExpectedVersion[\"2\", \"5\"]");
    }

    @Test
    void etagIsTheQuotedVersion() {
        assertThat(ExpectedVersion.etag(0)).isEqualTo("\"0\"");
        assertThat(ExpectedVersion.etag(17)).isEqualTo("\"17\"");
    }
}
