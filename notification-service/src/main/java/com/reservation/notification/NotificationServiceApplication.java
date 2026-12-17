package com.reservation.notification;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** notification-service giriş noktası. Şimdilik iş mantığı yok; servisin ayağa kalktığı integration testiyle doğrulanır. */
@SpringBootApplication
public class NotificationServiceApplication {

    static void main(String[] args) {
        SpringApplication.run(NotificationServiceApplication.class, args);
    }
}
