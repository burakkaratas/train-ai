package com.reservation.platform.openapi;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springframework.web.method.HandlerMethod;

/**
 * Her hata yanıtının gövdesi {@code application/problem+json} ve {@link ProblemSchema} (ADR-0016).
 *
 * <p>{@code @ApiResponse(responseCode = "404", description = "...")} yazıldığında springdoc, gövde belirtilmediği için
 * metodun dönüş tipini (ör. {@code EventResponse}) 404'ün gövdesi olarak da yazar (ADR-0015'te bulundu). Bu yanlıştır:
 * hata yanıtı bir etkinlik döndürmez. Kural: bir 4xx/5xx yanıtının gövdesi yoksa ya da başarılı yanıtınkiyle birebir
 * aynıysa (springdoc kopyalamıştır), gövde ProblemDetail olur. Bilerek başka bir gövde yazılmışsa dokunulmaz.
 */
final class ProblemResponseCustomizer implements GlobalOperationCustomizer {

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        if (operation.getResponses() == null) {
            return operation;
        }
        Content success = successContent(operation);
        operation.getResponses().forEach((code, response) -> {
            Content content = response.getContent();
            if (isError(code) && (content == null || content.equals(success))) {
                response.setContent(ProblemSchema.content());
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
