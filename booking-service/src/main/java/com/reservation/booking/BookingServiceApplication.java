package com.reservation.booking;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** booking-service giriş noktası. Şimdilik iş mantığı yok; servisin ayağa kalktığı integration testiyle doğrulanır. */
@SpringBootApplication
public class BookingServiceApplication {

    static void main(String[] args) {
        SpringApplication.run(BookingServiceApplication.class, args);
    }
}
