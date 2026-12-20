package com.reservation.platform.test;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@link AbstractStructuredLoggingIT} için, her serviste aynı: ele alınmamış bir hata üreten uç nokta (500,
 * {@code PLT-SYS-0001}). Yalnızca testin context'ine girer ({@code @Import}); servisin API belgesinde ve sözleşmesinde
 * yoktur.
 */
@RestController
@RequestMapping(LoggingScenarioController.PATH)
@PreAuthorize("isAuthenticated()")
public class LoggingScenarioController {

    public static final String PATH = "/api/v1/logging-check";

    @GetMapping("/server-error")
    String serverError() {
        throw new IllegalStateException("simulated failure");
    }
}
