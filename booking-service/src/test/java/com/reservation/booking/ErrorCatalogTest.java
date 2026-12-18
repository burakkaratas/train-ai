package com.reservation.booking;

import com.reservation.platform.test.AbstractErrorCatalogTest;
import java.util.Set;

/** Hata kodları ve katalog (ADR-0016): src/main/resources/errors/messages_*.properties. */
class ErrorCatalogTest extends AbstractErrorCatalogTest {

    /** inventory'nin ve payment'ın kodları {@code RemoteError}'dan okunur, booking'in koduna çevrilir (ADR-0046, ADR-0047). */
    @Override
    protected Set<String> remotePrefixes() {
        return Set.of("INV", "PAY");
    }
}
