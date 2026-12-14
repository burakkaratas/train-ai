package com.ticketing.platform.security;

import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Kütüphanenin testleri için en küçük Spring Boot uygulaması: rol isteyen birkaç uç nokta. */
@SpringBootApplication
public class TestApplication {

    @RestController
    static class TestController {

        /** Doğrulanmış token'daki kullanıcı: servisler kullanıcıyı böyle tanır. */
        @GetMapping("/api/v1/me")
        @PreAuthorize("isAuthenticated()")
        AuthenticatedUser me(AuthenticatedUser user) {
            return user;
        }

        @GetMapping("/api/v1/customer-area")
        @PreAuthorize("hasRole('CUSTOMER')")
        String customerArea() {
            return "ok";
        }

        @GetMapping("/api/v1/organizer-area")
        @PreAuthorize("hasRole('ORGANIZER')")
        String organizerArea() {
            return "ok";
        }

        @GetMapping("/api/v1/admin-area")
        @PreAuthorize("hasRole('ADMIN')")
        String adminArea() {
            return "ok";
        }
    }
}
