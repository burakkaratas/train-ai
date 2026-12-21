package com.reservation.platform.client;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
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
 * {@link RetryPolicy}) ve logu, HTTP Interface grubu başına bir devre kesici. Devreler uygulamanın ortak kaydından
 * gelir ({@link ReservationCircuitBreakers}, ADR-0070): log ve metrikleri orada, Redis'in devresiyle aynı.
 * {@link ReservationServiceClientAutoConfiguration} her grubun adaptörünü {@link #decorate(HttpExchangeAdapter, String)}
 * ile sarar.
 *
 * <p>Metrik (ADR-0062): {@value #RETRIES} (servis başına yeniden deneme); devrenin sayaçları
 * {@link ReservationCircuitBreakers}'ta. OpenTelemetry kapalıysa sayaçlar noop'tur.
 */
public final class ServiceClientResilience {

    static final String RETRIES = "reservation.client.retries";

    private static final Logger LOG = LoggerFactory.getLogger(ServiceClientResilience.class);

    private final ServiceClientResilienceProperties properties;
    private final ReservationCircuitBreakers breakers;
    private final RetryPolicy retryPolicy;
    private final RetryListener retryListener;

    public ServiceClientResilience(
            ServiceClientResilienceProperties properties,
            OpenTelemetry openTelemetry,
            ReservationCircuitBreakers breakers) {
        this.properties = properties;
        this.breakers = breakers;
        LongCounter retries = openTelemetry
                .getMeter(ServiceClientResilience.class.getPackageName())
                .counterBuilder(RETRIES)
                .setDescription("Servisler arası çağrının yeniden denemeleri")
                .setUnit("{retry}")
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
                retries.add(1, Attributes.of(ReservationCircuitBreakers.SERVICE, retryable.getName()));
            }
        };
    }

    /** Grubun çevrilmiş adaptörünü yeniden deneme ve devre kesiciyle sarar. */
    HttpExchangeAdapter decorate(HttpExchangeAdapter translated, String service) {
        RetryTemplate retry = new RetryTemplate(retryPolicy);
        retry.setRetryListener(retryListener);
        return new ResilientExchangeAdapter(
                translated,
                service,
                retry,
                breakers.circuitBreaker(
                        service, properties.circuitBreaker(), ServiceClientResilience::isDownstreamFailure));
    }

    /** Devrelerin kaydı (Redis'inki dahil); testler durumu buradan okur ve sıfırlar. */
    public CircuitBreakerRegistry circuitBreakers() {
        return breakers.registry();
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
}
