package com.reservation.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** E-posta kişisel veri (ADR-0059, ADR-0072): bildirimin metni loga girdiğinde adres görünmez. */
class BookingNoticeTest {

    @Test
    void theAddressIsMaskedInTheText() {
        String text = notice("ayse@reservation.test").toString();

        assertThat(text).doesNotContain("ayse").contains("email=***").contains("type=CREATED");
    }

    @Test
    void aMissingAddressIsShownAsMissing() {
        assertThat(notice(null).toString()).contains("email=null");
    }

    // Bilerek null: kurucunun denetimi sınanıyor, NullAway derlemede yakalardı.
    @Test
    @SuppressWarnings("NullAway")
    void everyFieldButTheAddressIsRequired() {
        assertThatNullPointerException()
                .isThrownBy(() -> new BookingNotice(
                        UUID.randomUUID(),
                        NoticeType.CREATED,
                        UUID.randomUUID(),
                        new Allocation.Slot(UUID.randomUUID()),
                        BigDecimal.TEN,
                        Currency.getInstance("TRY"),
                        Instant.EPOCH,
                        null,
                        null,
                        null))
                .withMessage("locale");
    }

    private static BookingNotice notice(@org.jspecify.annotations.Nullable String email) {
        return new BookingNotice(
                UUID.randomUUID(),
                NoticeType.CREATED,
                UUID.randomUUID(),
                new Allocation.Slot(UUID.randomUUID()),
                new BigDecimal("250.00"),
                Currency.getInstance("TRY"),
                Instant.parse("2026-12-21T10:10:00Z"),
                email,
                Locale.ENGLISH,
                null);
    }
}
