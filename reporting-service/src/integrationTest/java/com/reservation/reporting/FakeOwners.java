package com.reservation.reporting;

import com.reservation.platform.security.AuthenticatedService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sahte booking ve payment (ADR-0087): günlük toplamlar uç noktaları, reporting'in kendi içinde. reporting kendini çağırır
 * ({@code spring.http.serviceclient.booking.base-url} ve {@code payment.base-url} kendi adresi), booking'in
 * {@code FakeInventory}'si gibi: istemci platformun token'ını alır, güvenlik zinciri servis rolünü ister. Gerçek
 * uç noktaları sahiplerin {@code DailyTotalsIT}'i sınar.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(FakeOwners.Endpoints.class)
class FakeOwners {

    record Total(String status, String currency, long count, BigDecimal amount) {}

    record Totals(LocalDate day, List<Total> totals) {}

    /** Günlerin yanıtları; testler doldurur. Yanıtı olmayan gün boş; {@code failing} sahibe 500 döndürür. */
    static class Answers {

        final Map<LocalDate, List<Total>> bookings = new ConcurrentHashMap<>();
        final Map<LocalDate, List<Total>> payments = new ConcurrentHashMap<>();
        final Map<String, String> callers = new ConcurrentHashMap<>();
        volatile boolean failing;
    }

    @Bean
    Answers fakeOwnerAnswers() {
        return new Answers();
    }

    @RestController
    @RequestMapping("/api/v{version}")
    static class Endpoints {

        private final Answers answers;

        Endpoints(Answers answers) {
            this.answers = answers;
        }

        @GetMapping("/bookings/daily-totals")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> bookings(
                @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate day, AuthenticatedService caller) {
            return answer("booking", day, answers.bookings, caller);
        }

        @GetMapping("/payments/daily-totals")
        @PreAuthorize("hasRole('SERVICE')")
        ResponseEntity<?> payments(
                @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate day, AuthenticatedService caller) {
            return answer("payment", day, answers.payments, caller);
        }

        private ResponseEntity<?> answer(
                String owner, LocalDate day, Map<LocalDate, List<Total>> totals, AuthenticatedService caller) {
            answers.callers.put(owner, caller.clientId());
            if (answers.failing) {
                ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR);
                problem.setProperty("errorCode", "PLT-SYS-0001");
                return ResponseEntity.internalServerError().body(problem);
            }
            return ResponseEntity.ok(new Totals(day, totals.getOrDefault(day, List.of())));
        }
    }
}
