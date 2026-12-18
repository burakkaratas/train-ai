package com.reservation.platform.client;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Karşı servisin hata yanıtını {@link ApiCallException}'a çevirir; karşı servisin kodu {@link RemoteError}'da. Bütün servisler hatayı aynı biçimde döner
 * (ProblemDetail ve {@code errorCode}, ADR-0016); gövde öyle değilse (gateway'in, proxy'nin sayfası) yalnızca durum
 * taşınır.
 */
final class RemoteProblemHandler implements RestClient.ResponseSpec.ErrorHandler {

    /** Logda karşı servisin açıklaması bundan uzun olmasın. */
    private static final int MAX_DETAIL = 500;

    private final String service;
    private final JsonMapper json;

    RemoteProblemHandler(String service, JsonMapper json) {
        this.service = service;
        this.json = json;
    }

    @Override
    public void handle(HttpRequest request, ClientHttpResponse response) throws IOException {
        int status = response.getStatusCode().value();
        byte[] body = response.getBody().readAllBytes();
        JsonNode problem = parse(body);
        throw new ApiCallException(
                PlatformErrorCodes.DOWNSTREAM_REJECTED,
                new RemoteError(service, status, text(problem, "errorCode"), text(problem, "detail")));
    }

    private @Nullable JsonNode parse(byte[] body) {
        if (body.length == 0) {
            return null;
        }
        try {
            return json.readTree(body);
        } catch (JacksonException notJson) {
            return null;
        }
    }

    private static @Nullable String text(@Nullable JsonNode problem, String field) {
        if (problem == null || !problem.path(field).isString()) {
            return null;
        }
        String value = problem.path(field).asString();
        return value.length() > MAX_DETAIL ? value.substring(0, MAX_DETAIL) : value;
    }
}
