package com.reservation.platform.error.web;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import tools.jackson.databind.json.JsonMapper;

/**
 * Güvenlik zincirindeki yanıtlar için: orada Spring MVC yok, gövde elle yazılır.
 *
 * <p>Biçim MVC'nin yazdığıyla aynı olmalı. Spring MVC, ProblemDetail'i {@link ProblemDetailJacksonMixin} ile yazar:
 * {@code properties} haritası ayrı bir nesne olarak değil, üst düzey alanlar olarak çıkar ({@code "errorCode":...}).
 * Burada aynı mixin elle eklenir; {@code ProblemFormatIT} iki yolun aynı alanları ürettiğini denetler.
 */
final class ProblemResponseWriter {

    private final JsonMapper json;

    ProblemResponseWriter(JsonMapper json) {
        this.json = json.rebuild()
                .addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class)
                .build();
    }

    void write(HttpServletResponse response, ProblemDetail problem, Locale locale) throws IOException {
        response.setStatus(problem.getStatus());
        response.setHeader(HttpHeaders.CONTENT_LANGUAGE, locale.toLanguageTag());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        json.writeValue(response.getOutputStream(), problem);
    }
}
