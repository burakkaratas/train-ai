package com.reservation.membership;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** membership-service giriş noktası: sağlayıcıların üyelik planları (ADR-0101, ADR-0103). */
@SpringBootApplication
public class MembershipServiceApplication {

    static void main(String[] args) {
        SpringApplication.run(MembershipServiceApplication.class, args);
    }
}
