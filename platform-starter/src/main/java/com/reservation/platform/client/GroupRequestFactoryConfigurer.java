package com.reservation.platform.client;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.autoconfigure.HttpClientSettingsPropertyMapper;
import org.springframework.boot.http.client.autoconfigure.service.HttpServiceClientProperties;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.core.Ordered;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientHttpServiceGroupConfigurer;

/**
 * HTTP Interface grubunun kendi bağlantı ayarı ({@code spring.http.serviceclient.<grup>.read-timeout} ve diğerleri)
 * her zaman son sözü söyler (ADR-0041, ADR-0077).
 *
 * <p>Neden: Boot grubun istek fabrikasını grubun ayarıyla kurar (sıra {@code HIGHEST_PRECEDENCE + 10}), sonra bütün
 * {@code RestClientCustomizer}'ları uygular (sıra 0). Spring Cloud Gateway'in {@code gatewayRestClientCustomizer}'ı
 * bunlardan biridir ve her {@code RestClient}'a genel ayardan kurulan fabrikayı koyar: gateway'de grubun ayarı
 * eziliyordu (spring-cloud-gateway#3626, açık). Bu yapılandırıcı customizer'lardan sonra (sıra 1) grubun fabrikasını
 * Boot'un yaptığı gibi yeniden kurar. Gateway olmayan serviste aynı fabrikayı ikinci kez kurar; davranış değişmez.
 */
final class GroupRequestFactoryConfigurer implements RestClientHttpServiceGroupConfigurer, Ordered {

    /** Boot'un {@code RestClientCustomizer}'ları uygulayan yapılandırıcısından ({@code 0}) hemen sonra. */
    static final int ORDER = 1;

    private final HttpServiceClientProperties properties;
    private final HttpClientSettingsPropertyMapper mapper;
    private final ClientHttpRequestFactoryBuilder<?> factoryBuilder;

    GroupRequestFactoryConfigurer(
            HttpServiceClientProperties properties,
            @Nullable SslBundles sslBundles,
            @Nullable HttpClientSettings settings,
            ClientHttpRequestFactoryBuilder<?> factoryBuilder) {
        this.properties = properties;
        this.mapper = new HttpClientSettingsPropertyMapper(sslBundles, settings);
        this.factoryBuilder = factoryBuilder;
    }

    @Override
    public void configureGroups(Groups<RestClient.Builder> groups) {
        groups.forEachClient((group, builder) ->
                builder.requestFactory(factoryBuilder.build(mapper.map(properties.get(group.name())))));
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
