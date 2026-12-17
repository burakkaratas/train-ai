package com.reservation.payment;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** payment-service giriş noktası. Şimdilik iş mantığı yok; servisin ayağa kalktığı integration testiyle doğrulanır. */
@SpringBootApplication
public class PaymentServiceApplication {

    static void main(String[] args) {
        SpringApplication.run(PaymentServiceApplication.class, args);
    }
}
