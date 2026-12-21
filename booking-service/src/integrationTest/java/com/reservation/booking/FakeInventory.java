package com.reservation.booking;

import com.reservation.platform.security.AuthenticatedService;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sahte inventory-service: teklif (ADR-0046) ve satış (ADR-0047) uç noktaları, booking'in kendi içinde. booking kendini çağırır
 * ({@code spring.http.serviceclient.inventory.base-url} kendi adresi), {@link AbstractServiceCallIT}'teki gibi: istemci
 * platformun token'ını alır, istek ağdan geçer, güvenlik zinciri servis rolünü ister, hata ProblemDetail ve
 * {@code errorCode} ile döner. booking'in istemcisini gerçek inventory'nin sözleşmesi sınar (ADR-0048,
 * {@code InventoryContractTest}); bu sınıf davranışı sınar: yavaşlık, çağrı sayısı, reddedilen satış.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(FakeInventory.Endpoints.class)
class FakeInventory {

    /** Platformun okuma zaman aşımından (2 saniye) uzun. */
    static final long SLOW_MILLIS = 3_000;

    /** Platform ulaşılamamayı iki kez yeniden dener (ADR-0069): üç deneme × 2 s okuma + aradaki beklemeler ve pay. */
    static final long RETRY_BUDGET_MILLIS = 3 * 2_000 + 1_000;

    record Price(BigDecimal amount, String currency) {}

    /** Sahte teklifte sağlayıcı (ADR-0057): her tutmada aynı. */
    static final UUID PROVIDER = UUID.fromString("11111111-1111-4111-8111-111111111111");

    record Quote(UUID holdId, UUID holderId, @Nullable UUID providerId, Price price, Instant expiresAt) {}

    /** Bir tutmanın sahte yanıtı: teklif ya da hata. */
    record Answer(
            @Nullable Quote quote, int status, @Nullable String errorCode, boolean slow) {}

    /** Tutmalar ve gelen çağrılar; testler doldurur ve okur. */
    static class Holds {

        private final Map<UUID, Answer> answers = new ConcurrentHashMap<>();
        private final Map<UUID, AtomicInteger> calls = new ConcurrentHashMap<>();
        private final Map<UUID, String> paths = new ConcurrentHashMap<>();
        private final Map<UUID, String> callers = new ConcurrentHashMap<>();
        private final Map<UUID, AtomicInteger> sales = new ConcurrentHashMap<>();
        private final Map<UUID, Answer> saleRejections = new ConcurrentHashMap<>();
        private final Map<UUID, Boolean> slowSales = new ConcurrentHashMap<>();
        private final Map<UUID, UUID> providers = new ConcurrentHashMap<>();
        private final Map<UUID, AtomicInteger> placeCalls = new ConcurrentHashMap<>();

        UUID held(UUID holder, String amount, Instant expiresAt) {
            UUID hold = UUID.randomUUID();
            answers.put(
                    hold,
                    new Answer(
                            new Quote(hold, holder, PROVIDER, new Price(new BigDecimal(amount), "TRY"), expiresAt),
                            200,
                            null,
                            false));
            return hold;
        }

        UUID failing(int status, String errorCode) {
            UUID hold = UUID.randomUUID();
            answers.put(hold, new Answer(null, status, errorCode, false));
            return hold;
        }

        UUID slow(UUID holder) {
            UUID hold = held(holder, "100.00", Instant.now().plusSeconds(600));
            answers.computeIfPresent(hold, (id, answer) -> new Answer(answer.quote(), 200, null, true));
            return hold;
        }

        /** Satış bu hatayla reddedilir (ADR-0047: para alındıktan sonra). */
        void rejectSale(UUID hold, int status, String errorCode) {
            saleRejections.put(hold, new Answer(null, status, errorCode, false));
        }

        /** Satış zaman aşımına uğrar; {@code false} ile düzelir. */
        void slowSale(UUID hold, boolean slow) {
            slowSales.put(hold, slow);
        }

        /** Satışın kaç kez onaylandığı (tekrarlanan onay da sayılır). */
        int sales(UUID hold) {
            AtomicInteger count = sales.get(hold);
            return count == null ? 0 : count.get();
        }

        ResponseEntity<?> sell(String path, UUID hold, UUID holder) throws InterruptedException {
            paths.put(hold, "confirm " + path);
            if (Boolean.TRUE.equals(slowSales.get(hold))) {
                Thread.sleep(SLOW_MILLIS);
            }
            Answer rejection = saleRejections.get(hold);
            if (rejection != null) {
                return problem(rejection.status(), String.valueOf(rejection.errorCode()));
            }
            Answer answer = answers.get(hold);
            Quote quote = answer == null ? null : answer.quote();
            if (quote == null || !quote.holderId().equals(holder)) {
                return problem(404, "INV-BUS-0012");
            }
            sales.computeIfAbsent(hold, id -> new AtomicInteger()).incrementAndGet();
            return ResponseEntity.ok(Map.of("holdId", hold, "price", quote.price(), "soldAt", Instant.now()));
        }

