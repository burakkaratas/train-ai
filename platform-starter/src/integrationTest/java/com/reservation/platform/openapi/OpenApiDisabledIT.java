package com.reservation.platform.openapi;

import com.reservation.platform.security.TestApplication;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Üretim ayarı (ADR-0015): belge kapatılınca belge yolları ayrıcalığını kaybeder, ana zincirin "her istek token
 * ister" kuralına düşer. 404 değil 401: yolun var olup olmadığı token'sız istemciye söylenmez.
 */
@SpringBootTest(
        classes = TestApplication.class,
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "springdoc.api-docs.enabled=false")
@AutoConfigureRestTestClient
class OpenApiDisabledIT {

    @Autowired
    RestTestClient client;

    @ParameterizedTest
    @ValueSource(strings = {"/v3/api-docs", "/v3/api-docs.yaml", "/swagger-ui/index.html", "/swagger-ui.html"})
    void docsPathsNeedATokenWhenDocsAreOff(String path) {
        client.get().uri(path).exchange().expectStatus().isUnauthorized();
    }
}
