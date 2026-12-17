package com.reservation.platform.server;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Gömülü Tomcat'in varsayılanları (ADR-0033). Gateway dahil beş serviste aynı.
 *
 * <p><b>{@code server.tomcat.accept-count}: 100 yerine {@value #ACCEPT_COUNT}.</b> Bu sayı, uygulamanın henüz kabul
 * etmediği bağlantıların işletim sistemindeki kuyruğudur (listen backlog). Sanal thread'lerle (ADR-0003) istek başına
 * thread sınırı yok; sınır bağlantının kabul edilme hızı. Yeni açılmış (JIT'i soğuk) bir servise aynı anda 500 bağlantı
 * gelince kuyruk taştı: Windows'ta 124-165 istek "connection refused" aldı (load-tests, SameSlotHoldSimulation).
 * Linux taşan bağlantıyı reddetmez, SYN'i düşürür; istemci yaklaşık bir saniye sonra yeniden dener, aynı istek o kadar
 * gecikir. Kuyruk büyüyünce ikisi de kalkar. Linux kuyruğu {@code net.core.somaxconn} ile sınırlar (5.4'ten beri 4096).
 *
 * <p>Bu kaynak <b>en düşük önceliğe</b> eklenir: servisin {@code application.yaml}'ı, ortam değişkeni
 * ({@code SERVER_TOMCAT_ACCEPT_COUNT}) ya da komut satırı her zaman üstün gelir.
 */
public final class ServerDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationServerDefaults";
    static final String ACCEPT_COUNT_PROPERTY = "server.tomcat.accept-count";
    static final int ACCEPT_COUNT = 1000;

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment
                .getPropertySources()
                .addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, Map.of(ACCEPT_COUNT_PROPERTY, ACCEPT_COUNT)));
    }
}
