package com.reservation.booking;

import com.reservation.platform.security.AuthenticatedService;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sahte inventory-service: teklif uç noktaları (ADR-0046), booking'in kendi içinde. booking kendini çağırır
 * ({@code spring.http.serviceclient.inventory.base-url} kendi adresi), {@link AbstractServiceCallIT}'teki gibi: istemci
 * platformun token'ını alır, istek ağdan geçer, güvenlik zinciri servis rolünü ister, hata ProblemDetail ve
 * {@code errorCode} ile döner. booking'in istemcisini gerçek inventory'nin sözleşmesi sınar (ADR-0048,
 * {@code InventoryContractTest}); bu sınıf davranışı sınar: yavaşlık, çağrı sayısı.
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

    /** Bir yer (ADR-0099). */
    record Slot(String section, String row, int number) {}

    record Quote(
            UUID holdId,
            UUID holderId,
            UUID providerId,
            Price price,
            Instant expiresAt,
            @Nullable List<Slot> slots,
            @Nullable Integer quantity,
            @Nullable Instant from,
            @Nullable Instant to) {}

    /** Bir tutmanın sahte yanıtı: teklif ya da hata. */
    record Answer(
            @Nullable Quote quote, int status, @Nullable String errorCode, boolean slow) {}

    /** Tutmalar ve gelen çağrılar; testler doldurur ve okur. */
    static class Holds {

        private final Map<UUID, Answer> answers = new ConcurrentHashMap<>();
        private final Map<UUID, AtomicInteger> calls = new ConcurrentHashMap<>();
        private final Map<UUID, String> paths = new ConcurrentHashMap<>();
        private final Map<UUID, String> callers = new ConcurrentHashMap<>();

        /** İçeriği olmayan teklif: eski inventory sürümünün yanıtı. */
        UUID held(UUID holder, String amount, Instant expiresAt) {
            return held(holder, amount, expiresAt, null, null, null, null);
        }

        UUID held(
                UUID holder,
                String amount,
                Instant expiresAt,
                @Nullable List<Slot> slots,
                @Nullable Integer quantity,
                @Nullable Instant from,
                @Nullable Instant to) {
            UUID hold = UUID.randomUUID();
            answers.put(
                    hold,
                    new Answer(
                            new Quote(
                                    hold,
                                    holder,
                                    PROVIDER,
                                    new Price(new BigDecimal(amount), "TRY"),
                                    expiresAt,
                                    slots,
                                    quantity,
                                    from,
                                    to),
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
    }
}
