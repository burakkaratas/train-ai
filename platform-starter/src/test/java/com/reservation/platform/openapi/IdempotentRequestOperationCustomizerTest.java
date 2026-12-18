package com.reservation.platform.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.idempotency.IdempotencyKey;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.web.method.HandlerMethod;

class IdempotentRequestOperationCustomizerTest {

    private final IdempotentRequestOperationCustomizer customizer = new IdempotentRequestOperationCustomizer();

    @SuppressWarnings("unused") // Metotlar yansıma ile okunur.
    static class SampleController {

        void pay(IdempotencyKey key) {}

        void read() {}
    }

    @Test
    void anIdempotentOperationRequiresTheHeader() {
        Operation operation = customize("pay", new Operation());

        Parameter header = operation.getParameters().getFirst();
        assertThat(header.getName()).isEqualTo("Idempotency-Key");
        assertThat(header.getIn()).isEqualTo("header");
        assertThat(header.getRequired()).isTrue();
        assertThat(description(operation, "422"))
                .isEqualTo("Idempotency-Key başka gövdeli bir istekle kullanılmış (`PLT-BUS-0004`)");
        assertThat(description(operation, "409")).startsWith("Aynı Idempotency-Key ile ilk istek sürüyor");
        assertThat(Objects.requireNonNull(operation.getResponses().get("409")).getContent())
                .isNotNull();
    }

    @Test
    void existingResponsesKeepTheirDescription() {
        ApiResponses responses = new ApiResponses()
                .addApiResponse("409", new ApiResponse().description("Rezervasyon ödenemez"))
                .addApiResponse("422", new ApiResponse().description("Ödeme reddedildi"));

        Operation operation = customize("pay", new Operation().responses(responses));

        assertThat(description(operation, "409"))
                .isEqualTo("Rezervasyon ödenemez; ya da " + IdempotentRequestOperationCustomizer.IN_PROGRESS);
        assertThat(description(operation, "422"))
                .isEqualTo("Ödeme reddedildi; ya da " + IdempotentRequestOperationCustomizer.REUSED);
    }

    @Test
    void anotherOperationIsUntouched() {
        Operation operation = customize("read", new Operation());

        assertThat(operation.getParameters()).isNull();
        assertThat(operation.getResponses()).isNull();
    }

    private static String description(Operation operation, String status) {
        return Objects.requireNonNull(operation.getResponses().get(status)).getDescription();
    }

    private Operation customize(String method, Operation operation) {
        try {
            var handler = new HandlerMethod(
                    new SampleController(),
                    method.equals("pay")
                            ? SampleController.class.getDeclaredMethod(method, IdempotencyKey.class)
                            : SampleController.class.getDeclaredMethod(method));
            return customizer.customize(operation, handler);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
