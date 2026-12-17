package com.ticketing.platform.error.admin;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.ticketing.platform.error.catalog.CachingErrorMessageStore;
import com.ticketing.platform.error.catalog.ClasspathErrorCatalog;
import com.ticketing.platform.error.catalog.DatabaseErrorCatalog;
import com.ticketing.platform.error.catalog.ErrorCatalog;
import com.ticketing.platform.error.catalog.ErrorMessageSnapshot;
import com.ticketing.platform.error.catalog.ErrorMessageStore;
import com.ticketing.platform.error.catalog.JdbcErrorMessageStore;
import com.ticketing.platform.error.catalog.RedisErrorMessageListener;
import com.ticketing.platform.error.catalog.RedisErrorMessageSnapshot;
import com.ticketing.platform.error.web.TicketingErrorAutoConfiguration;
import com.ticketing.platform.i18n.I18nProperties;
import com.ticketing.platform.i18n.TicketingI18nAutoConfiguration;
import com.ticketing.platform.redis.RedisNamespace;
import com.ticketing.platform.redis.RetryingSubscriptionStarter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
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
 * ({@code ticketing.persistence.schema}). Gateway'de katalog yalnızca dosyadır.
 *
 * <p>{@link TicketingErrorAutoConfiguration}'dan önce çalışır: buradaki {@link ErrorCatalog} oradaki dosya kataloğunun
 * yerini alır ({@code @ConditionalOnMissingBean}).
 *
 * <p>Tablo servis belleğinde önbelleklidir ({@link CachingErrorMessageStore}, ADR-0027). Ölçümleri Actuator'da:
 * {@code /actuator/metrics/cache.gets?tag=cache:error-messages}. Serviste Redis varsa ({@code ticketing.redis},
 * ADR-0029) kopya servis kopyaları arasında paylaşılır ve değişiklik pub/sub ile duyurulur (ADR-0030).
 */
@AutoConfiguration(
        after = {JdbcClientAutoConfiguration.class, TicketingI18nAutoConfiguration.class},
        afterName = {
            "org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration",
            "com.ticketing.platform.redis.TicketingRedisAutoConfiguration"
        },
        before = TicketingErrorAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({JdbcClient.class, Caffeine.class})
@ConditionalOnProperty("ticketing.persistence.schema")
@EnableConfigurationProperties(ErrorMessageCacheProperties.class)
public final class TicketingErrorMessageAutoConfiguration {

    /**
     * Tek depo bean'i: tablo ({@link JdbcErrorMessageStore}) onun içindedir; katalog da yönetici API'si de önbellekten
     * geçer. Kopyayı Redis'teki paylaşılan kopyadan yükler, Redis yoksa tablodan.
     */
    @Bean
    CachingErrorMessageStore ticketingErrorMessageStore(
            JdbcClient jdbc,
            ErrorMessageCacheProperties properties,
            ObjectProvider<ErrorMessageSnapshot> shared,
            ObjectProvider<MeterRegistry> registry) {
        JdbcErrorMessageStore table = new JdbcErrorMessageStore(jdbc);
        CachingErrorMessageStore store = new CachingErrorMessageStore(
                table, shared.getIfAvailable(() -> ErrorMessageSnapshot.of(table)), properties.refresh());
        registry.ifAvailable(
                meters -> CaffeineCacheMetrics.monitor(meters, store.cache(), CachingErrorMessageStore.CACHE_NAME));
        return store;
    }

    /** Tek katalog bean'i: dosya kataloğu onun içindedir, ayrı bir {@link ErrorCatalog} bean'i olsaydı ikisi çakışırdı. */
    @Bean
    DatabaseErrorCatalog ticketingErrorCatalog(ErrorMessageStore store, I18nProperties i18n) {
        return new DatabaseErrorCatalog(new ClasspathErrorCatalog(i18n.defaultLocale()), store, i18n.defaultLocale());
    }

    @Bean
    ErrorMessageAdministration ticketingErrorMessageAdministration(
            ErrorMessageStore store, DatabaseErrorCatalog catalog, I18nProperties i18n) {
        return new ErrorMessageAdministration(store, catalog.files(), i18n);
    }

    @Bean
    ErrorMessageController ticketingErrorMessageController(ErrorMessageAdministration administration) {
        return new ErrorMessageController(administration);
    }

    /**
     * Redis'li serviste (ADR-0030): paylaşılan kopya (L2) ve değişiklik duyurusunun dinleyicisi. Spring Data Redis'i
     * yalnızca {@code ticketing.redis} uygulayan servis getirir; sınıf yoksa bu iç sınıf hiç yüklenmez.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(StringRedisTemplate.class)
    @ConditionalOnBean({StringRedisTemplate.class, RedisNamespace.class})
    static class SharedCopy {

        @Bean
        ErrorMessageSnapshot ticketingErrorMessageSnapshot(
                JdbcClient jdbc,
                StringRedisTemplate redis,
                RedisNamespace namespace,
                ErrorMessageCacheProperties properties) {
            return new RedisErrorMessageSnapshot(
                    new JdbcErrorMessageStore(jdbc), redis, namespace, properties.sharedTtl());
        }

        /**
         * Kendi bağlantısı vardır: abone olan bağlantı başka komut çalıştıramaz. Başlatan {@link
         * #ticketingErrorMessageSubscription}: Redis kapalıyken açılış kırılmaz, ilk abonelik arka planda yeniden denenir
         * (ADR-0033). Kurulduktan sonra kopan aboneliği container kendisi yeniden kurar. Spring Boot'un {@code redisMessageListenerContainer}'ı ayrıdır:
         * {@code @RedisListener} metotları içindir ve spring-messaging ister.
         */
        @Bean
        RedisMessageListenerContainer ticketingErrorMessageListenerContainer(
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
        RetryingSubscriptionStarter ticketingErrorMessageSubscription(
                RedisMessageListenerContainer ticketingErrorMessageListenerContainer) {
            return new RetryingSubscriptionStarter(
                    ticketingErrorMessageListenerContainer, Duration.ofSeconds(5), "error-messages");
        }
    }
}
