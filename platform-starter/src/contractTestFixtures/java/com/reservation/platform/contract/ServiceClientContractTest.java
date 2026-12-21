package com.reservation.platform.contract;

import com.reservation.platform.client.ReservationServiceClientAutoConfiguration;
import com.reservation.platform.resilience.ReservationResilienceAutoConfiguration;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.service.HttpServiceClientPropertiesAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.service.HttpServiceClientAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Tüketicinin sözleşme testi (ADR-0048): servisin HTTP Interface istemcisi, üreticinin sözleşmesinden üretilen stub'a
 * (WireMock) karşı. Bağlamda yalnızca HTTP istemcisi ve platformun hata çevirisi var (ADR-0041); veritabanı, Redis,
 * güvenlik zinciri yok. Token da yok: OAuth2 istemcisi açılmaz, {@code @ClientRegistrationId} etkisiz kalır.
 *
 * <p>Test sınıfı istemcinin adaptörünü ({@code @Import}), stub'ı ({@code @AutoConfigureStubRunner}: üreticinin kimliği,
 * {@code generateStubs = true}) ve grubun adresini ({@code spring.http.serviceclient.<grup>.base-url}) verir.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest(
        classes = ServiceClientContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        // Stub runner mesaj doğrulayıcısını da getirir; Avro ve spring.kafka.bootstrap-servers varken (olay yayınlayan
        // servis, ADR-0072) Confluent serializer'ıyla bir KafkaTemplate kurmaya çalışır ve bağlam açılmaz. Bu dilim
        // yalnızca HTTP'yi sınar; olayların kayıt servisi Apicurio.
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
public @interface ServiceClientContractTest {

    /** HTTP istemcisinin dilimi: Jackson, mesaj dönüştürücüleri, RestClient, HTTP Interface grupları, platformun hata çevirisi. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        JacksonAutoConfiguration.class,
        HttpMessageConvertersAutoConfiguration.class,
        HttpClientAutoConfiguration.class,
        ImperativeHttpClientAutoConfiguration.class,
        RestClientAutoConfiguration.class,
        HttpServiceClientPropertiesAutoConfiguration.class,
        HttpServiceClientAutoConfiguration.class,
        ReservationResilienceAutoConfiguration.class,
        ReservationServiceClientAutoConfiguration.class
    })
    class Slice {}
}
