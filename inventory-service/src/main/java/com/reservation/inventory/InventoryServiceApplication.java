package com.reservation.inventory;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Uygulamanın giriş noktası.
 *
 * <p>{@code @SpringBootApplication} üç anotasyonun birleşimidir:
 * {@code @SpringBootConfiguration} (bu sınıf bir yapılandırmadır),
 * {@code @EnableAutoConfiguration} (classpath'e bakıp otomatik yapılandırma yap) ve
 * {@code @ComponentScan} (bu paket ve alt paketlerdeki bileşenleri bul).
 */
@SpringBootApplication
public class InventoryServiceApplication {

    static void main(String[] args) {
        // YENİ (JDK 25, JEP 512): main metodunun public olması gerekmiyor.
        // Spring Boot 4 de bu yeni "launch protocol"ü destekliyor.
        SpringApplication.run(InventoryServiceApplication.class, args);
    }
}
