package com.reservation.platform.concurrency.web;

import com.reservation.platform.concurrency.ExpectedVersion;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Koşullu istekler (ADR-0028), beş projeye birden: controller metodu bir {@link ExpectedVersion} parametresi alırsa
 * {@code If-Match} başlığı ona çevrilir. Belgeye başlık ve 412 yanıtı kendiliğinden girer (openapi paketi).
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(WebMvcConfigurer.class)
public final class ReservationConcurrencyAutoConfiguration implements WebMvcConfigurer {

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new ExpectedVersionArgumentResolver());
    }
}
