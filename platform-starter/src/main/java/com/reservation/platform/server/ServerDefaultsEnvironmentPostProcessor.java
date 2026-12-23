package com.reservation.platform.server;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Gömülü Tomcat'in varsayılanları (ADR-0033, ADR-0068). Gateway dahil beş serviste aynı.
 *
 * <p><b>{@code server.tomcat.accept-count}: 100 yerine {@value #ACCEPT_COUNT}.</b> Bu sayı, uygulamanın henüz kabul
 * etmediği bağlantıların işletim sistemindeki kuyruğudur (listen backlog). Sanal thread'lerle (ADR-0003) istek başına
 * thread sınırı yok; sınır bağlantının kabul edilme hızı. Yeni açılmış (JIT'i soğuk) bir servise aynı anda 500 bağlantı
 * gelince kuyruk taştı: Windows'ta 124-165 istek "connection refused" aldı (load-tests, SameSlotHoldSimulation).
 * Linux taşan bağlantıyı reddetmez, SYN'i düşürür; istemci yaklaşık bir saniye sonra yeniden dener, aynı istek o kadar
 * gecikir. Kuyruk büyüyünce ikisi de kalkar. Linux kuyruğu {@code net.core.somaxconn} ile sınırlar (5.4'ten beri 4096).
 *
 * <p><b>Kapanış (ADR-0068): {@code server.shutdown=graceful}, faz süresi {@value #SHUTDOWN_PHASE_TIMEOUT}.</b> Spring Boot
 * 3.4'ten beri varsayılan zaten graceful; burada açıkça yazılır ki chart'ın {@code terminationGracePeriodSeconds} formülü
 * (preStop + faz + pay = 5 + 30 + 10 = 45 s) bir varsayılana değil bu satıra dayansın. Graceful kapanışta Tomcat yeni
 * bağlantı kabul etmez, eldeki istekler (sanal thread'lerde) bitirilir, faz süresi dolunca kalanlar kesilir; Quartz çalışan
 * işi bitirir ({@code SchedulingDefaultsEnvironmentPostProcessor}), OpenTelemetry exporter'ları bean kapanışında son
 * verileri yollar. Kubernetes SIGTERM'i preStop bittikten sonra yollar; faz süresi grace period'dan küçük olmalı, yoksa
 * SIGKILL (exit 137) kapanışı yarıda keser.
 *
 * <p><b>Proxy başlıkları (ADR-0077): {@code server.request.header.forwarded.strategy=web-server}.</b> Tomcat'in
 * {@code RemoteIpValve}'ı güvenilir bir proxy'den (Tomcat'in iç ağları: 10/8, 172.16/12, 192.168/16, 127/8, ...) gelen
 * {@code X-Forwarded-For}, {@code -Proto}, {@code -Host} ve {@code -Port}'u isteğin adresine ve şemasına uygular;
 * {@code Location} gibi mutlak adresler istemcinin gördüğü adresle kurulur ({@code ServletUriComponentsBuilder}), istek
 * yapanın adresi istemcininkidir. Spring Boot bu stratejiyi Kubernetes'te kendisi seçer, başka yerde seçmez; burada
 * açıkça yazılır ki testler ve yerel çalıştırma cluster'daki gibi davransın. Spring Boot 4.2'den beri eski
 * {@code server.forward-headers-strategy} kullanımdan kalktı (4.4'te gider), ikisi birlikte verilemez.
 *
 * <p>Bu kaynak <b>en düşük önceliğe</b> eklenir: servisin {@code application.yaml}'ı, ortam değişkeni
 * ({@code SERVER_TOMCAT_ACCEPT_COUNT}) ya da komut satırı her zaman üstün gelir.
 */
public final class ServerDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationServerDefaults";
    static final String ACCEPT_COUNT_PROPERTY = "server.tomcat.accept-count";
    static final int ACCEPT_COUNT = 1000;
    static final String SHUTDOWN_PROPERTY = "server.shutdown";
    static final String SHUTDOWN_PHASE_TIMEOUT_PROPERTY = "spring.lifecycle.timeout-per-shutdown-phase";
    static final String FORWARDED_STRATEGY_PROPERTY = "server.request.header.forwarded.strategy";

    /** Bir kapanış fazının (Tomcat'in eldeki istekleri bitirmesi, Quartz'ın işi bitirmesi) üst sınırı. */
    static final String SHUTDOWN_PHASE_TIMEOUT = "30s";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment
                .getPropertySources()
                .addLast(new MapPropertySource(
                        PROPERTY_SOURCE_NAME,
                        Map.of(
                                ACCEPT_COUNT_PROPERTY,
                                ACCEPT_COUNT,
                                SHUTDOWN_PROPERTY,
                                "graceful",
                                SHUTDOWN_PHASE_TIMEOUT_PROPERTY,
                                SHUTDOWN_PHASE_TIMEOUT,
                                FORWARDED_STRATEGY_PROPERTY,
                                "web-server")));
    }
}
