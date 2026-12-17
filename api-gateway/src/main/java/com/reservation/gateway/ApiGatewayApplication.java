package com.reservation.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** api-gateway giriş noktası. Şimdilik iş mantığı yok; servisin ayağa kalktığı integration testiyle doğrulanır. */
@SpringBootApplication
public class ApiGatewayApplication {

    static void main(String[] args) {
        SpringApplication.run(ApiGatewayApplication.class, args);
    }
}