        /** Etkinliğin ya da kaynağın sağlayıcısı (ADR-0057); verilmemişse "yok" (404). */
        void provider(UUID place, UUID provider) {
            providers.put(place, provider);
        }

        /** Etkinliğin ya da kaynağın kaç kez okunduğu. */
        int placeCalls(UUID place) {
            AtomicInteger count = placeCalls.get(place);
            return count == null ? 0 : count.get();
        }

        ResponseEntity<?> place(UUID place, String field, String errorCode) {
            placeCalls.computeIfAbsent(place, id -> new AtomicInteger()).incrementAndGet();
            UUID provider = providers.get(place);
            return provider == null ? problem(404, errorCode) : ResponseEntity.ok(Map.of("id", place, field, provider));
        }

        int calls(UUID hold) {
            AtomicInteger count = calls.get(hold);
            return count == null ? 0 : count.get();
        }

        Optional<String> path(UUID hold) {
            return Optional.ofNullable(paths.get(hold));
        }

        Optional<String> caller(UUID hold) {
            return Optional.ofNullable(callers.get(hold));
        }

        ResponseEntity<?> answer(String path, UUID hold, UUID holder, String caller) throws InterruptedException {
            calls.computeIfAbsent(hold, id -> new AtomicInteger()).incrementAndGet();
            paths.put(hold, path);
            callers.put(hold, caller);
            Answer answer = answers.get(hold);
            if (answer == null) {
                return problem(404, "INV-BUS-0012");
            }
            if (answer.slow()) {
                Thread.sleep(SLOW_MILLIS);
            }
            Quote quote = answer.quote();
            if (quote == null) {
                return problem(answer.status(), String.valueOf(answer.errorCode()));
            }
            // inventory gibi: tutan başkasıysa "yok".
            return quote.holderId().equals(holder) ? ResponseEntity.ok(quote) : problem(404, "INV-BUS-0012");
        }

        private static ResponseEntity<ProblemDetail> problem(int status, String errorCode) {
            ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.valueOf(status));
            problem.setType(URI.create("about:blank"));
            problem.setDetail("Sahte inventory: " + errorCode);
            problem.setProperty("errorCode", errorCode);
            return ResponseEntity.status(status).body(problem);
        }
    }

    @Bean
    Holds fakeInventoryHolds() {
        return new Holds();
    }

    /** Yol sürümü {@code {version}}: booking'de API sürümü açık, eşleme sürümsüz olduğu için her sürüme uyar. */
    @RestController
    @RequestMapping("/api/v{version}")
    static class Endpoints {

        private final Holds holds;

        Endpoints(Holds holds) {
            this.holds = holds;
        }

        @GetMapping("/events/{eventId}/holds/{holdId}")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> slotHold(
                @PathVariable UUID eventId,
                @PathVariable UUID holdId,
                @RequestParam UUID holderId,
                AuthenticatedService caller)
                throws InterruptedException {
            return holds.answer("events/" + eventId, holdId, holderId, caller.clientId());
        }

        @GetMapping("/events/{eventId}/sections/{section}/holds/{holdId}")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> quantityHold(
                @PathVariable UUID eventId,
                @PathVariable String section,
                @PathVariable UUID holdId,
                @RequestParam UUID holderId,
                AuthenticatedService caller)
                throws InterruptedException {
            return holds.answer("events/" + eventId + "/sections/" + section, holdId, holderId, caller.clientId());
        }

        @GetMapping("/resources/{resourceId}/holds/{holdId}")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> rangeHold(
                @PathVariable UUID resourceId,
                @PathVariable UUID holdId,
                @RequestParam UUID holderId,
                AuthenticatedService caller)
                throws InterruptedException {
            return holds.answer("resources/" + resourceId, holdId, holderId, caller.clientId());
        }

        @GetMapping("/events/{eventId}")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> event(@PathVariable UUID eventId) {
            return holds.place(eventId, "providerId", "INV-BUS-0001");
        }

        @GetMapping("/resources/{resourceId}")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> resource(@PathVariable UUID resourceId) {
            return holds.place(resourceId, "ownerId", "INV-BUS-0006");
        }

        record Confirmation(UUID holderId) {}

        @PostMapping("/events/{eventId}/holds/{holdId}/confirm")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> confirmSlotHold(
                @PathVariable UUID eventId, @PathVariable UUID holdId, @RequestBody Confirmation body)
                throws InterruptedException {
            return holds.sell("events/" + eventId, holdId, body.holderId());
        }

        @PostMapping("/events/{eventId}/sections/{section}/holds/{holdId}/confirm")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> confirmQuantityHold(
                @PathVariable UUID eventId,
                @PathVariable String section,
                @PathVariable UUID holdId,
                @RequestBody Confirmation body)
                throws InterruptedException {
            return holds.sell("events/" + eventId + "/sections/" + section, holdId, body.holderId());
        }

        @PostMapping("/resources/{resourceId}/holds/{holdId}/confirm")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> confirmRangeHold(
                @PathVariable UUID resourceId, @PathVariable UUID holdId, @RequestBody Confirmation body)
                throws InterruptedException {
            return holds.sell("resources/" + resourceId, holdId, body.holderId());
        }
    }
}
