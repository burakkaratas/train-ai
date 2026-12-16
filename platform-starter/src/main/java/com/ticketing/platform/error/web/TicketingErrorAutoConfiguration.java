package com.ticketing.platform.error.web;

import com.ticketing.platform.error.catalog.ClasspathErrorCatalog;
import com.ticketing.platform.error.catalog.ErrorCatalog;
import com.ticketing.platform.i18n.I18nProperties;
import com.ticketing.platform.i18n.TicketingI18nAutoConfiguration;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.LocaleResolver;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hata modeli (ADR-0016), beş projeye birden. Servis kodunda hata yanıtı yazılmaz; servis yalnızca
 * {@code com.ticketing.platform.error} tiplerinden birini fırlatır ve kodun mesajını kendi
 * {@code errors/messages.properties} dosyasına yazar.
 *
 * <p>Spring Boot'un {@code spring.mvc.problemdetails.enabled} ayarına gerek yoktur: o ayar Boot'un kendi
 * {@code ResponseEntityExceptionHandler}'ını açar, burada zaten bizimki var.
 */
@AutoConfiguration(after = {JacksonAutoConfiguration.class, TicketingI18nAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public final class TicketingErrorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ErrorCatalog ticketingErrorCatalog(I18nProperties i18n) {
        return new ClasspathErrorCatalog(i18n.defaultLocale());
    }

    @Bean
    ProblemFactory ticketingProblemFactory(ErrorCatalog catalog, ObjectProvider<Tracer> tracer) {
        return new ProblemFactory(catalog, tracer);
    }

    @Bean
    TicketingExceptionHandler ticketingExceptionHandler(ProblemFactory problems, LocaleResolver localeResolver) {
        return new TicketingExceptionHandler(problems, localeResolver);
    }

    /**
     * Eşzamanlı değişiklik: 409 (ADR-0028). Yalnızca {@code spring-tx} olan serviste: ad ile koşul, sınıf yüklenmeden
     * değerlendirilir.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springframework.dao.ConcurrencyFailureException")
    static class ConcurrencyErrorConfiguration {

        @Bean
        ConcurrencyExceptionHandler ticketingConcurrencyExceptionHandler(TicketingExceptionHandler handler) {
            return new ConcurrencyExceptionHandler(handler);
        }
    }

    @Bean
    ProblemAuthenticationEntryPoint ticketingAuthenticationEntryPoint(
            ProblemFactory problems, JsonMapper json, LocaleResolver localeResolver) {
        return new ProblemAuthenticationEntryPoint(problems, new ProblemResponseWriter(json), localeResolver);
    }

    @Bean
    ProblemAccessDeniedHandler ticketingAccessDeniedHandler(
            ProblemFactory problems, JsonMapper json, LocaleResolver localeResolver) {
        return new ProblemAccessDeniedHandler(problems, new ProblemResponseWriter(json), localeResolver);
    }
}
