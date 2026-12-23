package com.reservation.saga;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** saga-service giriş noktası. Şimdilik iş mantığı yok; servisin ayağa kalktığı integration testiyle doğrulanır. */
@SpringBootApplication
public class SagaServiceApplication {

    static void main(String[] args) {
        SpringApplication.run(SagaServiceApplication.class, args);
    }
}
