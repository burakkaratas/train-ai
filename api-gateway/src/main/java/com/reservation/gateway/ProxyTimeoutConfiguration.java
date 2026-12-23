package com.reservation.gateway;

import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.cloud.gateway.server.mvc.config.GatewayMvcProperties;
import org.springframework.cloud.gateway.server.mvc.handler.ProxyExchange;
import org.springframework.cloud.gateway.server.mvc.handler.RestClientProxyExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * Gateway'in servise ilettiği isteğin okuma süresi (ADR-0049).
 *
 * <p>Platformun varsayılanı (bağlantı 1, okuma 2 saniye, ADR-0041) servisten servise tek bir çağrı içindir ve
 * {@code spring.http.clients.*} ile bütün HTTP istemcilerine uygulanır; gateway'in proxy'si de bu ayarı alır. Ama
 * gateway'in arkasında bir zincir vardı: rezervasyonun ödemesi booking'den payment'a, sonra inventory'ye giderdi (her biri
 * 2 saniyeye kadar, reddedilen satışta iade de). Gateway zincirden önce keserse istemci 502 alıyor, işlem ise arkada
 * tamamlanıyordu; smoke testi bunu ilk açılışta gösterdi. Zincir step-09'dan beri saga'da (202 + sorgu), süre yine de
 * yavaş sorgulara pay bırakır.
 *
 * <p>Süre yalnızca proxy'nin istemcisinde değişir: Spring Cloud Gateway'in kendi {@link ProxyExchange}'i yalnızca başka
 * bir tane yoksa kurulur. Gateway'in servis istemcileri (HTTP Interface) platformun 2 saniyesinde kalır
 * ({@code ServiceCallIT}). Rota başına süre gateway'de değil, önündeki Envoy'un HTTPRoute'unda; her rotanın circuit
 * breaker'ı {@link ProxyCircuitBreakers}'ta (ADR-0077).
 */
@Configuration(proxyBeanMethods = false)
class ProxyTimeoutConfiguration {

    @Bean
    ProxyExchange proxyExchange(
            RestClient.Builder builder,
            HttpClientSettings settings,
            ObjectProvider<ClientHttpRequestFactoryBuilder<?>> factoryBuilder,
            GatewayMvcProperties properties,
            @Value("${reservation.gateway.proxy.read-timeout}") Duration readTimeout) {
        var factory = factoryBuilder
                .getIfAvailable(ClientHttpRequestFactoryBuilder::detect)
                .build(settings.withReadTimeout(readTimeout));
        // ADR-0053: ulaşılamama ve okunamayan yanıt proxy'nin kendisinde ApiCallException olur.
        return new TranslatingProxyExchange(
                new RestClientProxyExchange(builder.requestFactory(factory).build(), properties));
    }
}
