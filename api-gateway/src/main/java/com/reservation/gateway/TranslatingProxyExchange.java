package com.reservation.gateway;

import com.reservation.platform.client.TranslatingExchangeAdapter;
import java.net.URI;
import java.util.Optional;
import org.springframework.cloud.gateway.server.mvc.handler.ProxyExchange;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Gateway'in proxy'sinin hataları çıktıkları yerde açık tipe çevrilir (ADR-0053). Arkadaki servise ulaşılamadı ya da
 * zamanında yanıt vermedi: 502 {@code PLT-API-0001}, servislerin kendi çağrılarıyla aynı kural
 * ({@link TranslatingExchangeAdapter#translate}). Hata işleyicisi Spring'in istemci tiplerini tanımaz.
 *
 * <p>Servisin hata yanıtı (4xx, 5xx) çeviri değildir, olduğu gibi iletilir. Yanıt gövdesi istemciye akarken kopan
 * bağlantı da çevrilemez: başlıklar gitmiştir.
 */
final class TranslatingProxyExchange implements ProxyExchange {

    private final ProxyExchange delegate;

    TranslatingProxyExchange(ProxyExchange delegate) {
        this.delegate = delegate;
    }

    @Override
    public ServerResponse exchange(Request request) {
        try {
            return delegate.exchange(request);
        } catch (RuntimeException failure) {
            throw TranslatingExchangeAdapter.translate(service(request), failure);
        }
    }

    /** Servisin adı yerine rotanın hedef host'u; adres yalnızca loga gider, yanıta değil. */
    private static String service(Request request) {
        return Optional.ofNullable(request.getUri()).map(URI::getHost).orElse("unknown");
    }
}
