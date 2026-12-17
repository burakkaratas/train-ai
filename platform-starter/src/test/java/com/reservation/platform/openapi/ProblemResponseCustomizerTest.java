package com.reservation.platform.openapi;

import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.junit.jupiter.api.Test;
import org.springframework.web.method.HandlerMethod;

class ProblemResponseCustomizerTest {

    private final ProblemResponseCustomizer customizer = new ProblemResponseCustomizer();

    @Test
    void contentCopiedFromTheSuccessResponseBecomesProblemDetail() {
        var operation = operation(
                "201", content("#/components/schemas/EventResponse"),
                "404", content("#/components/schemas/EventResponse"));

        customizer.customize(operation, handler());

        assertThat(contentOf(operation, "201")).isEqualTo(content("#/components/schemas/EventResponse"));
        assertThat(contentOf(operation, "404")).isEqualTo(ProblemSchema.content());
    }

    /** 401 ve 403 gibi gövdesi yazılmamış hata yanıtları da ProblemDetail gösterir. */
    @Test
    void errorWithoutContentBecomesProblemDetail() {
        var operation = new Operation()
                .responses(new ApiResponses()
                        .addApiResponse("200", new ApiResponse().content(content("#/components/schemas/EventResponse")))
                        .addApiResponse("401", new ApiResponse().description("Token yok")));

        customizer.customize(operation, handler());

        assertThat(contentOf(operation, "401")).isEqualTo(ProblemSchema.content());
    }

    @Test
    void errorContentWrittenOnPurposeStays() {
        var operation = operation(
                "200", content("#/components/schemas/EventResponse"),
                "409", content("#/components/schemas/SomethingElse"));

        customizer.customize(operation, handler());

        assertThat(contentOf(operation, "409")).isEqualTo(content("#/components/schemas/SomethingElse"));
    }

    private static Content contentOf(Operation operation, String code) {
        return requireNonNull(requireNonNull(operation.getResponses().get(code)).getContent());
    }

    private static Operation operation(String code1, Content content1, String code2, Content content2) {
        return new Operation()
                .responses(new ApiResponses()
                        .addApiResponse(code1, new ApiResponse().content(content1))
                        .addApiResponse(code2, new ApiResponse().content(content2)));
    }

    private static Content content(String ref) {
        return new Content().addMediaType("application/json", new MediaType().schema(new Schema<>().$ref(ref)));
    }

    private static HandlerMethod handler() {
        try {
            return new HandlerMethod(new Object(), Object.class.getMethod("toString"));
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }
}
