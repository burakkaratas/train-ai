package com.reservation.platform.error.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.reservation.platform.error.catalog.CachingErrorMessageStore;
import com.reservation.platform.error.catalog.DatabaseErrorCatalog;
import com.reservation.platform.error.catalog.ErrorCatalog;
import com.reservation.platform.error.catalog.ErrorMessageSnapshot;
import com.reservation.platform.error.catalog.RedisErrorMessageSnapshot;
import com.reservation.platform.i18n.ReservationI18nAutoConfiguration;
import com.reservation.platform.redis.RedisNamespace;
import com.reservation.platform.redis.RetryingSubscriptionStarter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Hata kataloğunun veritabanı katmanı (ADR-0026, ADR-0027, ADR-0030) yalnızca şeması olan serviste. Veritabanı
 * kapalı: bean'ler kurulur, katalog dosyadaki mesajı verir. Gerçek tabloyla {@code JdbcErrorMessageStoreIT}, gerçek
 * Redis'le servislerin {@code SharedErrorMessageCopyIT}'si.
 */
class ReservationErrorMessageAutoConfigurationTest {

    private final WebApplicationContextRunner context = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ReservationI18nAutoConfiguration.class, ReservationErrorMessageAutoConfiguration.class))
            .withBean(JdbcClient.class, ReservationErrorMessageAutoConfigurationTest::databaseDown);

    @Test
    void withASchemaTheCatalogReadsTheTableThroughTheCache() {
        context.withPropertyValues("reservation.persistence.schema=inventory").run(started -> {
            assertThat(started).hasSingleBean(CachingErrorMessageStore.class);
            assertThat(started).hasSingleBean(ErrorMessageController.class);
            assertThat(started).getBean(ErrorCatalog.class).isInstanceOf(DatabaseErrorCatalog.class);
            assertThat(started).doesNotHaveBean(RedisMessageListenerContainer.class);
            // Tablo okunamıyor: hata yanıtı yine dosyadaki mesajla yazılır.
            assertThat(started.getBean(ErrorCatalog.class).message("PLT-SEC-0002", List.of(), Locale.ENGLISH))
                    .isEqualTo("You are not allowed to perform this operation.");
        });
    }

    /** Gateway'de şema yok: katalog yalnızca dosyadır, yönetici API'si de yoktur. */
    @Test
    void withoutASchemaThereIsNoDatabaseLayer() {
        context.run(started -> assertThat(started)
                .doesNotHaveBean(CachingErrorMessageStore.class)
                .doesNotHaveBean(ErrorMessageController.class));
    }

    /** Actuator'lı serviste önbelleğin ölçümleri: {@code cache.gets{cache="error-messages"}}. */
    @Test
    void theCacheIsMeasured() {
        context.withPropertyValues("reservation.persistence.schema=inventory")
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
                .run(started -> assertThat(started.getBean(MeterRegistry.class)
                                .find("cache.gets")
                                .tag("cache", CachingErrorMessageStore.CACHE_NAME)
                                .meters())
                        .isNotEmpty());
    }

    /**
     * Redis'li serviste kopya paylaşılır ve değişiklik duyurusu dinlenir. Redis kapalı: açılış kırılmaz, abonelik
     * arka planda yeniden denenir (ADR-0033).
     */
    @Test
    void withRedisTheCopyIsSharedAndChangesAreHeard() {
        context.withPropertyValues("reservation.persistence.schema=inventory")
                .withBean(RedisNamespace.class, () -> new RedisNamespace("inventory"))
                .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class))
                .withBean(RedisConnectionFactory.class, ReservationErrorMessageAutoConfigurationTest::redisDown)
                .run(started -> {
                    assertThat(started).hasNotFailed();
                    assertThat(started)
                            .getBean(ErrorMessageSnapshot.class)
                            .isInstanceOf(RedisErrorMessageSnapshot.class);
                    assertThat(started).hasSingleBean(RedisMessageListenerContainer.class);
                    assertThat(started.getBean(RetryingSubscriptionStarter.class)
                                    .isRunning())
                            .isTrue();
                    assertThat(started.getBean(RetryingSubscriptionStarter.class)
                                    .isSubscribed())
                            .isFalse();
                });
    }

    private static JdbcClient databaseDown() {
        DataSource dataSource = mock(DataSource.class);
        try {
            when(dataSource.getConnection()).thenThrow(new SQLException("Connection refused", "08001"));
        } catch (SQLException impossible) {
            throw new IllegalStateException(impossible);
        }
        return JdbcClient.create(dataSource);
    }

    private static RedisConnectionFactory redisDown() {
        RedisConnectionFactory connections = mock(RedisConnectionFactory.class);
        when(connections.getConnection()).thenThrow(new RedisConnectionFailureException("Connection refused"));
        return connections;
    }
}
