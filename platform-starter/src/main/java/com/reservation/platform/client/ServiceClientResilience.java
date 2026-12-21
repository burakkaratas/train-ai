package com.reservation.platform.client;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.Meter;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.retry.RetryListener;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryState;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.core.retry.Retryable;
import org.springframework.web.service.invoker.HttpExchangeAdapter;

/**
 * Servisler arası çağrının dayanıklılık parçaları (ADR-0069): yeniden deneme politikası (Spring Framework 7
 * {@link RetryPolicy}), HTTP Interface grubu başına bir devre kesici (Resilience4j {@link CircuitBreakerRegistry}),
 * ikisinin logu ve metrikleri. {@link ReservationServiceClientAutoConfiguration} her grubun adaptörünü
 * {@link #decorate(HttpExchangeAdapter, String)} ile sarar.
 *
 * <p>Metrikler (ADR-0062): {@value #RETRIES} (servis başına yeniden deneme), {@value #TRANSITIONS} (devrenin geçtiği
 * durum), {@value #REJECTED} (devre açıkken reddedilen çağrı). OpenTelemetry kapalıysa sayaçlar noop'tur.
 */
public final class ServiceClientResilience {

    static final String RETRIES = "reservation.client.retries";
    static final String TRANSITIONS = "reservation.client.circuit_breaker.transitions";
    static final String REJECTED = "reservation.client.circuit_breaker.rejected";
    static final AttributeKey<String> SERVICE = AttributeKey.stringKey("service");
    static final AttributeKey<String> STATE = AttributeKey.stringKey("state");

    private static final Logger LOG = LoggerFactory.getLogger(ServiceClientResilience.class);

    private final CircuitBreakerRegistry breakers;
    private final RetryPolicy retryPolicy;
    private final RetryListener retryListener;
    private final LongCounter transitionCounter;
    private final LongCounter rejectedCounter;

    public ServiceClientResilience(ServiceClientResilienceProperties properties, OpenTelemetry openTelemetry) {
        Meter meter = openTelemetry.getMeter(ServiceClientResilience.class.getPackageName());
        LongCounter retries = meter.counterBuilder(RETRIES)
                .setDescription("Servisler arası çağrının yeniden denemeleri")
                .setUnit("{retry}")
                .build();
        this.transitionCounter = meter.counterBuilder(TRANSITIONS)
                .setDescription("Devre kesicinin durum geçişleri; state geçilen durum")
                .setUnit("{transition}")
                .build();
        this.rejectedCounter = meter.counterBuilder(REJECTED)
                .setDescription("Devre açıkken denenmeden reddedilen çağrılar")
                .setUnit("{call}")
                .build();
        this.retryPolicy = retryPolicy(properties.retry());
        this.retryListener = new RetryListener() {
            @Override
            public void beforeRetry(RetryPolicy policy, Retryable<?> retryable, RetryState state) {
                LOG.info(
                        "{} yeniden deneniyor ({}. yeniden deneme): {}",
                        retryable.getName(),
                        state.getRetryCount(),
                        describe(state.getLastException()));
                retries.add(1, Attributes.of(SERVICE, retryable.getName()));
            }
        };
        this.breakers = CircuitBreakerRegistry.of(circuitBreakerConfig(properties.circuitBreaker()));
        breakers.getEventPublisher().onEntryAdded(added -> observe(added.getAddedEntry()));
    }

    /** Grubun çevrilmiş adaptörünü yeniden deneme ve devre kesiciyle sarar. */
    HttpExchangeAdapter decorate(HttpExchangeAdapter translated, String service) {
        RetryTemplate retry = new RetryTemplate(retryPolicy);
        retry.setRetryListener(retryListener);
        return new ResilientExchangeAdapter(translated, service, retry, breakers.circuitBreaker(service));
    }

    /** Grupların devre kesicileri; testler durumu buradan okur ve sıfırlar. */
    public CircuitBreakerRegistry circuitBreakers() {
        return breakers;
    }

    /** Yeniden deneme logunda hatanın kısa hali: açık tipin kodu (ve varsa karşı servisin durumu), yığın izi yok. */
    private static String describe(Throwable failure) {
        if (failure instanceof ApiCallException api) {
            RemoteError remote = api.remote();
            return remote == null ? api.code() : api.code() + " (" + remote.status() + ")";
        }
        return failure.toString();
    }

    /**
     * Yeniden denenecek hata: ulaşılamama ({@code PLT-API-0001}) ya da karşı servisin 503'ü. Başka hiçbir şey denenmez:
     * 4xx ve diğer 5xx karşı servisin kararıdır, okunamayan yanıt sözleşme hatasıdır, {@code PLT-API-0004} devrenin
     * kendisidir.
     */
    static boolean isTransient(Throwable failure) {
        if (!(failure instanceof ApiCallException api)) {
            return false;
        }
        RemoteError remote = api.remote();
        return remote == null ? PlatformErrorCodes.DOWNSTREAM_UNREACHABLE.equals(api.code()) : remote.status() == 503;
    }

    /**
     * Devreye düşüş sayılan hata: ulaşılamama ve karşı servisin 5xx'i. 4xx ve okunamayan yanıt başarı sayılır: servis
     * ayakta ve karar veriyor; devre servisin yokluğunu ölçer, isteklerin doğruluğunu değil.
     */
    static boolean isDownstreamFailure(Throwable failure) {
        if (!(failure instanceof ApiCallException api)) {
            return false;
        }
        RemoteError remote = api.remote();
        return remote == null ? PlatformErrorCodes.DOWNSTREAM_UNREACHABLE.equals(api.code()) : remote.status() >= 500;
    }

    private static RetryPolicy retryPolicy(ServiceClientResilienceProperties.Retry retry) {
        return RetryPolicy.builder()
                .maxRetries(retry.maxRetries())
                .delay(retry.delay())
                .multiplier(retry.multiplier())
                .maxDelay(retry.maxDelay())
                .jitter(retry.jitter())
                .predicate(ServiceClientResilience::isTransient)
                .build();
    }

    private static CircuitBreakerConfig circuitBreakerConfig(ServiceClientResilienceProperties.Breaker breaker) {
        return CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(breaker.slidingWindowSize())
                .minimumNumberOfCalls(breaker.minimumNumberOfCalls())
                .failureRateThreshold(breaker.failureRateThreshold())
                .waitDurationInOpenState(breaker.waitDurationInOpenState())
                .permittedNumberOfCallsInHalfOpenState(breaker.permittedNumberOfCallsInHalfOpenState())
                .recordException(ServiceClientResilience::isDownstreamFailure)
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
