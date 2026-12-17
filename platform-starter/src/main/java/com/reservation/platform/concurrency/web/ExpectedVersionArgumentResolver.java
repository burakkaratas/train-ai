package com.reservation.platform.concurrency.web;

import com.reservation.platform.concurrency.ExpectedVersion;
import org.jspecify.annotations.Nullable;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Controller metodundaki {@link ExpectedVersion} parametresini {@code If-Match} başlığından doldurur. Başlık birden çok
 * kez gelebilir (RFC 9110, 5.3): değerler virgülle birleştirilir, tek liste gibi okunur.
 */
final class ExpectedVersionArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return ExpectedVersion.class.equals(parameter.getParameterType());
    }

    @Override
    public ExpectedVersion resolveArgument(
            MethodParameter parameter,
            @Nullable ModelAndViewContainer mavContainer,
            NativeWebRequest webRequest,
            @Nullable WebDataBinderFactory binderFactory) {
        String[] values = webRequest.getHeaderValues(HttpHeaders.IF_MATCH);
        return ExpectedVersion.fromIfMatch(values == null ? null : String.join(", ", values));
    }
}
