package com.ticketing.platform.openapi;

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

class ErrorResponseContentCustomizerTest {

    private final ErrorResponseContentCustomizer customizer = new ErrorResponseContentCustomizer();

    @Test
    void contentCopiedFromTheSuccessResponseIsRemoved() {
        var operation = operation(
                "201", content("#/components/schemas/EventResponse"),
                "404", content("#/components/schemas/EventResponse"));

        customizer.customize(operation, handler());

        assertThat(requireNonNull(operation.getResponses().get("201")).getContent())
                .isNotNull();
        assertThat(requireNonNull(operation.getResponses().get("404")).getContent())
                .isNull();
    }

    @Test
    void errorContentWrittenOnPurposeStays() {
        var operation = operation(
                "200", content("#/components/schemas/EventResponse"),
                "409", content("#/components/schemas/ProblemDetail"));

        customizer.customize(operation, handler());

        assertThat(requireNonNull(operation.getResponses().get("409")).getContent())
                .isNotNull();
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
