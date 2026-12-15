package com.ticketing.platform.security;

import com.ticketing.platform.error.ApiCallException;
import com.ticketing.platform.error.BusinessException;
import com.ticketing.platform.error.SystemException;
import com.ticketing.platform.error.ValidationException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import java.net.ConnectException;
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

    @GetMapping("/unreachable")
    String unreachable() {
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

    record Sample(@NotBlank String name, @Positive int capacity) {}
}
