package com.ticketing.platform.error.admin;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.ticketing.platform.error.catalog.CachingErrorMessageStore;
import com.ticketing.platform.error.catalog.ClasspathErrorCatalog;
import com.ticketing.platform.error.catalog.DatabaseErrorCatalog;
import com.ticketing.platform.error.catalog.ErrorCatalog;
import com.ticketing.platform.error.catalog.ErrorMessageStore;
import com.ticketing.platform.error.catalog.JdbcErrorMessageStore;
import com.ticketing.platform.error.web.TicketingErrorAutoConfiguration;
import com.ticketing.platform.i18n.I18nProperties;
import com.ticketing.platform.i18n.TicketingI18nAutoConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Hata kataloğunun veritabanı katmanı ve yönetici API'si (ADR-0026), yalnızca veritabanı olan serviste
 * ({@code ticketing.persistence.schema}). Gateway'de katalog yalnızca dosyadır.
 *
 * <p>{@link TicketingErrorAutoConfiguration}'dan önce çalışır: buradaki {@link ErrorCatalog} oradaki dosya kataloğunun
 * yerini alır ({@code @ConditionalOnMissingBean}).
 *
 * <p>Tablo servis belleğinde önbelleklidir ({@link CachingErrorMessageStore}, ADR-0027). Ölçümleri Actuator'da:
 * {@code /actuator/metrics/cache.gets?tag=cache:error-messages}.
 */
@AutoConfiguration(
        after = {JdbcClientAutoConfiguration.class, TicketingI18nAutoConfiguration.class},
        before = TicketingErrorAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({JdbcClient.class, Caffeine.class})
@ConditionalOnProperty("ticketing.persistence.schema")
@EnableConfigurationProperties(ErrorMessageCacheProperties.class)
public final class TicketingErrorMessageAutoConfiguration {

    /** Tek depo bean'i: tablo ({@link JdbcErrorMessageStore}) onun içindedir; katalog da yönetici API'si de önbellekten geçer. */
    @Bean
    CachingErrorMessageStore ticketingErrorMessageStore(
            JdbcClient jdbc, ErrorMessageCacheProperties properties, ObjectProvider<MeterRegistry> registry) {
        CachingErrorMessageStore store =
                new CachingErrorMessageStore(new JdbcErrorMessageStore(jdbc), properties.refresh());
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
}
