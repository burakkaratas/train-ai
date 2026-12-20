package com.reservation.booking;

import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sahte payment-service (ADR-0047), booking'in kendi içinde; {@link FakeInventory} gibi booking kendini çağırır. Gerçek
 * payment gibi davranır: aynı anahtar aynı ödemeyi döner, rezervasyonun alınmış ödemesi varken yenisi 409. Sonucu ödeme
 * yöntemi seçer: {@code card-declined} reddedilir, {@code card-unavailable} sağlayıcıya ulaşamaz (502),
 * {@code card-slow} booking'in okuma zaman aşımından uzun sürer ama para alınır.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(FakePayment.Endpoints.class)
class FakePayment {

    record Amount(BigDecimal amount, String currency) {}

    record NewPayment(
            UUID bookingId, UUID customerId, @Nullable UUID providerId, Amount amount, String method) {}

    record ProviderAssignment(UUID bookingId, UUID providerId) {}

    record Payment(
            UUID id,
            UUID bookingId,
            String status,
            @Nullable String declineReason) {}

    /** Ödemeler ve gelen çağrılar; testler okur. */
    static class Ledger {

        private final Map<String, Payment> byKey = new ConcurrentHashMap<>();
        private final Map<UUID, Payment> captured = new ConcurrentHashMap<>();
        private final List<Map.Entry<String, NewPayment>> requests = new CopyOnWriteArrayList<>();
        private final List<Payment> refunds = new CopyOnWriteArrayList<>();
        private final List<ProviderAssignment> assignments = new CopyOnWriteArrayList<>();

        /** Rezervasyon için gelen anahtarlar, sırayla (tekrarlar dahil). Uygulama testler arasında paylaşılır: hep süzülür. */
        List<String> keys(UUID booking) {
            return requests.stream()
                    .filter(request -> request.getValue().bookingId().equals(booking))
                    .map(Map.Entry::getKey)
                    .toList();
        }

        List<NewPayment> requests(UUID booking) {
            return requests.stream()
                    .map(Map.Entry::getValue)
                    .filter(request -> request.bookingId().equals(booking))
                    .toList();
        }

        /** Rezervasyonun ödemelerine yazılan sağlayıcılar (ADR-0057), sırayla. */
        List<UUID> assignedProviders(UUID booking) {
            return assignments.stream()
                    .filter(assignment -> assignment.bookingId().equals(booking))
                    .map(ProviderAssignment::providerId)
                    .toList();
        }

        void assign(ProviderAssignment body) {
            assignments.add(body);
        }

        /** Rezervasyonun iade edilen ödemeleri. */
        List<UUID> refunds(UUID booking) {
            return refunds.stream()
                    .filter(payment -> payment.bookingId().equals(booking))
                    .map(Payment::id)
                    .toList();
        }

        /** Paranın kaç kez alındığı: aynı anahtarın tekrarı sayılmaz. */
        long charges(UUID booking) {
            return byKey.values().stream()
                    .filter(payment -> payment.bookingId().equals(booking) && !"DECLINED".equals(payment.status()))
                    .count();
        }

        synchronized ResponseEntity<?> create(String key, NewPayment body) throws InterruptedException {
            requests.add(Map.entry(key, body));
            Payment existing = byKey.get(key);
            if (existing != null) {
                return ResponseEntity.ok(existing);
            }
            if (captured.containsKey(body.bookingId())) {
                return problem(409, "PAY-BUS-0001");
            }
            Payment payment = switch (body.method()) {
                case "card-unavailable" -> null;
                case "card-declined" -> new Payment(UUID.randomUUID(), body.bookingId(), "DECLINED", "CARD_DECLINED");
                default -> new Payment(UUID.randomUUID(), body.bookingId(), "CAPTURED", null);
            };
            if (payment == null) {
                return problem(502, "PAY-API-0001");
            }
            byKey.put(key, payment);
            if ("CAPTURED".equals(payment.status())) {
                captured.put(body.bookingId(), payment);
            }
            if ("card-slow".equals(body.method())) {
                // Para alındı, yanıt geç kalır: booking zaman aşımıyla 502 görür, yeniden dener.
                Thread.sleep(FakeInventory.SLOW_MILLIS);
            }
            return ResponseEntity.status(201).body(payment);
        }

        ResponseEntity<?> refund(UUID id) {
            return captured.values().stream()
                    .filter(payment -> payment.id().equals(id))
                    .findFirst()
                    .<ResponseEntity<?>>map(payment -> {
                        captured.remove(payment.bookingId());
                        refunds.add(payment);
                        return ResponseEntity.ok(new Payment(id, payment.bookingId(), "REFUNDED", null));
                    })
                    .orElseGet(() -> problem(404, "PAY-BUS-0002"));
        }

        /**
         * Para alınmış ama booking'e hiç yanıt dönmemiş ödeme (ADR-0044): booking'in isteği satıştan önce yarıda kaldı.
         */
        synchronized Payment capturedWithoutReply(UUID booking) {
            Payment payment = new Payment(UUID.randomUUID(), booking, "CAPTURED", null);
            byKey.put("lost-" + payment.id(), payment);
            captured.put(booking, payment);
            return payment;
        }

        /** Rezervasyonun ödemeleri, gerçek payment'ın {@code GET /payments?bookingId=} yanıtı gibi. */
        Map<String, List<Payment>> list(UUID booking) {
            List<UUID> refunded = refunds.stream().map(Payment::id).toList();
            return Map.of(
                    "items",
                    byKey.values().stream()
                            .filter(payment -> payment.bookingId().equals(booking))
                            .map(payment -> refunded.contains(payment.id())
                                    ? new Payment(payment.id(), booking, "REFUNDED", null)
                                    : payment)
                            .toList());
        }

        private static ResponseEntity<ProblemDetail> problem(int status, String errorCode) {
            ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.valueOf(status));
            problem.setType(URI.create("about:blank"));
            problem.setDetail("Sahte payment: " + errorCode);
            problem.setProperty("errorCode", errorCode);
            return ResponseEntity.status(status).body(problem);
        }
    }

    @Bean
    Ledger fakePaymentLedger() {
        return new Ledger();
    }

    @RestController
    @RequestMapping("/api/v{version}/payments")
    static class Endpoints {

        private final Ledger ledger;

        Endpoints(Ledger ledger) {
            this.ledger = ledger;
        }

        @PostMapping
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> create(@RequestHeader("Idempotency-Key") String key, @RequestBody NewPayment body)
                throws InterruptedException {
            return ledger.create(key, body);
        }

        @GetMapping
        @PreAuthorize("hasRole('SERVICE')")
        Map<String, List<Payment>> list(@RequestParam UUID bookingId) {
            return ledger.list(bookingId);
        }

        @PostMapping("/provider-assignments")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<Void> assignProvider(@RequestBody ProviderAssignment body) {
            ledger.assign(body);
            return ResponseEntity.noContent().build();
        }

        @PostMapping("/{id}/refund")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> refund(@PathVariable UUID id) {
            return ledger.refund(id);
        }
    }
}
