package com.reservation.platform.idempotency.web;

import com.reservation.platform.idempotency.IdempotencyKey;
import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Controller metodundaki {@link IdempotencyKey} parametresini {@code Idempotency-Key} başlığından doldurur. Başlık tek
 * bir değerdir: birden çok kez gelirse anahtar belirsizdir, istek reddedilir (400).
 */
final class IdempotencyKeyArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return IdempotencyKey.class.equals(parameter.getParameterType());
    }

    @Override
    public IdempotencyKey resolveArgument(
            MethodParameter parameter,
            @Nullable ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest,
            @Nullable WebDataBinderFactory binderFactory) {
        String[] values = webRequest.getHeaderValues(IdempotencyKey.HEADER);
        return IdempotencyKey.fromHeader(values == null || values.length != 1 ? null : values[0]);
    }
}
