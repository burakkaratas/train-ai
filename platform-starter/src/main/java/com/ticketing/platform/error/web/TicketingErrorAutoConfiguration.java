package com.ticketing.platform.error.web;

import com.ticketing.platform.error.catalog.ClasspathErrorCatalog;
import com.ticketing.platform.error.catalog.ErrorCatalog;
import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hata modeli (ADR-0016), beş projeye birden. Servis kodunda hata yanıtı yazılmaz; servis yalnızca
 * {@code com.ticketing.platform.error} tiplerinden birini fırlatır ve kodun mesajını kendi
 * {@code errors/messages.properties} dosyasına yazar.
 *
 * <p>Spring Boot'un {@code spring.mvc.problemdetails.enabled} ayarına gerek yoktur: o ayar Boot'un kendi
 * {@code ResponseEntityExceptionHandler}'ını açar, burada zaten bizimki var.
 */
@AutoConfiguration(after = JacksonAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public final class TicketingErrorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ErrorCatalog ticketingErrorCatalog() {
        return new ClasspathErrorCatalog();
    }

    @Bean
    ProblemFactory ticketingProblemFactory(ErrorCatalog catalog, ObjectProvider<Tracer> tracer) {
        return new ProblemFactory(catalog, tracer);
    }

    @Bean
    TicketingExceptionHandler ticketingExceptionHandler(ProblemFactory problems) {
        return new TicketingExceptionHandler(problems);
    }

    @Bean
    ProblemAuthenticationEntryPoint ticketingAuthenticationEntryPoint(ProblemFactory problems, JsonMapper json) {
        return new ProblemAuthenticationEntryPoint(problems, new ProblemResponseWriter(json));
    }

    @Bean
    ProblemAccessDeniedHandler ticketingAccessDeniedHandler(ProblemFactory problems, JsonMapper json) {
        return new ProblemAccessDeniedHandler(problems, new ProblemResponseWriter(json));
    }
}
