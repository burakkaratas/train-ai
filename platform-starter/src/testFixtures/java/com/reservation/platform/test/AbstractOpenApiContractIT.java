package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * API sözleşmesi testi (ADR-0015). Servis bu sınıfı boş bir alt sınıfla çalıştırır:
 *
 * <pre>{@code
 * class OpenApiContractIT extends AbstractOpenApiContractIT {}
 * }</pre>
 *
 * <p>Koddan üretilen OpenAPI belgesi, repodaki {@code src/main/openapi/openapi.yaml} dosyasıyla birebir aynı olmalı.
 * API'yi değiştiren her commit bu dosyayı da değiştirir; değişiklik kod incelemesinde (PR diff) görünür. Farkı gören
 * geliştirici iki şeyden birini yapar:
 *
 * <ul>
 *   <li>Değişiklik bilinçli: {@code ./gradlew updateOpenApi} dosyayı yeniden yazar, dosya commit'e girer.
 *   <li>Değişiklik bilinçsiz (ör. bir DTO alanının adı değişti): kodu düzeltir. Bu test olmasaydı istemciler kırılırdı.
 * </ul>
 *
 * <p>Belge, ortamdan bağımsız olsun diye sabit ayarlarla üretilir: issuer ve sürüm, makinedeki ortam değişkenlerine
 * bakmadan hep aynıdır. Keycloak gerekmez.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:8180/realms/reservation",
            "spring.application.version=dev",
            // Belge yalnızca dev ve test profilinde açık (ADR-0045); testler profil kullanmaz, belgeyi açıkça açar.
            "springdoc.api-docs.enabled=true",
            "springdoc.swagger-ui.enabled=true"
        })
@AutoConfigureRestTestClient
public abstract class AbstractOpenApiContractIT {

    /** Sözleşme dosyasının yolu; build-logic her serviste {@code src/main/openapi/openapi.yaml} olarak verir. */
    public static final String CONTRACT_FILE_PROPERTY = "reservation.openapi.contract-file";

    /** {@code true} ise test karşılaştırmaz, dosyayı yeniden yazar ({@code ./gradlew updateOpenApi}). */
    public static final String UPDATE_PROPERTY = "reservation.openapi.update";

    @Autowired
    protected RestTestClient client;

    /** Swagger UI girişten önce belgeyi okur: belge ve arayüz token istemez. */
    @Test
    void apiDocsAndSwaggerUiNeedNoToken() {
        client.get().uri("/v3/api-docs").exchange().expectStatus().isOk();
        client.get().uri("/v3/api-docs.yaml").exchange().expectStatus().isOk();
        client.get().uri("/swagger-ui/index.html").exchange().expectStatus().isOk();
    }

    /** Swagger UI Keycloak'a gizli anahtarsız public istemciyle ve PKCE ile gider. */
    @Test
    void swaggerUiLogsInWithPkce() {
        client.get()
                .uri("/swagger-ui/swagger-initializer.js")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .value(script -> assertThat(script)
                        .contains("\"clientId\":\"reservation-web\"")
                        .contains("\"usePkceWithAuthorizationCodeGrant\":true")
                        .doesNotContain("clientSecret"));
    }

    @Test
    void publishedContractMatchesCode() throws IOException {
        String generated = normalize(Objects.requireNonNull(
                client.get()
                        .uri("/v3/api-docs.yaml")
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody(),
                "belge boş döndü"));
        String location = System.getProperty(CONTRACT_FILE_PROPERTY);
        if (location == null || location.isBlank()) {
            throw new IllegalStateException(
                    CONTRACT_FILE_PROPERTY + " sistem özelliği yok; testi Gradle ile çalıştırın (build-logic verir)");
        }
        Path contract = Path.of(location);

        if (Boolean.getBoolean(UPDATE_PROPERTY)) {
            Files.createDirectories(contract.toAbsolutePath().getParent());
            Files.writeString(contract, generated, StandardCharsets.UTF_8);
            return;
        }

        assertThat(contract)
                .as("Sözleşme dosyası yok. Oluşturmak için: ./gradlew updateOpenApi")
                .exists();
        assertThat(generated)
                .as(
                        "API belgesi değişti (%s). Değişiklik bilinçliyse: ./gradlew updateOpenApi ve dosyayı commit edin."
                                + " Değilse kodu düzeltin: bu fark istemcileri kırar.",
                        contract)
                .isEqualTo(normalize(Files.readString(contract, StandardCharsets.UTF_8)));
    }

    /** Windows'ta git dosyayı CRLF ile çıkarabilir; karşılaştırma satır sonlarına bakmaz. */
    private static String normalize(String yaml) {
        return yaml.replace("\r\n", "\n").strip() + "\n";
    }
}
