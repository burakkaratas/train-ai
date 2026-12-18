package com.reservation.platform.idempotency.web;

import com.reservation.platform.idempotency.IdempotencyKey;
import java.util.List;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Tekrarlanabilir istekler (ADR-0047), beş projeye birden: controller metodu bir {@link IdempotencyKey} parametresi
 * alırsa {@code Idempotency-Key} başlığı ona çevrilir; başlık zorunludur. Belgeye başlık, 409 ve 422 kendiliğinden girer
 * (openapi paketi).
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(WebMvcConfigurer.class)
public final class ReservationIdempotencyWebAutoConfiguration implements WebMvcConfigurer {

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new IdempotencyKeyArgumentResolver());
    }
}
