package com.reservation.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import org.junit.jupiter.api.Test;

/** E-posta kişisel veri (ADR-0059, ADR-0108): alıcının metni loga girdiğinde adres görünmez. */
class RecipientTest {

    @Test
    void theAddressIsMaskedInTheText() {
        assertThat(new Recipient("ayse@reservation.test", Locale.ENGLISH))
                .hasToString("Recipient[email=***, locale=en]");
    }
}
