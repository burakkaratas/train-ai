package com.reservation.platform.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.RemoteError;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import tools.jackson.databind.json.JsonMapper;

class RemoteProblemHandlerTest {

    private final RemoteProblemHandler handler =
            new RemoteProblemHandler("inventory", JsonMapper.builder().build());

    private final MockClientHttpRequest request =
            new MockClientHttpRequest(HttpMethod.POST, URI.create("http://inventory/api/v1/x"));

    @Test
    void theProblemDetailGivesTheCodeAndTheDetail() {
        var response = response(
                HttpStatus.CONFLICT, "{\"status\":409,\"errorCode\":\"INV-BUS-0011\",\"detail\":\"Slot tutulmuş\"}");

        assertThatThrownBy(() -> handler.handle(request, response))
                .isInstanceOfSatisfying(ApiCallException.class, failed -> {
                    assertThat(failed.code()).isEqualTo("PLT-API-0002");
                    assertThat(failed.remote())
                            .isEqualTo(new RemoteError("inventory", 409, "INV-BUS-0011", "Slot tutulmuş"));
                    assertThat(failed).hasMessage("PLT-API-0002 inventory answered 409 INV-BUS-0011: Slot tutulmuş");
                });
    }

    /** Proxy'nin ya da gateway'in HTML sayfası: yalnızca durum. */
    @Test
    void aBodyThatIsNotAProblemKeepsOnlyTheStatus() {
        for (String body : new String[] {"", "<html>Bad Gateway</html>", "[1,2]", "{\"errorCode\":7}"}) {
            assertThatThrownBy(() -> handler.handle(request, response(HttpStatus.BAD_GATEWAY, body)))
                    .isInstanceOfSatisfying(ApiCallException.class, failed -> {
                        assertThat(failed.remote()).isEqualTo(new RemoteError("inventory", 502, null, null));
                        assertThat(failed).hasMessage("PLT-API-0002 inventory answered 502");
                    });
        }
    }

    /** Karşı servisin açıklaması loga sınırlı girer. */
    @Test
    void aLongDetailIsCut() {
        String detail = "x".repeat(600);

        assertThatThrownBy(() -> handler.handle(
                        request, response(HttpStatus.INTERNAL_SERVER_ERROR, "{\"detail\":\"" + detail + "\"}")))
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed)
                                .hasMessage("PLT-API-0002 inventory answered 500: " + "x".repeat(500)));
    }

    private static MockClientHttpResponse response(HttpStatus status, String body) {
        return new MockClientHttpResponse(body.getBytes(StandardCharsets.UTF_8), status);
    }
}
