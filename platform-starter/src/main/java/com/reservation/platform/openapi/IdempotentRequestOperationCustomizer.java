package com.reservation.platform.openapi;

import com.reservation.platform.idempotency.IdempotencyKey;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.Arrays;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springframework.web.method.HandlerMethod;

/**
 * Tekrarlanabilir her işlemin belgesi (ADR-0047). Controller metodunda {@link IdempotencyKey} parametresi varsa:
 *
 * <ul>
 *   <li>{@code Idempotency-Key} başlık parametresi (zorunlu) eklenir;
 *   <li>422'nin açıklamasına anahtarın başka istekle kullanılması ({@code PLT-BUS-0004}), 409'unkine ilk isteğin sürmesi
 *       ({@code PLT-BUS-0005}) eklenir; yanıt yoksa yazılır.
 * </ul>
 *
 * <p>Parametrenin kendisi belgeye girmez ({@link ReservationOpenApiAutoConfiguration}).
 */
final class IdempotentRequestOperationCustomizer implements GlobalOperationCustomizer {

    static final String REUSED = "Idempotency-Key başka gövdeli bir istekle kullanılmış (`PLT-BUS-0004`)";
    static final String IN_PROGRESS = "aynı Idempotency-Key ile ilk istek sürüyor, biraz sonra aynı anahtarla"
            + " yeniden deneyin (`PLT-BUS-0005`)";

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        boolean idempotent = Arrays.stream(handlerMethod.getMethodParameters())
                .anyMatch(parameter -> IdempotencyKey.class.equals(parameter.getParameterType()));
        if (!idempotent) {
            return operation;
        }
        operation.addParametersItem(new HeaderParameter()
                .name(IdempotencyKey.HEADER)
                .required(true)
                .description("İsteğin anahtarı: istemci her yeni istek için yeni bir değer üretir (UUID) ve yeniden"
                        + " denerken aynısını gönderir. Aynı anahtarla gelen istek işi yeniden yapmaz, ilk isteğin"
                        + " sonucunu alır. 1-255 görünür ASCII karakter; 24 saat hatırlanır.")
                .schema(new StringSchema().example("5f0c9a2e-8f3b-4c4e-9a51-0b6f3d2a7c11")));

        ApiResponses responses = operation.getResponses() == null ? new ApiResponses() : operation.getResponses();
        append(responses, "422", REUSED);
        append(responses, "409", IN_PROGRESS);
        operation.setResponses(responses);
        return operation;
    }

    private static void append(ApiResponses responses, String status, String description) {
        ApiResponse existing = responses.get(status);
        if (existing == null) {
            responses.addApiResponse(
                    status,
                    new ApiResponse()
                            .content(ProblemSchema.content())
                            .description(Character.toUpperCase(description.charAt(0)) + description.substring(1)));
        } else {
            existing.setDescription(existing.getDescription() + "; ya da " + description);
        }
    }
}
