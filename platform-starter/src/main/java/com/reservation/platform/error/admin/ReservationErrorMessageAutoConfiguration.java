package com.reservation.platform.error.admin;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.reservation.platform.error.catalog.CachingErrorMessageStore;
import com.reservation.platform.error.catalog.ClasspathErrorCatalog;
import com.reservation.platform.error.catalog.DatabaseErrorCatalog;
import com.reservation.platform.error.catalog.ErrorCatalog;
import com.reservation.platform.error.catalog.ErrorMessageSnapshot;
import com.reservation.platform.error.catalog.ErrorMessageStore;
import com.reservation.platform.error.catalog.JdbcErrorMessageStore;
import com.reservation.platform.error.catalog.RedisErrorMessageListener;
import com.reservation.platform.error.catalog.RedisErrorMessageSnapshot;
import com.reservation.platform.error.web.ReservationErrorAutoConfiguration;
import com.reservation.platform.i18n.I18nProperties;
import com.reservation.platform.i18n.ReservationI18nAutoConfiguration;
import com.reservation.platform.metrics.CacheMetrics;
import com.reservation.platform.redis.RedisNamespace;
import com.reservation.platform.redis.RetryingSubscriptionStarter;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Hata kataloğunun veritabanı katmanı ve yönetici API'si (ADR-0026), yalnızca veritabanı olan serviste
 * ({@code reservation.persistence.schema}). Gateway'de katalog yalnızca dosyadır.
 *
 * <p>{@link ReservationErrorAutoConfiguration}'dan önce çalışır: buradaki {@link ErrorCatalog} oradaki dosya kataloğunun
 * yerini alır ({@code @ConditionalOnMissingBean}).
 *
 * <p>Tablo servis belleğinde önbelleklidir ({@link CachingErrorMessageStore}, ADR-0027). Önbellek isabet ve kaçırmayı sayar
 * ({@code recordStats}) ve {@link CacheMetrics} ile metrik olarak dışa açılır (ADR-0062: {@code reservation.cache.requests}, {@code reservation.cache.size}). Serviste Redis varsa ({@code reservation.redis},
 * ADR-0029) kopya servis kopyaları arasında paylaşılır ve değişiklik pub/sub ile duyurulur (ADR-0030).
 */
@AutoConfiguration(
        after = {JdbcClientAutoConfiguration.class, ReservationI18nAutoConfiguration.class},
        afterName = {
            "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
            "com.reservation.platform.redis.ReservationRedisAutoConfiguration"
        },
        before = ReservationErrorAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({JdbcClient.class, Caffeine.class})
@ConditionalOnProperty("reservation.persistence.schema")
@EnableConfigurationProperties(ErrorMessageCacheProperties.class)
public final class ReservationErrorMessageAutoConfiguration {

    /**
     * Tek depo bean'i: tablo ({@link JdbcErrorMessageStore}) onun içindedir; katalog da yönetici API'si de önbellekten
     * geçer. Kopyayı Redis'teki paylaşılan kopyadan yükler, Redis yoksa tablodan.
     */
    @Bean
    CachingErrorMessageStore reservationErrorMessageStore(
            JdbcClient jdbc, ErrorMessageCacheProperties properties, ObjectProvider<ErrorMessageSnapshot> shared) {
        JdbcErrorMessageStore table = new JdbcErrorMessageStore(jdbc);
        return new CachingErrorMessageStore(
                table, shared.getIfAvailable(() -> ErrorMessageSnapshot.of(table)), properties.refresh());
    }

    /** Önbelleğin isabet, kaçırma ve boyutu metrik olarak (ADR-0062); OpenTelemetry kapalıysa ({@code management.opentelemetry.enabled=false}) yok. */
    @Bean(destroyMethod = "close")
    @ConditionalOnBean(OpenTelemetry.class)
    CacheMetrics reservationErrorMessageCacheMetrics(OpenTelemetry openTelemetry, CachingErrorMessageStore store) {
        return CacheMetrics.observe(openTelemetry, "error-messages", store.cache());
    }

    /** Tek katalog bean'i: dosya kataloğu onun içindedir, ayrı bir {@link ErrorCatalog} bean'i olsaydı ikisi çakışırdı. */
    @Bean
    DatabaseErrorCatalog reservationErrorCatalog(ErrorMessageStore store, I18nProperties i18n) {
        return new DatabaseErrorCatalog(new ClasspathErrorCatalog(i18n.defaultLocale()), store, i18n.defaultLocale());
    }

    @Bean
    ErrorMessageAdministration reservationErrorMessageAdministration(
            ErrorMessageStore store, DatabaseErrorCatalog catalog, I18nProperties i18n) {
        return new ErrorMessageAdministration(store, catalog.files(), i18n);
    }

    @Bean
    ErrorMessageController reservationErrorMessageController(ErrorMessageAdministration administration) {
        return new ErrorMessageController(administration);
    }

    /**
     * Redis'li serviste (ADR-0030): paylaşılan kopya (L2) ve değişiklik duyurusunun dinleyicisi. Spring Data Redis'i
     * yalnızca {@code reservation.redis} uygulayan servis getirir; sınıf yoksa bu iç sınıf hiç yüklenmez.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(StringRedisTemplate.class)
    @ConditionalOnBean({StringRedisTemplate.class, RedisNamespace.class})
    static class SharedCopy {

        @Bean
        ErrorMessageSnapshot reservationErrorMessageSnapshot(
                JdbcClient jdbc,
                StringRedisTemplate redis,
                RedisNamespace namespace,
                ErrorMessageCacheProperties properties) {
            return new RedisErrorMessageSnapshot(
                    new JdbcErrorMessageStore(jdbc), redis, namespace, properties.sharedTtl());
        }

        /**
         * Kendi bağlantısı vardır: abone olan bağlantı başka komut çalıştıramaz. Başlatan {@link
         * #reservationErrorMessageSubscription}: Redis kapalıyken açılış kırılmaz, ilk abonelik arka planda yeniden denenir
         * (ADR-0033). Kurulduktan sonra kopan aboneliği container kendisi yeniden kurar. Spring Boot'un {@code redisMessageListenerContainer}'ı ayrıdır:
         * {@code @RedisListener} metotları içindir ve spring-messaging ister.
         */
        @Bean
        RedisMessageListenerContainer reservationErrorMessageListenerContainer(
                RedisConnectionFactory connections, RedisNamespace namespace, CachingErrorMessageStore store) {
            RedisMessageListenerContainer container = new RedisMessageListenerContainer();
            container.setConnectionFactory(connections);
            container.addMessageListener(
                    new RedisErrorMessageListener(store),
                    new ChannelTopic(RedisErrorMessageSnapshot.channel(namespace)));
            return container;
        }

        /** Container'ı başlatır; Redis'e ulaşılamazsa 5 saniyede bir yeniden dener (ADR-0033). */
        @Bean
        RetryingSubscriptionStarter reservationErrorMessageSubscription(
                RedisMessageListenerContainer reservationErrorMessageListenerContainer) {
            return new RetryingSubscriptionStarter(
                    reservationErrorMessageListenerContainer, Duration.ofSeconds(5), "error-messages");
        }
    }
}
