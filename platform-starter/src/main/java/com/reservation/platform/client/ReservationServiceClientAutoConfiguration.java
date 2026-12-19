package com.reservation.platform.client;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatusCode;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.support.OAuth2RestClientHttpServiceGroupConfigurer;
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Servisler arası çağrı (ADR-0041). Bir servis {@code @ImportHttpServices} ile bir HTTP Interface grubu tanımlar; bu
 * yapılandırma her gruba iki şey ekler:
 *
 * <ul>
 *   <li><b>Token:</b> {@code @ClientRegistrationId(ServiceClients.REGISTRATION_ID)} taşıyan istemci servisin kendi
 *       token'ıyla çağırır (client credentials). Token süresi dolana kadar saklanır, her çağrıda alınmaz.
 *   <li><b>Hata çevirisi:</b> karşı servisin 4xx ve 5xx yanıtı {@code ApiCallException} (502, {@code PLT-API-0002}) olur;
 *       kodu {@code RemoteError}'da korunur.
 * </ul>
 *
 * <p>Token yöneticisi isteğe bağlı değil ({@link AuthorizedClientServiceOAuth2AuthorizedClientManager}): çağrı bir HTTP
 * isteğinin içinden de, zamanlanmış bir işten ya da (step-08) bir Kafka dinleyicisinden de gelebilir. Servisin token'ı
 * kullanıcıya bağlı değil; aynı token bütün çağrılarda paylaşılır.
 */
@AutoConfiguration(after = OAuth2ClientAutoConfiguration.class)
@ConditionalOnClass(OAuth2RestClientHttpServiceGroupConfigurer.class)
public final class ReservationServiceClientAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({ClientRegistrationRepository.class, OAuth2AuthorizedClientService.class})
    OAuth2AuthorizedClientManager reservationServiceAuthorizedClientManager(
            ClientRegistrationRepository registrations, OAuth2AuthorizedClientService authorizedClients) {
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
                .clientCredentials()
                .build());
        return manager;
    }

    @Bean
    @ConditionalOnBean(OAuth2AuthorizedClientManager.class)
    OAuth2RestClientHttpServiceGroupConfigurer reservationServiceTokenConfigurer(
            OAuth2AuthorizedClientManager manager) {
        return OAuth2RestClientHttpServiceGroupConfigurer.from(manager);
    }

    @Bean
    RestClientHttpServiceGroupConfigurer reservationRemoteProblemConfigurer(JsonMapper json) {
        return groups -> groups.forEachClient((group, client) ->
                client.defaultStatusHandler(HttpStatusCode::isError, new RemoteProblemHandler(group.name(), json)));
    }

    /**
     * Ulaşılamama ve okunamayan yanıt da çağrının çıktığı yerde {@code ApiCallException} olur (ADR-0053): HTTP
     * Interface'in adaptörü sarılır. Hata işleyicisi Spring'in istemci tiplerini tanımaz.
     */
    @Bean
    RestClientHttpServiceGroupConfigurer reservationClientFailureConfigurer() {
        return groups -> groups.forEachProxyFactory((group, factory) ->
                factory.exchangeAdapterDecorator(adapter -> new TranslatingExchangeAdapter(adapter, group.name())));
    }
}
