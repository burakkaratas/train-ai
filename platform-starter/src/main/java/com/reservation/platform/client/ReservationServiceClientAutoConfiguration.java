package com.reservation.platform.client;

import com.reservation.platform.resilience.ReservationCircuitBreakers;
import com.reservation.platform.resilience.ReservationResilienceAutoConfiguration;
import io.opentelemetry.api.OpenTelemetry;
import java.net.http.HttpClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.JdkClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.autoconfigure.ClientHttpRequestFactoryBuilderCustomizer;
import org.springframework.boot.http.client.autoconfigure.service.HttpServiceClientProperties;
import org.springframework.boot.http.client.autoconfigure.service.HttpServiceClientPropertiesAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ResourceLoader;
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
 *   <li><b>Dayanıklılık</b> (ADR-0069): ulaşılamama ve 503 yeniden denenir, grup başına bir devre kesici açıkken çağrı
 *       denenmeden 503 {@code PLT-API-0004} olur ({@link ServiceClientResilience}, {@code reservation.client.*}).
 * </ul>
 *
 * <p>Token yöneticisi isteğe bağlı değil ({@link AuthorizedClientServiceOAuth2AuthorizedClientManager}): çağrı bir HTTP
 * isteğinin içinden de, zamanlanmış bir işten ya da (step-08) bir Kafka dinleyicisinden de gelebilir. Servisin token'ı
 * kullanıcıya bağlı değil; aynı token bütün çağrılarda paylaşılır.
 */
@AutoConfiguration(
        after = {
            OAuth2ClientAutoConfiguration.class,
            HttpServiceClientPropertiesAutoConfiguration.class,
            OpenTelemetrySdkAutoConfiguration.class,
            ReservationResilienceAutoConfiguration.class
        })
@ConditionalOnClass(OAuth2RestClientHttpServiceGroupConfigurer.class)
@EnableConfigurationProperties(ServiceClientResilienceProperties.class)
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
     * Yeniden deneme politikası ve devre kesiciler (ADR-0069); devreler ortak kayıttan ({@link ReservationCircuitBreakers},
     * ADR-0070). OpenTelemetry yoksa sayaçlar noop.
     */
    @Bean
    @ConditionalOnMissingBean
    ServiceClientResilience reservationServiceClientResilience(
            ServiceClientResilienceProperties properties,
            ObjectProvider<OpenTelemetry> openTelemetry,
            ReservationCircuitBreakers breakers) {
        return new ServiceClientResilience(properties, openTelemetry.getIfAvailable(OpenTelemetry::noop), breakers);
    }

    /**
     * Servisler arası HTTP/1.1 (ADR-0069): JDK {@code HttpClient} varsayılanı HTTP/2'dir ve düz HTTP'de her yeni bağlantının
     * ilk isteğini {@code Upgrade: h2c} ile gönderir; servisler Tomcat'te yalnızca HTTP/1.1 konuşur, yükseltme hiç
     * gerçekleşmez ve yükseltme denemesi bazı sunucularda ilk yanıtın düşüp isteğin istemci tarafından yinelenmesine yol
     * açar (dayanıklılık IT'sinde WireMock ile görüldü). Zaman aşımları Boot'un {@code spring.http.clients.*} ayarlarından
     * gelmeye devam eder.
     */
    @Bean
    ClientHttpRequestFactoryBuilderCustomizer<JdkClientHttpRequestFactoryBuilder> reservationHttp11Customizer() {
        return builder -> builder.withHttpClientCustomizer(client -> client.version(HttpClient.Version.HTTP_1_1));
    }

    /**
     * Grubun kendi bağlantı ayarı customizer'lardan sonra yeniden uygulanır ({@link GroupRequestFactoryConfigurer}):
     * gateway'de Spring Cloud Gateway'in customizer'ı onu genel ayarla eziyordu (ADR-0041, ADR-0077).
     */
    @Bean
    @ConditionalOnBean(HttpServiceClientProperties.class)
    RestClientHttpServiceGroupConfigurer reservationGroupRequestFactoryConfigurer(
            HttpServiceClientProperties properties,
            ObjectProvider<SslBundles> sslBundles,
            ObjectProvider<HttpClientSettings> settings,
            ObjectProvider<ClientHttpRequestFactoryBuilder<?>> factoryBuilder,
            ResourceLoader resourceLoader) {
        return new GroupRequestFactoryConfigurer(
                properties,
                sslBundles.getIfAvailable(),
                settings.getIfAvailable(),
                factoryBuilder.getIfAvailable(
                        () -> ClientHttpRequestFactoryBuilder.detect(resourceLoader.getClassLoader())));
    }

    /**
     * Ulaşılamama ve okunamayan yanıt da çağrının çıktığı yerde {@code ApiCallException} olur (ADR-0053): HTTP
     * Interface'in adaptörü sarılır. Hata işleyicisi Spring'in istemci tiplerini tanımaz. Çevirinin üstüne yeniden
     * deneme ve devre kesici gelir (ADR-0069): onlar yalnızca açık tipleri görür.
     */
    @Bean
    RestClientHttpServiceGroupConfigurer reservationClientFailureConfigurer(ServiceClientResilience resilience) {
        return groups -> groups.forEachProxyFactory((group, factory) -> factory.exchangeAdapterDecorator(
                adapter -> resilience.decorate(new TranslatingExchangeAdapter(adapter, group.name()), group.name())));
    }
}
