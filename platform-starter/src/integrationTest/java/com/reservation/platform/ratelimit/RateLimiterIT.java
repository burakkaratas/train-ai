package com.reservation.platform.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.ratelimit.RateLimitDecision.Allowed;
import com.reservation.platform.ratelimit.RateLimitDecision.Limited;
import com.reservation.platform.ratelimit.RateLimitDecision.Unavailable;
import com.reservation.platform.redis.RedisNamespace;
import com.reservation.platform.redis.ResilientStringRedisTemplate;
import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import com.reservation.platform.test.ReservationRedis;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * İstek sınırı (ADR-0077) gerçek Redis'te ({@link ReservationRedis}: compose'un başlatma betiği, ACL'ler aynı), gateway'in
 * kullanıcısıyla ({@code ~gateway:*}): sayaç, pencere, kopyaların paylaştığı sayaç, aynı anda gelen istekler ve Redis'in
 * yokluğu.
 *
 * <p>Saat elle ilerler ve geleceğe kurulur: pencerenin bitişi ({@code PXAT}) Redis'in saatinden ileride olmalı, yoksa
 * anahtar yazıldığı anda silinir. Her koşu yeni bir pencerede başlar, eski koşunun sayacı karışmaz.
 */
class RateLimiterIT {

    static final RateLimitPolicy API = new RateLimitPolicy(3, Duration.ofMinutes(1));

    static LettuceConnectionFactory gateway;
    static StringRedisTemplate admin;
    static LettuceConnectionFactory adminFactory;

    final MovableClock clock = new MovableClock(Instant.now()
            .plus(1, ChronoUnit.DAYS)
            .truncatedTo(ChronoUnit.MINUTES)
            .plusSeconds(20));
    final InMemoryMetricReader reader = InMemoryMetricReader.create();
    final OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
            .setMeterProvider(
                    SdkMeterProvider.builder().registerMetricReader(reader).build())
            .build();

    @BeforeAll
    static void connect() {
        gateway = factory(ReservationRedis.port(), "gateway");
        adminFactory = factory(ReservationRedis.port(), ReservationRedis.ADMIN);
        admin = new StringRedisTemplate(adminFactory);
    }

    @AfterAll
    static void disconnect() {
        gateway.destroy();
        adminFactory.destroy();
    }

    @AfterEach
    void closeTelemetry() {
        openTelemetry.close();
    }

    @Test
    void requestsUpToTheLimitPassAndTheNextOneWaitsForTheWindowToEnd() {
        RateLimiter limiter = limiter(gateway);
        String caller = caller();

        assertThat(List.of(
                        limiter.acquire("api", caller), limiter.acquire("api", caller), limiter.acquire("api", caller)))
                .containsExactly(new Allowed(2), new Allowed(1), new Allowed(0));
        // Saat pencerenin 20. saniyesinde: pencere 40 saniye sonra biter.
        assertThat(limiter.acquire("api", caller)).isEqualTo(new Limited(Duration.ofSeconds(40)));

        clock.advance(Duration.ofSeconds(30));
        assertThat(limiter.acquire("api", caller)).isEqualTo(new Limited(Duration.ofSeconds(10)));
    }

    /** Reddedilen istek sayacı büyütmez: sınırdaki değer kalır, yeni pencerede sayı sıfırdan başlar. */
    @Test
    void aRejectedRequestIsNotCountedAndTheNextWindowStartsAfresh() {
        RateLimiter limiter = limiter(gateway);
        String caller = caller();
        for (int i = 0; i < 5; i++) {
            limiter.acquire("api", caller);
        }

        assertThat(admin.opsForValue().get(key(caller))).isEqualTo("3");
        // İlk ret güvenlik satırını yazdı; işaret pencereyle ölür, sonraki retler satır yazmaz.
        assertThat(admin.opsForValue().get(key(caller) + ":excess")).isEqualTo("1");
        assertThat(admin.getExpire(key(caller) + ":excess")).isPositive();

        clock.advance(Duration.ofMinutes(1));
        assertThat(limiter.acquire("api", caller)).isEqualTo(new Allowed(2));
    }

    /** Anahtar gateway'in önekinde ve pencereyle birlikte ölür: süresi pencerenin bitişi. */
    @Test
    void theCounterExpiresWhenItsWindowEnds() {
        RateLimiter limiter = limiter(gateway);
        String caller = caller();

        limiter.acquire("api", caller);
        limiter.acquire("api", caller);

        Long expiresAt = admin.execute(
                new DefaultRedisScript<>("return redis.call('PEXPIRETIME', KEYS[1])", Long.class),
                List.of(key(caller)));
        assertThat(expiresAt).isEqualTo(windowEnd());
    }

    @Test
    void callersAndPoliciesAreCountedSeparately() {
        RateLimiter limiter =
                limiter(gateway, Map.of("api", API, "docs", new RateLimitPolicy(1, Duration.ofMinutes(1))));
        String ayse = caller();
        String john = caller();
        for (int i = 0; i < 3; i++) {
            limiter.acquire("api", ayse);
        }

        assertThat(limiter.acquire("api", ayse)).isInstanceOf(Limited.class);
        assertThat(limiter.acquire("api", john)).isEqualTo(new Allowed(2));
        assertThat(limiter.acquire("docs", ayse)).isEqualTo(new Allowed(0));
        assertThat(limiter.acquire("docs", ayse)).isInstanceOf(Limited.class);
    }

