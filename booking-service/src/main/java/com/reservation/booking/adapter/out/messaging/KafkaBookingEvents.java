package com.reservation.booking.adapter.out.messaging;

import com.reservation.booking.application.port.out.BookingEvents;
import com.reservation.booking.domain.Booking;
import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.PaymentRequest;
import com.reservation.platform.messaging.KafkaPublishCircuit;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Rezervasyon olayları {@code booking.events}'e (ADR-0072). Anahtar rezervasyonun kimliği: aynı rezervasyonun olayları
 * aynı bölüme düşer, tüketici sırayla okur (açıldı, ödeme istendi, ödendi).
 *
 * <p>Yayın beklenmez: {@code send} broker onaylayınca tamamlanır, sonucu loglanır. Broker'a ya da kayıt servisine
 * ulaşılamazsa (bağlantı, şemanın kaydı) yayın düşer, rezervasyon yazılmış kalır, olay kaybolur; uyarı satırı
 * {@code booking.event.publish} ile aranır. Kaybolan ödeme isteğini süre aşımı işi kapatır (ADR-0074); kalıcı çözüm
 * outbox (step-10).
 *
 * <p>Gönderim platformun devresinden geçer ({@link KafkaPublishCircuit}): broker kapalıyken her gönderim adresi 2 s
 * bekler ({@code max.block.ms}) ve isteği tutar; devre açılınca gönderim beklemeden düşer, olay yine kaybolur.
 */
@Component
class KafkaBookingEvents implements BookingEvents {

    static final String TOPIC = "booking.events";

    private static final Logger LOG = LoggerFactory.getLogger(KafkaBookingEvents.class);

    private final KafkaTemplate<String, BookingEvent> kafka;
    private final KafkaPublishCircuit circuit;

    KafkaBookingEvents(KafkaTemplate<String, BookingEvent> kafka, KafkaPublishCircuit circuit) {
        this.kafka = kafka;
        this.circuit = circuit;
    }

    @Override
    public void publish(Booking booking, Instant occurredAt) {
        send(BookingEventMapper.toEvent(booking, UUID.randomUUID(), occurredAt));
    }

    @Override
    public void paymentRequested(Booking booking, String method, String requestKey, Instant occurredAt) {
        send(BookingEventMapper.toEvent(
                booking, UUID.randomUUID(), occurredAt, new PaymentRequest(method, requestKey)));
    }

    private void send(BookingEvent event) {
        // Sonucun future'ı tutulmaz: hata bu geri çağrıda loglanır, istek onu beklemez. Gönderilmeden düşen (broker'ın
        // adresi çözülemedi, şema kaydedilemedi ya da reddedildi, devre açık) da future'dan gelir: devre fırlatmaz.
        CompletableFuture<?> _ = circuit.send(() -> kafka.send(TOPIC, event.getBookingId(), event))
                .whenComplete((_, failure) -> {
                    if (failure != null) {
                        notPublished(event, failure);
                    }
                });
    }

    private static void notPublished(BookingEvent event, Throwable failure) {
        LOG.atWarn()
                .addKeyValue("event.action", "booking.event.publish")
                .addKeyValue("booking.id", event.getBookingId())
                .addKeyValue("booking.event.type", event.getType().name())
                .setCause(failure)
                .log("Booking event not published, it is lost");
    }
}
