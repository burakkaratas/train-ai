package com.ticketing.platform.security;

import java.util.Map;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Kütüphanenin testleri için en küçük Spring Boot uygulaması: tek bir korumalı uç nokta. */
@SpringBootApplication
public class TestApplication {

    @RestController
    static class WhoAmIController {

        /** Doğrulanmış token'ın içinden okunan kimlik: servisler kullanıcıyı böyle tanır. */
        @GetMapping("/api/v1/me")
        Map<String, String> me(@AuthenticationPrincipal Jwt jwt) {
            return Map.of("sub", jwt.getSubject(), "username", jwt.getClaimAsString("preferred_username"));
        }
    }
}
