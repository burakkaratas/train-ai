package com.ticketing.platform.error.admin;

import com.ticketing.platform.error.catalog.ClasspathErrorCatalog;
import com.ticketing.platform.error.catalog.DatabaseErrorCatalog;
import com.ticketing.platform.error.catalog.ErrorCatalog;
import com.ticketing.platform.error.catalog.ErrorMessageStore;
import com.ticketing.platform.error.catalog.JdbcErrorMessageStore;
import com.ticketing.platform.error.web.TicketingErrorAutoConfiguration;
import com.ticketing.platform.i18n.I18nProperties;
import com.ticketing.platform.i18n.TicketingI18nAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Hata kataloğunun veritabanı katmanı ve yönetici API'si (ADR-0026), yalnızca veritabanı olan serviste
 * ({@code ticketing.persistence.schema}). Gateway'de katalog yalnızca dosyadır.
 *
 * <p>{@link TicketingErrorAutoConfiguration}'dan önce çalışır: buradaki {@link ErrorCatalog} oradaki dosya kataloğunun
 * yerini alır ({@code @ConditionalOnMissingBean}).
 */
@AutoConfiguration(
        after = {JdbcClientAutoConfiguration.class, TicketingI18nAutoConfiguration.class},
        before = TicketingErrorAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(JdbcClient.class)
@ConditionalOnProperty("ticketing.persistence.schema")
public final class TicketingErrorMessageAutoConfiguration {

    @Bean
    ErrorMessageStore ticketingErrorMessageStore(JdbcClient jdbc) {
        return new JdbcErrorMessageStore(jdbc);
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
