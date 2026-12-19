package com.reservation.platform.client;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import com.reservation.platform.error.ReservationException;
import java.io.IOException;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.service.invoker.HttpExchangeAdapter;
import org.springframework.web.service.invoker.HttpExchangeAdapterDecorator;
import org.springframework.web.service.invoker.HttpRequestValues;

/**
 * Servisler arası çağrının hatalarını çağrının çıktığı yerde açık tipe çevirir (ADR-0053). Her HTTP Interface grubunun
 * adaptörünü sarar ({@link ReservationServiceClientAutoConfiguration}). Servis kodu ve hata işleyicisi Spring'in
 * istemci tiplerini görmez, yalnızca {@link ApiCallException}'ı görür.
 *
 * <ul>
 *   <li><b>Ulaşılamadı</b> ({@code PLT-API-0001}): bağlantı reddi; bağlanma, başlık ya da gövde okuma süresinin
 *       dolması; kopan bağlantı. Spring bunların bir kısmını {@link ResourceAccessException} (tanımı gereği G/Ç
 *       hatası) olarak atar. Gövde okunurken dolan süreyi ise zincirinde {@link IOException} olan, gövdeyi çözemeyen bir
 *       {@link RestClientException} olarak atar (step-05.10'un ölçümü).
 *   <li><b>Yanıt okunamadı</b> ({@code PLT-API-0003}): yanıt geldi ama çözülemedi (bozuk JSON, beklenmeyen içerik
 *       türü). Zincirde {@link IOException} yok.
 *   <li><b>Hata yanıtı</b> ({@code PLT-API-0002}): normalde {@link RemoteProblemHandler} çevirir. Bir hata durumu
 *       ona uğramadan gelirse burada yalnızca durum taşınır.
 * </ul>
 *
 * <p>Bizim tiplerimiz ({@link ReservationException}) ve istemciyle ilgisi olmayan hatalar olduğu gibi geçer.
 */
public final class TranslatingExchangeAdapter extends HttpExchangeAdapterDecorator {

    private final String service;

    TranslatingExchangeAdapter(HttpExchangeAdapter delegate, String service) {
        super(delegate);
        this.service = service;
    }

    /**
     * Bir istemci hatasının açık tipi. Gateway'in proxy'si de bunu kullanır: gateway HTTP Interface değil ama aynı
     * hataları alır.
     *
     * @param service çağrılan servisin adı (HTTP Interface grubu ya da gateway'in rotası)
     * @param failure istemcinin attığı hata
     * @return {@link ApiCallException} ya da çevrilecek bir şey yoksa {@code failure}'ın kendisi
     */
    public static RuntimeException translate(String service, RuntimeException failure) {
        return switch (failure) {
            case ReservationException ours -> ours;
            case RestClientResponseException response ->
                new ApiCallException(
                        PlatformErrorCodes.DOWNSTREAM_REJECTED,
                        new RemoteError(service, response.getStatusCode().value(), null, null));
            case ResourceAccessException io -> new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, io);
            case RestClientException client
            when inputOutput(client) != null -> new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, client);
            case RestClientException client ->
                new ApiCallException(PlatformErrorCodes.DOWNSTREAM_RESPONSE_INVALID, client);
            default -> failure;
        };
    }

    @Override
    public void exchange(HttpRequestValues values) {
        try {
            super.exchange(values);
        } catch (RuntimeException failure) {
            throw translate(service, failure);
        }
    }

    @Override
    public HttpHeaders exchangeForHeaders(HttpRequestValues values) {
        return translated(() -> super.exchangeForHeaders(values));
    }

    @Override
    public <T> @Nullable T exchangeForBody(HttpRequestValues values, ParameterizedTypeReference<T> bodyType) {
        return translatedOrNull(() -> super.exchangeForBody(values, bodyType));
    }

    @Override
    public ResponseEntity<Void> exchangeForBodilessEntity(HttpRequestValues values) {
        return translated(() -> super.exchangeForBodilessEntity(values));
    }

    @Override
    public <T> ResponseEntity<T> exchangeForEntity(HttpRequestValues values, ParameterizedTypeReference<T> bodyType) {
        return translated(() -> super.exchangeForEntity(values, bodyType));
    }

    private <T> @Nullable T translatedOrNull(Supplier<@Nullable T> exchange) {
        try {
            return exchange.get();
        } catch (RuntimeException failure) {
            throw translate(service, failure);
        }
    }

    private <T> T translated(Supplier<T> exchange) {
        try {
            return exchange.get();
        } catch (RuntimeException failure) {
            throw translate(service, failure);
        }
    }

    private static @Nullable IOException inputOutput(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof IOException io) {
                return io;
            }
        }
        return null;
    }
}
