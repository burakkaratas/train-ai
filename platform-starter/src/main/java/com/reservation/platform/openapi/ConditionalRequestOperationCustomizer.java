package com.reservation.platform.openapi;

import com.reservation.platform.concurrency.ExpectedVersion;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.Arrays;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springframework.http.HttpHeaders;
import org.springframework.web.method.HandlerMethod;

/**
 * Koşullu istek alan her işlemin belgesi (ADR-0028). Controller metodunda {@link ExpectedVersion} parametresi varsa:
 *
 * <ul>
 *   <li>{@code If-Match} başlık parametresi (isteğe bağlı) eklenir;
 *   <li>412 yanıtı eklenir ({@code PLT-BUS-0002});
 *   <li>409'un açıklamasına eşzamanlı değişiklik ({@code PLT-BUS-0003}) eklenir, 409 yoksa yazılır.
 * </ul>
 *
 * <p>Parametrenin kendisi belgeye girmez ({@link ReservationOpenApiAutoConfiguration}): istemci onu doğrudan göndermez.
 */
final class ConditionalRequestOperationCustomizer implements GlobalOperationCustomizer {

    static final String CONCURRENT =
            "aynı anda başka bir istek değiştiriyor, biraz sonra yeniden deneyin (`PLT-BUS-0003`)";

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        boolean conditional = Arrays.stream(handlerMethod.getMethodParameters())
                .anyMatch(parameter -> ExpectedVersion.class.equals(parameter.getParameterType()));
        if (!conditional) {
            return operation;
        }
        operation.addParametersItem(new HeaderParameter()
                .name(HttpHeaders.IF_MATCH)
                .required(false)
                .description("Kaynağın okunduğu sürüm: GET yanıtındaki ETag, ör. `\"3\"`. Gönderilirse ve kaynak bu"
                        + " arada değiştiyse istek uygulanmaz (412). Gönderilmezse istek güncel sürüme uygulanır.")
                .schema(new StringSchema().example("\"3\"")));

        ApiResponses responses = operation.getResponses() == null ? new ApiResponses() : operation.getResponses();
        responses.putIfAbsent(
                "412",
                new ApiResponse()
                        .content(ProblemSchema.content())
                        .description("If-Match güncel sürümle uyuşmuyor: kaynak okunduktan sonra değişti"
                                + " (`PLT-BUS-0002`). Güncel hâli alınıp yeniden denenir."));
        ApiResponse conflict = responses.get("409");
        if (conflict == null) {
            responses.addApiResponse(
                    "409", new ApiResponse().content(ProblemSchema.content()).description("Kaynağı " + CONCURRENT));
        } else {
            conflict.setDescription(conflict.getDescription() + "; ya da kaynağı " + CONCURRENT);
        }
        operation.setResponses(responses);
        return operation;
    }
}
