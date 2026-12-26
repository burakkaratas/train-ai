package com.reservation.webbff;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * web-bff giriş noktası (ADR-0095, ADR-0096): tarayıcı uygulamalarının (müşteri, sağlayıcı) kimlik ve API kapısı. İş
 * mantığı yok: girişi platform yapar, {@code /api/v1/**} api-gateway'e gider, statik dosyalar jar'dan.
 */
@SpringBootApplication
public class WebBffApplication {

    static void main(String[] args) {
        SpringApplication.run(WebBffApplication.class, args);
    }
}
