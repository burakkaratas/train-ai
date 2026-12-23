package com.reservation.platform.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.Meter;
import java.util.Locale;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Uygulamanın devre kesicileri tek kayıtta (Resilience4j {@link CircuitBreakerRegistry}): servisler arası çağrının
 * karşı servis başına devresi (ADR-0069), Redis'in devresi (ADR-0070) ve olay yayınının devresi (ADR-0072) aynı logu ve
 * aynı metrikleri paylaşır. Kayda
 * eklenen her devre izlenir: açılış WARN (düşüş oranı ve bekleme süresiyle), öbür geçişler INFO; OpenTelemetry
 * (ADR-0062) sayaçları {@value #TRANSITIONS} ({@code service}, {@code state}) ve {@value #REJECTED} ({@code service}).
 * OpenTelemetry kapalıysa sayaçlar noop'tur.
 *
 * <p>Hangi hatanın düşüş sayıldığına devreyi kuran karar verir: HTTP'de ulaşılamama ve 5xx, Redis'te ulaşılamama ve
 * komut süresi, Kafka'da ulaşılamama. 4xx ya da hatalı bir Redis komutu başarıdır: karşı taraf ayakta ve yanıt veriyor; devre karşı tarafın
 * yokluğunu ölçer, isteklerin doğruluğunu değil.
 */
public final class ReservationCircuitBreakers {

    public static final String TRANSITIONS = "reservation.client.circuit_breaker.transitions";
    public static final String REJECTED = "reservation.client.circuit_breaker.rejected";
    public static final AttributeKey<String> SERVICE = AttributeKey.stringKey("service");
    public static final AttributeKey<String> STATE = AttributeKey.stringKey("state");

    private static final Logger LOG = LoggerFactory.getLogger(ReservationCircuitBreakers.class);

    private final CircuitBreakerRegistry registry = CircuitBreakerRegistry.ofDefaults();
    private final LongCounter transitionCounter;
    private final LongCounter rejectedCounter;

    public ReservationCircuitBreakers(OpenTelemetry openTelemetry) {
        Meter meter = openTelemetry.getMeter(ReservationCircuitBreakers.class.getPackageName());
        this.transitionCounter = meter.counterBuilder(TRANSITIONS)
                .setDescription("Devre kesicinin durum geçişleri; state geçilen durum")
                .setUnit("{transition}")
                .build();
        this.rejectedCounter = meter.counterBuilder(REJECTED)
                .setDescription("Devre açıkken denenmeden reddedilen çağrılar")
                .setUnit("{call}")
                .build();
        registry.getEventPublisher().onEntryAdded(added -> observe(added.getAddedEntry()));
    }

    /** Sayaçsız kayıt: OpenTelemetry'si olmayan testler ve elle kurulan şablonlar için. */
    public static ReservationCircuitBreakers noop() {
        return new ReservationCircuitBreakers(OpenTelemetry.noop());
    }

    /**
     * Adı verilen devreyi kurar ya da kurulmuşsa onu döner (kurulmuşsa ayar ve yüklem yok sayılır: bir ad, bir devre).
     *
     * @param name devrenin adı; log ve metriklerde {@code service}
     * @param settings pencere, eşik ve süreler
     * @param isFailure düşüş sayılan hata; başka hata başarı sayılır
     */
    public CircuitBreaker circuitBreaker(String name, CircuitBreakerSettings settings, Predicate<Throwable> isFailure) {
        return registry.circuitBreaker(name, config(settings, isFailure, _ -> false));
    }

    /**
     * Servislere açık devre ({@link ReservationCircuit}, ADR-0077): Resilience4j tipi görünmez, sonucu da düşüş
     * sayılabilir; ör. gateway'in proxy'sinde servisin 5xx yanıtı exception'sız döner ama düşüştür. Kurulmuşsa onu
     * döner (ayar ve yüklemler yok sayılır).
     *
     * @param isFailure düşüş sayılan hata; başka hata başarı sayılır
     * @param isFailedResult düşüş sayılan sonuç; başka sonuç başarı sayılır
     */
    public ReservationCircuit circuit(
            String name,
            CircuitBreakerSettings settings,
            Predicate<Throwable> isFailure,
            Predicate<Object> isFailedResult) {
        return new ReservationCircuit(registry.circuitBreaker(name, config(settings, isFailure, isFailedResult)));
    }

    /** Kayıt; testler devrelerin durumunu buradan okur ve sıfırlar. */
    public CircuitBreakerRegistry registry() {
        return registry;
    }

    private static CircuitBreakerConfig config(
            CircuitBreakerSettings settings, Predicate<Throwable> isFailure, Predicate<Object> isFailedResult) {
        return CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(settings.slidingWindowSize())
                .minimumNumberOfCalls(settings.minimumNumberOfCalls())
                .failureRateThreshold(settings.failureRateThreshold())
                .waitDurationInOpenState(settings.waitDurationInOpenState())
                .permittedNumberOfCallsInHalfOpenState(settings.permittedNumberOfCallsInHalfOpenState())
                .recordException(isFailure)
                .recordResult(isFailedResult)
                .build();
    }

    private void observe(CircuitBreaker breaker) {
        String service = breaker.getName();
        breaker.getEventPublisher()
                .onStateTransition(event -> {
                    CircuitBreaker.State to = event.getStateTransition().getToState();
                    String state = to.name().toLowerCase(Locale.ROOT);
                    if (to == CircuitBreaker.State.OPEN) {
                        LOG.warn(
                                "{} devresi açıldı: son {} çağrının %{}'i düştü, {} ms reddedilecek",
                                service,
                                breaker.getMetrics().getNumberOfBufferedCalls(),
                                Math.round(breaker.getMetrics().getFailureRate()),
                                breaker.getCircuitBreakerConfig()
                                        .getWaitIntervalFunctionInOpenState()
                                        .apply(1));
                    } else {
                        LOG.info("{} devresi {} durumuna geçti", service, state);
                    }
                    transitionCounter.add(1, Attributes.of(SERVICE, service, STATE, state));
                })
                .onCallNotPermitted(event -> rejectedCounter.add(1, Attributes.of(SERVICE, service)));
    }
}
