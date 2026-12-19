package com.reservation.platform.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.service.invoker.HttpExchangeAdapter;
import org.springframework.web.service.invoker.HttpRequestValues;

/**
 * İstemci hatalarının açık tipe çevrilmesi (ADR-0053). Ayrım zincirdeki {@link java.io.IOException} ile: varsa karşı
 * taraf ulaşılamadı, yoksa yanıt okunamadı. Gerçek ağ ve gerçek gövdeyle {@code AbstractServiceCallIT}.
 */
class TranslatingExchangeAdapterTest {

    private static final HttpRequestValues GET = HttpRequestValues.builder()
            .setHttpMethod(HttpMethod.GET)
            .setUriTemplate("/holds")
            .build();

    @Test
    void aRefusedConnectionIsUnreachable() {
        ResourceAccessException refused = new ResourceAccessException("I/O error", new ConnectException("refused"));

        assertThat(TranslatingExchangeAdapter.translate("inventory", refused))
                .isInstanceOfSatisfying(ApiCallException.class, failed -> {
                    assertThat(failed.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE);
                    assertThat(failed.remote()).isNull();
                    assertThat(failed).hasCause(refused);
                });
    }

    /** {@link ResourceAccessException} tanımı gereği G/Ç hatasıdır; altındaki neden aranmaz. */
    @Test
    void anAccessFailureIsUnreachableWithoutLookingAtItsCause() {
        assertThat(code(TranslatingExchangeAdapter.translate("inventory", new ResourceAccessException("I/O error"))))
                .isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE);
    }

    /** Gövde okunurken dolan süre: Spring onu {@link ResourceAccessException} olarak atmaz (step-05.10'un ölçümü). */
    @Test
    void aBodyThatTimesOutIsUnreachable() {
        RestClientException stalled = new RestClientException(
                "Error while extracting response", new UncheckedIOException(new SocketTimeoutException("read")));

        assertThat(code(TranslatingExchangeAdapter.translate("inventory", stalled)))
                .isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE);
    }

    @Test
    void aResponseThatCannotBeReadIsInvalid() {
        RestClientException garbled =
                new RestClientException("Error while extracting response", new IllegalStateException("not JSON"));

        assertThat(code(TranslatingExchangeAdapter.translate("inventory", garbled)))
                .isEqualTo(PlatformErrorCodes.DOWNSTREAM_RESPONSE_INVALID);
    }

    /** Hata durumunu normalde {@link RemoteProblemHandler} çevirir; ona uğramayan durum yalnızca kodunu taşır. */
    @Test
    void anErrorStatusKeepsOnlyTheStatus() {
        HttpServerErrorException unavailable = new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(TranslatingExchangeAdapter.translate("inventory", unavailable))
                .isInstanceOfSatisfying(ApiCallException.class, failed -> {
                    assertThat(failed.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_REJECTED);
                    assertThat(failed.remote()).isEqualTo(new RemoteError("inventory", 503, null, null));
                });
    }

    @Test
    void ourOwnTypesAndUnrelatedFailuresPassThrough() {
        BusinessException ours = new BusinessException(Reason.CONFLICT, PlatformErrorCodes.CONCURRENT_MODIFICATION);
        IllegalStateException unrelated = new IllegalStateException("bug");

        assertThat(TranslatingExchangeAdapter.translate("inventory", ours)).isSameAs(ours);
        assertThat(TranslatingExchangeAdapter.translate("inventory", unrelated)).isSameAs(unrelated);
    }

    /** Her çağrı biçimi çevrilir; HTTP Interface'in metodunun dönüş tipi hangisini seçeceğini belirler. */
    @Test
    void everyKindOfExchangeIsTranslated() {
        TranslatingExchangeAdapter adapter = new TranslatingExchangeAdapter(
                new Failing(new ResourceAccessException("I/O error", new ConnectException("refused"))), "inventory");
        ParameterizedTypeReference<String> text = new ParameterizedTypeReference<>() {};

        assertUnreachable(() -> adapter.exchange(GET));
        assertUnreachable(() -> adapter.exchangeForHeaders(GET));
        assertUnreachable(() -> adapter.exchangeForBody(GET, text));
        assertUnreachable(() -> adapter.exchangeForBodilessEntity(GET));
        assertUnreachable(() -> adapter.exchangeForEntity(GET, text));
    }

    private static void assertUnreachable(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE));
    }

    private static String code(RuntimeException translated) {
        assertThat(translated).isInstanceOf(ApiCallException.class);
        return ((ApiCallException) translated).code();
    }

    /** Her çağrıda aynı hatayı atan adaptör: istemcinin yerine. */
    private record Failing(RuntimeException failure) implements HttpExchangeAdapter {

        @Override
        public boolean supportsRequestAttributes() {
            return true;
        }

        @Override
        public void exchange(HttpRequestValues values) {
            throw failure;
        }

        @Override
        public HttpHeaders exchangeForHeaders(HttpRequestValues values) {
            throw failure;
        }

        @Override
        public <T> @Nullable T exchangeForBody(HttpRequestValues values, ParameterizedTypeReference<T> bodyType) {
            throw failure;
        }

        @Override
        public ResponseEntity<Void> exchangeForBodilessEntity(HttpRequestValues values) {
            throw failure;
        }

        @Override
        public <T> ResponseEntity<T> exchangeForEntity(
                HttpRequestValues values, ParameterizedTypeReference<T> bodyType) {
            throw failure;
        }
    }
}
