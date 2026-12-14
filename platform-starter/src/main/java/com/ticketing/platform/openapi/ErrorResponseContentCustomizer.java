package com.ticketing.platform.openapi;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springframework.web.method.HandlerMethod;

/**
 * Hata yanıtlarına yanlış gövde yazılmasını önler (ADR-0015).
 *
 * <p>{@code @ApiResponse(responseCode = "404", description = "...")} yazıldığında springdoc, gövde belirtilmediği için
 * metodun dönüş tipini (ör. {@code EventResponse}) 404'ün gövdesi olarak da yazar. Bu yanlıştır: hata yanıtı bir
 * etkinlik döndürmez. Üretilen istemci 404 gövdesini {@code EventResponse} olarak okumaya çalışır.
 *
 * <p>Kural: bir 4xx/5xx yanıtının gövdesi başarılı yanıtınkiyle birebir aynıysa, springdoc onu kopyalamıştır ve
 * silinir. Hata gövdesinin ortak şeması (RFC 9457 ProblemDetail) hata modeliyle birlikte gelir (step-01.17,
 * ADR-0016); o zamana kadar belge hata gövdesi hakkında bir şey söylemez, yanlış bir şey de söylemez.
 */
final class ErrorResponseContentCustomizer implements GlobalOperationCustomizer {

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        if (operation.getResponses() == null) {
            return operation;
        }
        Content success = successContent(operation);
        if (success == null) {
            return operation;
        }
        operation.getResponses().forEach((code, response) -> {
            if (isError(code) && success.equals(response.getContent())) {
                response.setContent(null);
            }
        });
        return operation;
    }

    private static @Nullable Content successContent(Operation operation) {
        return operation.getResponses().entrySet().stream()
                .filter(entry -> entry.getKey().startsWith("2"))
                .map(entry -> entry.getValue())
                .map(ApiResponse::getContent)
                .filter(content -> content != null)
                .findFirst()
                .orElse(null);
    }

    private static boolean isError(String code) {
        return code.startsWith("4") || code.startsWith("5");
    }
}
