package com.reservation.platform.security;

import com.reservation.platform.client.TranslatingExchangeAdapter;
import com.reservation.platform.concurrency.ExpectedVersion;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.error.ValidationException;
import com.reservation.platform.idempotency.IdempotencyKey;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.net.ConnectException;
import java.time.Duration;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResourceAccessException;

/** {@code ProblemDetailIT} için: her hata türünü üreten uç noktalar. Mesajlar test kataloğunda (errors/messages). */
@RestController
@RequestMapping("/api/v1/errors")
@PreAuthorize("isAuthenticated()")
class ErrorScenarioController {

    private final LockedRows rows;

    ErrorScenarioController(LockedRows rows) {
        this.rows = rows;
    }

    @GetMapping("/business/{reason}")
    String business(@PathVariable BusinessException.Reason reason) {
        throw new BusinessException(reason, "TST-BUS-0001", reason);
    }

    @GetMapping("/validation")
    String validation() {
        throw new ValidationException("TST-VAL-0001", 42);
    }

    @GetMapping("/api-call")
    String apiCall() {
        throw new ApiCallException("TST-API-0001", new ConnectException("Connection refused: 10.0.0.7:5432"));
    }

    @GetMapping("/system")
    String system() {
        throw new SystemException("TST-SYS-0001", null, "disk full on /var/data");
    }

    /** Katalogda olmayan kod: mesaj olarak kodun kendisi döner. */
    @GetMapping("/unknown-code")
    String unknownCode() {
        throw new ValidationException("TST-VAL-9999");
    }

    /** Bizim tipimiz olmayan bir exception: iç ayrıntısı yanıta sızmamalı. */
    @GetMapping("/unexpected")
    String unexpected() {
        throw new IllegalStateException("db password=hunter2");
    }

    /**
     * Bağımlı servise ulaşılamadı: Spring istemcisinin hatası çıktığı yerdeki çeviriden geçer (ADR-0053), handler
     * yalnızca açık tipi görür.
     */
    @GetMapping("/unreachable")
    String unreachable() {
        throw TranslatingExchangeAdapter.translate(
                "inventory", new ResourceAccessException("I/O error on GET request for http://10.0.0.7:8081/api"));
    }

    /** Bağımlı servisin devresi açık (ADR-0069): çağrı denenmedi; 503 ve {@code Retry-After} devrenin bekleme süresi. */
    @GetMapping("/unavailable")
    String unavailable() {
        throw new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE, null, Duration.ofSeconds(7));
    }

    /** İstek sınırı doldu (ADR-0077): 429 ve {@code Retry-After}, 4,2 saniye yukarı yuvarlanır. */
    @GetMapping("/rate-limited")
    String rateLimited() {
        throw BusinessException.tooManyRequests(PlatformErrorCodes.TOO_MANY_REQUESTS, Duration.ofMillis(4_200));
    }

    /** Çevrilmemiş bir Spring istemci hatası handler'a düşerse: çeviri eksiği, 500. */
    @GetMapping("/untranslated")
    String untranslated() {
        throw new ResourceAccessException("I/O error on GET request for http://10.0.0.7:8081/api");
    }

    @GetMapping("/limited")
    String limited(@RequestParam @Max(100) int limit) {
        return "ok " + limit;
    }

    @PostMapping("/validated")
    String validated(@Valid @RequestBody Sample sample) {
        return sample.name();
    }

    /**
     * Eşzamanlı değişiklik (ADR-0028), ör. satır kilidi beklenen sürede alınamadı. Hata @Transactional bir bean'den
     * çıkar, transaction sınırında açık tipe çevrilir (ADR-0053). Ayrıntı yanıta sızmamalı.
     */
    @GetMapping("/concurrency")
    String concurrency() {
        return rows.lock();
    }

    /** Koşullu istek (ADR-0028): kaynağın güncel sürümü 3, değişince 4 olur. */
    @PostMapping("/conditional")
    ResponseEntity<String> conditional(ExpectedVersion expected) {
        expected.check(3);
        return ResponseEntity.ok().eTag(ExpectedVersion.etag(4)).body("changed");
    }

    /** Tekrarlanabilir istek (ADR-0047): başlıktan okunan anahtar geri döner. */
    @PostMapping("/idempotent")
    String idempotent(IdempotencyKey key) {
        return key.value();
    }

    record Sample(@NotBlank String name, @Positive int capacity) {}
}
