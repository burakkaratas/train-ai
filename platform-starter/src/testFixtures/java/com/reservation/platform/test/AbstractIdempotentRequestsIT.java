package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.idempotency.IdempotencyKey;
import com.reservation.platform.idempotency.IdempotentRequests;
import com.reservation.platform.idempotency.IdempotentRequests.Outcome;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Tekrarlanabilir istekler (ADR-0047), servisin kendi veritabanında. Veritabanı olan her serviste tek satırlık bir alt
 * sınıfla çalışır:
 *
 * <pre>{@code
 * class IdempotentRequestsIT extends AbstractIdempotentRequestsIT {}
 * }</pre>
 *
 * <p>Tablo ({@code idempotent_request}) platformun migration'ıyla servisin şemasında açılır; uygulama rolü ona yazabilir.
 */
@SpringBootTest
public abstract class AbstractIdempotentRequestsIT {

    @Autowired
    protected IdempotentRequests requests;

    @Autowired
    protected JdbcTemplate jdbc;

    /** Testin isteği ve sonucu. */
    public record Request(String name, int amount) {}

    /** Testin sonucu. */
    public record Result(UUID id) {}

    private final String scope = "test:" + UUID.randomUUID();
    private final AtomicInteger runs = new AtomicInteger();

    private Result work() {
        runs.incrementAndGet();
        return new Result(UUID.randomUUID());
    }

    private Outcome<Result> run(String key, Request request) {
        return requests.run(scope, new IdempotencyKey(key), request, Result.class, this::work);
    }

    @Test
    void theSameKeyRepeatsTheFirstResult() {
        Outcome<Result> first = run("k1", new Request("a", 1));
        Outcome<Result> second = run("k1", new Request("a", 1));

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(second.value()).isEqualTo(first.value());
        assertThat(runs).hasValue(1);
    }

    @Test
    void anotherKeyOrScopeIsAnotherRequest() {
        Outcome<Result> first = run("k1", new Request("a", 1));
        Outcome<Result> other = run("k2", new Request("a", 1));
        Outcome<Result> elsewhere =
                requests.run(scope + ":other", new IdempotencyKey("k1"), new Request("a", 1), Result.class, this::work);

        assertThat(other.value()).isNotEqualTo(first.value());
        assertThat(elsewhere.value()).isNotEqualTo(first.value());
        assertThat(runs).hasValue(3);
    }

    @Test
    void theSameKeyWithAnotherBodyIsRejected() {
        run("k1", new Request("a", 1));

        assertThatThrownBy(() -> run("k1", new Request("a", 2)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(PlatformErrorCodes.IDEMPOTENCY_KEY_REUSED));
        assertThat(runs).hasValue(1);
    }

    /** Hata saklanmaz: aynı anahtarla yeniden denemek işi yeniden çalıştırır. */
    @Test
    void aFailedRequestCanBeRetried() {
        assertThatThrownBy(
                        () -> requests.run(scope, new IdempotencyKey("k1"), new Request("a", 1), Result.class, () -> {
                            runs.incrementAndGet();
                            throw new IllegalStateException("geçici");
                        }))
                .isInstanceOf(IllegalStateException.class);

        Outcome<Result> retry = run("k1", new Request("a", 1));

        assertThat(retry.replayed()).isFalse();
        assertThat(runs).hasValue(2);
    }

    @Test
    void anExpiredKeyIsForgotten() {
        Outcome<Result> first = run("k1", new Request("a", 1));
        jdbc.update("update idempotent_request set created_at = now() - interval '25 hours' where scope = ?", scope);

        Outcome<Result> later = run("k1", new Request("b", 2));

        assertThat(later.replayed()).isFalse();
        assertThat(later.value()).isNotEqualTo(first.value());
    }

    /** İlk istek sürerken gelen ikincisi işi yeniden yapmaz: 409, sonra aynı anahtarla yeniden dener. */
    @Test
    void aConcurrentRequestWithTheSameKeyIsAConflict() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Outcome<Result>> first = CompletableFuture.supplyAsync(
                () -> requests.run(scope, new IdempotencyKey("k1"), new Request("a", 1), Result.class, () -> {
                    started.countDown();
                    await(release);
                    return work();
                }));
        assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> run("k1", new Request("a", 1)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.code()).isEqualTo(PlatformErrorCodes.IDEMPOTENT_REQUEST_IN_PROGRESS));

        release.countDown();
        Outcome<Result> done = first.get(10, TimeUnit.SECONDS);
        assertThat(run("k1", new Request("a", 1)).value()).isEqualTo(done.value());
        assertThat(runs).hasValue(1);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