    /** Gateway'in kopyaları aynı sayacı paylaşır: sınır kopya başına değil, çağıran başına. */
    @Test
    void replicasShareTheCounter() {
        RateLimiter first = limiter(gateway);
        RateLimiter second = limiter(gateway);
        String caller = caller();

        first.acquire("api", caller);
        second.acquire("api", caller);
        first.acquire("api", caller);

        assertThat(second.acquire("api", caller)).isInstanceOf(Limited.class);
    }

    /** Okuma, karar ve yazma tek komut: aynı anda gelen istekler sınırı aşamaz. */
    @Test
    void concurrentRequestsCannotExceedTheLimit() throws Exception {
        RateLimiter limiter = limiter(gateway, Map.of("api", new RateLimitPolicy(20, Duration.ofMinutes(1))));
        String caller = caller();
        List<Callable<RateLimitDecision>> requests = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            requests.add(() -> limiter.acquire("api", caller));
        }

        List<RateLimitDecision> decisions = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Future<RateLimitDecision> decision : executor.invokeAll(requests)) {
                decisions.add(decision.get());
            }
        }

        assertThat(decisions).filteredOn(Allowed.class::isInstance).hasSize(20);
        assertThat(decisions).filteredOn(Limited.class::isInstance).hasSize(80);
    }

    /**
     * Redis'e ulaşılamazsa istek sayılmadan geçer (fail-open); devre açılınca (beş düşüş) komut denenmez, karar yine
     * aynı ve beklemesiz.
     */
    @Test
    void withoutRedisRequestsPassUncounted() {
        LettuceConnectionFactory nowhere = factory(1, "gateway");
        try {
            RateLimiter limiter = limiter(nowhere);
            String caller = caller();
            for (int i = 0; i < 5; i++) {
                assertThat(limiter.acquire("api", caller)).isEqualTo(new Unavailable());
            }

            long start = System.nanoTime();
            assertThat(limiter.acquire("api", caller)).isEqualTo(new Unavailable());
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(100));
            assertThat(decisions("unavailable")).isEqualTo(6);
        } finally {
            nowhere.destroy();
        }
    }

    @Test
    void everyDecisionIsCountedWithItsPolicyAndOutcome() {
        RateLimiter limiter = limiter(gateway);
        String caller = caller();
        for (int i = 0; i < 5; i++) {
            limiter.acquire("api", caller);
        }

        assertThat(decisions("allowed")).isEqualTo(3);
        assertThat(decisions("limited")).isEqualTo(2);
    }

    @Test
    void anUnknownPolicyIsAConfigurationError() {
        RateLimiter limiter = limiter(gateway);

        assertThatThrownBy(() -> limiter.acquire("missing", caller()))
                .isInstanceOfSatisfying(SystemException.class, exception -> {
                    assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CONFIGURATION_INVALID);
                    assertThat(exception.args()).containsExactly("reservation.rate-limit.policies", "missing");
                });
    }

    private RateLimiter limiter(LettuceConnectionFactory factory) {
        return limiter(factory, Map.of("api", API));
    }

    private RateLimiter limiter(LettuceConnectionFactory factory, Map<String, RateLimitPolicy> policies) {
        var redis = new ResilientStringRedisTemplate(
                factory, ReservationCircuitBreakers.noop(), CircuitBreakerSettings.defaults());
        redis.afterPropertiesSet();
        return new RateLimiter(
                redis, new RedisNamespace("gateway"), new RateLimitProperties(policies), clock, openTelemetry);
    }

    private long decisions(String outcome) {
        return reader.collectAllMetrics().stream()
                .filter(metric -> metric.getName().equals(RateLimiter.DECISIONS))
                .map(MetricData::getLongSumData)
                .flatMap(sum -> sum.getPoints().stream())
                .filter(point -> outcome.equals(point.getAttributes().get(RateLimiter.OUTCOME)))
                .mapToLong(point -> point.getValue())
                .sum();
    }

    private String key(String caller) {
        return "gateway:rate:api:" + caller + ":"
                + clock.millis() / API.window().toMillis();
    }

    private long windowEnd() {
        long window = API.window().toMillis();
        return (clock.millis() / window + 1) * window;
    }

    private static String caller() {
        return "user:" + UUID.randomUUID();
    }

    private static LettuceConnectionFactory factory(int port, String user) {
        var configuration = new RedisStandaloneConfiguration(ReservationRedis.host(), port);
        configuration.setUsername(user);
        configuration.setPassword(ReservationRedis.password(user));
        var factory = new LettuceConnectionFactory(
                configuration,
                LettuceClientConfiguration.builder()
                        .commandTimeout(Duration.ofMillis(500))
                        .build());
        factory.afterPropertiesSet();
        factory.start();
        return factory;
    }

    /** Elle ilerleyen saat. */
    static final class MovableClock extends Clock {

        private Instant now;

        MovableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
