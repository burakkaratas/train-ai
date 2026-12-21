package com.reservation.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.RootEvent;
import com.reservation.events.sample.SampleEvent;
import com.reservation.eventsx.LookalikeEvent;
import org.junit.jupiter.api.Test;

/**
 * Avro'nun güvendiği paket (ADR-0072): yalnızca {@code com.reservation.events} ve alt paketleri. Adı onunla başlayan
 * başka bir paket (önek eşleşmesi) güvenilmez: şemadan gelen ad o pakete işaret edip sınıf yükletemez.
 */
class AvroEventTrustTest {

    @Test
    void theEventsPackageAndItsSubpackagesAreTrusted() {
        assertThat(AvroEventTrust.isEvent(RootEvent.class)).isTrue();
        assertThat(AvroEventTrust.isEvent(SampleEvent.class)).isTrue();
    }

    @Test
    void aPackageThatOnlySharesThePrefixIsNotTrusted() {
        assertThat(AvroEventTrust.isEvent(LookalikeEvent.class)).isFalse();
        assertThat(AvroEventTrust.isEvent(AvroEventTrust.class)).isFalse();
    }
}
