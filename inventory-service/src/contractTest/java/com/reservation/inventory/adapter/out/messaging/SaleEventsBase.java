package com.reservation.inventory.adapter.out.messaging;

import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.platform.contract.ProducerMessagingContract;
import com.reservation.platform.contract.SentMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import com.reservation.platform.messaging.KafkaPublishCircuit;
import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * inventory'nin satış olaylarının sözleşmelerinde üretici tarafı (ADR-0048, ADR-0074): booking ve payment için
 * ({@code contracts/<tüketici>/events}). Tetik yayıncıyı ({@link KafkaSaleEvents}) gerçek eşlemesiyle çağırır, broker
 * yerine platformun şablonu yakalar. HTTP sözleşmelerinin tabanı ayrı ({@code adapter.in.web.BookingBase}).
 */
@SpringJUnitConfig(ProducerMessagingContract.class)
public abstract class SaleEventsBase {

    static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    static final Instant AT = Instant.parse("2026-12-21T10:01:02Z");

    @Autowired
    SentMessages sent;

    private KafkaSaleEvents events;

    @BeforeEach
    protected void publisher() {
        AvroEventTrust.install();
        sent.clear();
        events = new KafkaSaleEvents(
                sent.template(),
                new KafkaPublishCircuit(ReservationCircuitBreakers.noop(), CircuitBreakerSettings.defaults()));
    }

    /** Parası alınan rezervasyonun tutması satıldı: booking CONFIRMED yazar. */
    public void holdSold() {
        events.sold(allocation("b3", "d3"), uuid("93"), AT);
    }

    /** Satılamadı (tutmanın süresi doldu): payment parayı iade eder. */
    public void saleRejected() {
        events.rejected(allocation("b5", "d5"), uuid("95"), "INV-BUS-0012", AT);
    }

    private static BookingAllocation allocation(String booking, String hold) {
        return new BookingAllocation(
                uuid(booking),
                CUSTOMER,
                new HoldId(uuid(hold)),
                new Target.Quantity(new EventId(uuid("c3")), new SectionCode("FLOOR")));
    }

    private static UUID uuid(String suffix) {
        return UUID.fromString("0193f0a0-0000-7000-8000-0000000000" + suffix);
    }
}
