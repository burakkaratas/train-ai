package com.reservation.platform.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.client.ServiceClientResilienceProperties.Retry;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.opentelemetry.api.OpenTelemetry;
import java.net.ConnectException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.web.service.invoker.HttpExchangeAdapter;
import org.springframework.web.service.invoker.HttpRequestValues;

/**
 * Yeniden deneme ve devre kesici kararları (ADR-0069), ağsız: adaptörün altına yazılı hatalar veren sahte bir adaptör
 * konur. Gerçek ağ, gerçek zaman aşımı ve WireMock ile {@code ServiceClientResilienceIT}.
 */
class ResilientExchangeAdapterTest {

    private static final HttpRequestValues GET = HttpRequestValues.builder()
            .setHttpMethod(HttpMethod.GET)
            .setUriTemplate("/holds/1")
            .build();

    private static final HttpRequestValues POST = HttpRequestValues.builder()
            .setHttpMethod(HttpMethod.POST)
            .setUriTemplate("/holds/1/confirm")
            .build();

    private static final ParameterizedTypeReference<String> STRING = new ParameterizedTypeReference<>() {};

    /** Hızlı yeniden deneme: iki yeniden deneme, 1 ms bekleme. Devre 4 çağrılık pencere, %50, 200 ms açık kalır. */
    private static final ServiceClientResilienceProperties FAST = new ServiceClientResilienceProperties(
            new Retry(2, Duration.ofMillis(1), 1.0, Duration.ofMillis(1), Duration.ZERO),
            new CircuitBreakerSettings(4, 4, 50, Duration.ofMillis(200), 1));

    /** Yeniden denemesiz: devre testleri her çağrının tek deneme olmasını ister. */
    private static final ServiceClientResilienceProperties NO_RETRY = new ServiceClientResilienceProperties(
            new Retry(0, Duration.ofMillis(1), 1.0, Duration.ofMillis(1), Duration.ZERO),
            new CircuitBreakerSettings(4, 4, 50, Duration.ofMillis(200), 1));

    private final Scripted downstream = new Scripted();

    @Test
    void anUnreachableCallIsRetriedUntilItSucceeds() {
        downstream.next(
                ResilientExchangeAdapterTest::unreachable, ResilientExchangeAdapterTest::unreachable, () -> "ok");

        assertThat(resilient(FAST).exchangeForBody(GET, STRING)).isEqualTo("ok");
        assertThat(downstream.calls()).isEqualTo(3);
    }

    @Test
    void a503FromTheServiceIsRetried() {
        downstream.next(rejected(503), () -> "ok");

        assertThat(resilient(FAST).exchangeForBody(GET, STRING)).isEqualTo("ok");
        assertThat(downstream.calls()).isEqualTo(2);
    }

    /** Her çağrı denenir, yöntem ayrımı yok: servisler arası uç noktalar idempotent (ADR-0042, ADR-0047). */
    @Test
    void aPostIsRetriedLikeAGet() {
        downstream.next(ResilientExchangeAdapterTest::unreachable, () -> "sold");

        assertThat(resilient(FAST).exchangeForBody(POST, STRING)).isEqualTo("sold");
        assertThat(downstream.calls()).isEqualTo(2);
    }

