package com.reservation.booking;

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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sahte payment-service (ADR-0047), booking'in kendi içinde; {@link FakeInventory} gibi booking kendini çağırır.
 * Koreografide (ADR-0074) booking ödeme açmaz: payment'a HTTP ile yalnızca süre aşımı işi gider, etkin ödemeyi sorar ve
 * satılamayanı iade eder. Ödemeleri test yazar ({@link Ledger#capturedWithoutReply}).
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(FakePayment.Endpoints.class)
class FakePayment {

    record Payment(
            UUID id,
            UUID bookingId,
            String status,
            @Nullable String declineReason) {}

    /** Ödemeler ve gelen çağrılar; testler okur. */
    static class Ledger {

        private final Map<String, Payment> byKey = new ConcurrentHashMap<>();
        private final Map<UUID, Payment> captured = new ConcurrentHashMap<>();
        private final List<Payment> refunds = new CopyOnWriteArrayList<>();

        /** Rezervasyonun iade edilen ödemeleri. */
        List<UUID> refunds(UUID booking) {
            return refunds.stream()
                    .filter(payment -> payment.bookingId().equals(booking))
                    .map(Payment::id)
                    .toList();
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
         * Para alınmış ama sonucu booking'e hiç gelmemiş ödeme (ADR-0044, ADR-0074): olay kayboldu ya da DLT'ye düştü.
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

        @GetMapping
        @PreAuthorize("hasRole('SERVICE')")
        Map<String, List<Payment>> list(@RequestParam UUID bookingId) {
            return ledger.list(bookingId);
        }

        @PostMapping("/{id}/refund")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> refund(@PathVariable UUID id) {
            return ledger.refund(id);
        }
    }
}