    @Test
    void retriesStopAtTheBudgetAndTheLastFailureIsThrown() {
        downstream.always(ResilientExchangeAdapterTest::unreachable);

        assertThatThrownBy(() -> resilient(FAST).exchangeForBody(GET, STRING))
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE));
        assertThat(downstream.calls()).as("ilk deneme + iki yeniden deneme").isEqualTo(3);
    }

    /** Karşı servisin kararı yeniden denenmez: 404 ve 500 aynı yanıtı getirir. */
    @Test
    void aRejectionOtherThan503IsNotRetried() {
        for (int status : new int[] {404, 409, 500}) {
            Scripted service = new Scripted().always(rejected(status));
            ResilientExchangeAdapter adapter = resilient(FAST, service);

            assertThatThrownBy(() -> adapter.exchangeForBody(GET, STRING))
                    .isInstanceOfSatisfying(
                            ApiCallException.class,
                            failed -> assertThat(failed.remote())
                                    .extracting(RemoteError::status)
                                    .isEqualTo(status));
            assertThat(service.calls()).as("durum %d", status).isEqualTo(1);
        }
    }

    /** Okunamayan yanıt sözleşme hatasıdır: yeniden denemek aynı yanıtı getirir. */
    @Test
    void anUnreadableResponseIsNotRetried() {
        downstream.always(() -> {
            throw new ApiCallException(
                    PlatformErrorCodes.DOWNSTREAM_RESPONSE_INVALID, new RuntimeException("not json"));
        });

        assertThatThrownBy(() -> resilient(FAST).exchangeForBody(GET, STRING))
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_RESPONSE_INVALID));
        assertThat(downstream.calls()).isEqualTo(1);
    }

    /** Bizim olmayan bir hata (çevrilmemiş) olduğu gibi geçer, denenmez. */
    @Test
    void aForeignFailurePassesThroughOnce() {
        downstream.always(() -> {
            throw new IllegalStateException("programlama hatası");
        });

        assertThatThrownBy(() -> resilient(FAST).exchangeForBody(GET, STRING))
                .isInstanceOf(IllegalStateException.class);
        assertThat(downstream.calls()).isEqualTo(1);
    }

    @Test
    void repeatedFailuresOpenTheCircuitAndCallsAreRejectedWithoutReachingTheService() {
        ServiceClientResilience resilience =
                new ServiceClientResilience(NO_RETRY, OpenTelemetry.noop(), ReservationCircuitBreakers.noop());
        ResilientExchangeAdapter adapter = resilient(resilience);
        downstream.always(ResilientExchangeAdapterTest::unreachable);

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> adapter.exchangeForBody(GET, STRING)).isInstanceOf(ApiCallException.class);
        }
        assertThat(breaker(resilience).getState()).isEqualTo(CircuitBreaker.State.OPEN);

        assertThatThrownBy(() -> adapter.exchangeForBody(GET, STRING))
                .isInstanceOfSatisfying(ApiCallException.class, failed -> {
                    assertThat(failed.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE);
                    assertThat(failed.isUnavailable()).isTrue();
                    assertThat(failed.retryAfter()).isEqualTo(Duration.ofMillis(200));
                    assertThat(failed.remote()).isNull();
                });
        assertThat(downstream.calls()).as("açık devrede servis çağrılmaz").isEqualTo(4);
    }

    /** Yarı açıkta tek deneme çağrısı: başarılıysa devre kapanır, düşerse yeniden açılır. */
    @Test
    void afterTheWaitOneProbeCallDecidesTheCircuit() throws InterruptedException {
        ServiceClientResilience resilience =
                new ServiceClientResilience(NO_RETRY, OpenTelemetry.noop(), ReservationCircuitBreakers.noop());
        ResilientExchangeAdapter adapter = resilient(resilience);
        downstream.always(ResilientExchangeAdapterTest::unreachable);
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> adapter.exchangeForBody(GET, STRING)).isInstanceOf(ApiCallException.class);
        }

        Thread.sleep(250);
        assertThatThrownBy(() -> adapter.exchangeForBody(GET, STRING))
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE));
        assertThat(breaker(resilience).getState())
                .as("yarı açıkta düşen deneme devreyi yeniden açar")
                .isEqualTo(CircuitBreaker.State.OPEN);

        Thread.sleep(250);
        downstream.always(() -> "ok");
        assertThat(adapter.exchangeForBody(GET, STRING)).isEqualTo("ok");
        assertThat(breaker(resilience).getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    /** 4xx karşı servisin kararıdır, servis ayaktadır: devreye düşüş sayılmaz. */
    @Test
    void clientErrorsDoNotOpenTheCircuit() {
        ServiceClientResilience resilience =
                new ServiceClientResilience(NO_RETRY, OpenTelemetry.noop(), ReservationCircuitBreakers.noop());
        ResilientExchangeAdapter adapter = resilient(resilience);
        downstream.always(rejected(404));

        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> adapter.exchangeForBody(GET, STRING)).isInstanceOf(ApiCallException.class);
        }

        assertThat(breaker(resilience).getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    /** Karşı servisin 5xx'i düşüştür: servis ayakta ama iş yapamıyor. */
    @Test
    void serverErrorsOpenTheCircuit() {
        ServiceClientResilience resilience =
                new ServiceClientResilience(NO_RETRY, OpenTelemetry.noop(), ReservationCircuitBreakers.noop());
        ResilientExchangeAdapter adapter = resilient(resilience);
        downstream.always(rejected(500));

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> adapter.exchangeForBody(GET, STRING)).isInstanceOf(ApiCallException.class);
        }

        assertThat(breaker(resilience).getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    /** Dört çağrı biçimi de aynı korumadan geçer; her biçim kendi devresiyle (ikişer düşüş bir devreyi açardı). */
    @Test
    void theOtherExchangeShapesGoThroughTheSameGuard() {
        downstream.next(ResilientExchangeAdapterTest::unreachable, () -> "ok");
        resilient(FAST).exchange(POST);
        assertThat(downstream.calls()).isEqualTo(2);

        downstream.next(ResilientExchangeAdapterTest::unreachable, () -> "ok");
        assertThat(resilient(FAST).exchangeForEntity(GET, STRING).getBody()).isEqualTo("ok");

        downstream.next(ResilientExchangeAdapterTest::unreachable, () -> "ok");
        assertThat(resilient(FAST)
                        .exchangeForBodilessEntity(POST)
                        .getStatusCode()
                        .value())
                .isEqualTo(200);

        downstream.next(ResilientExchangeAdapterTest::unreachable, () -> "ok");
        assertThat(resilient(FAST).exchangeForHeaders(GET)).isNotNull();
        assertThat(downstream.calls()).isEqualTo(8);
    }

    private ResilientExchangeAdapter resilient(ServiceClientResilienceProperties properties) {
        return resilient(properties, downstream);
    }

    private static ResilientExchangeAdapter resilient(ServiceClientResilienceProperties properties, Scripted service) {
        return (ResilientExchangeAdapter)
                new ServiceClientResilience(properties, OpenTelemetry.noop(), ReservationCircuitBreakers.noop())
                        .decorate(service, "inventory");
    }

    private ResilientExchangeAdapter resilient(ServiceClientResilience resilience) {
        return (ResilientExchangeAdapter) resilience.decorate(downstream, "inventory");
    }

    private static CircuitBreaker breaker(ServiceClientResilience resilience) {
        return resilience.circuitBreakers().circuitBreaker("inventory");
    }

    private static String unreachable() {
        throw new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, new ConnectException("refused"));
    }

    private static Supplier<String> rejected(int status) {
        return () -> {
            throw new ApiCallException(
                    PlatformErrorCodes.DOWNSTREAM_REJECTED, new RemoteError("inventory", status, null, null));
        };
    }

    /** Çevrilmiş adaptörün yerine: her çağrıda sıradaki yazılı sonucu üretir; sıra bitince son sonuç tekrarlanır. */
    static final class Scripted implements HttpExchangeAdapter {

        private final Deque<Supplier<String>> script = new ArrayDeque<>();
        private final AtomicInteger calls = new AtomicInteger();
        private @Nullable Supplier<String> last;

        @SafeVarargs
        final Scripted next(Supplier<String>... outcomes) {
            script.clear();
            for (Supplier<String> outcome : outcomes) {
                script.add(outcome);
            }
            return this;
        }

        Scripted always(Supplier<String> outcome) {
            script.clear();
            last = outcome;
            return this;
        }

        int calls() {
            return calls.get();
        }

        private String answer() {
            calls.incrementAndGet();
            Supplier<String> outcome = script.poll();
            if (outcome != null) {
                last = outcome;
            }
            if (last == null) {
                throw new IllegalStateException("senaryo yazılmadı");
            }
            return last.get();
        }

        @Override
        public boolean supportsRequestAttributes() {
            return true;
        }

        @Override
        public void exchange(HttpRequestValues values) {
            answer();
        }

        @Override
        public HttpHeaders exchangeForHeaders(HttpRequestValues values) {
            answer();
            return new HttpHeaders();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> @Nullable T exchangeForBody(HttpRequestValues values, ParameterizedTypeReference<T> bodyType) {
            return (T) answer();
        }

        @Override
        public ResponseEntity<Void> exchangeForBodilessEntity(HttpRequestValues values) {
            answer();
            return ResponseEntity.ok().build();
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> ResponseEntity<T> exchangeForEntity(
                HttpRequestValues values, ParameterizedTypeReference<T> bodyType) {
            return ResponseEntity.ok((T) answer());
        }
    }
}
