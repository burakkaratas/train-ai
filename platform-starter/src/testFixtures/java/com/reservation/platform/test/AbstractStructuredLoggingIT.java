package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.error.web.ReservationExceptionHandler;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;

/**
 * Her servis ECS JSON log yazar (ADR-0018) ve loglama standardına uyar (ADR-0060). Servis bu sınıfı boş bir alt
 * sınıfla çalıştırır:
 *
 * <pre>{@code
 * class StructuredLoggingIT extends AbstractStructuredLoggingIT {}
 * }</pre>
 *
 * <p>Testler {@code local} profili olmadan çalışır: CI ve üretimdeki biçim denetlenir. Gerçek Keycloak token'ıyla bir
 * 500 ve bir 404 üretilir ({@link LoggingScenarioController}); yakalanan <b>her</b> satır {@link LogLineSchema}'dan
 * geçer: şema, yasak anahtar, yasak değer kalıbı.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ExtendWith(OutputCaptureExtension.class)
@Import(LoggingScenarioController.class)
public abstract class AbstractStructuredLoggingIT {

    private static final String USERNAME = "ayse";

    // Testin kendi sınıfı değil: Spring Boot açılış satırlarını ("Starting StructuredLoggingIT ...") test sınıfının
    // adıyla yazar, onlar buradan seçilmemeli.
    private static final Logger LOG = LoggerFactory.getLogger(AbstractStructuredLoggingIT.class);

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    protected Environment environment;

    @Autowired
    protected RestTestClient client;

    @Test
    void everyLineIsEcsJsonNamingTheService(CapturedOutput output) {
        LOG.atInfo().addKeyValue("event.id", "42").log("Structured logging check");

        JsonNode line = LogLines.from(output, AbstractStructuredLoggingIT.class).getFirst();

        assertThat(LogLines.text(line, "ecs.version")).isNotBlank();
        assertThat(LogLines.text(line, "log.level")).isEqualTo("INFO");
        assertThat(LogLines.text(line, "message")).isEqualTo("Structured logging check");
        // Log aracında servisler bu alanla ayrılır; değer spring.application.name'den gelir.
        assertThat(LogLines.text(line, "service.name"))
                .isNotBlank()
                .isEqualTo(environment.getProperty("spring.application.name"));
        // Anahtar-değer çifti mesajın içinde değil, ayrı alan.
        assertThat(LogLines.text(line, "event.id")).isEqualTo("42");
    }

    @Test
    void stackTraceIsShortenedStartingFromTheRootCause(CapturedOutput output) {
        var cause = new IllegalStateException("root cause");
        LOG.atError().setCause(new RuntimeException("wrapper", cause)).log("Stack trace check");

        JsonNode line = LogLines.from(output, AbstractStructuredLoggingIT.class).getFirst();

        assertThat(LogLines.text(line, "error.type")).isEqualTo(RuntimeException.class.getName());
        assertThat(LogLines.text(line, "error.stack_trace"))
                // root=first: önce kök neden, sonra onu saran exception.
                .startsWith(IllegalStateException.class.getName() + ": root cause")
                .hasSizeLessThanOrEqualTo(8192);
    }

    /** Ele alınmamış hata sınırda bir kez ERROR: yanıttaki kodla, izle ve kullanıcıyla (ADR-0060 seviye tablosu). */
    @Test
    void anUnhandledFailureIsExactlyOneErrorLineWithTheCode(CapturedOutput output) {
        String token = ReservationKeycloak.accessToken(USERNAME);

        String traceId = traceIdOf(client.get()
                .uri(LoggingScenarioController.PATH + "/server-error")
                .headers(bearer(token))
                .exchange()
                .expectStatus()
                .isEqualTo(500));

        // Yalnızca bu isteğin izi: aynı JVM'de kapanan başka bir test context'inin satırları (Lettuce'un event loop
        // kapanış ERROR'u, "Failed to submit a listener notification task") sayıma karışmasın.
        List<JsonNode> errors = errorLinesOf(output, traceId);
        assertThat(errors).as("bir hata, bir ERROR satırı").hasSize(1);
        JsonNode line = errors.getFirst();
        assertThat(LogLines.text(line, "log.logger")).isEqualTo(ReservationExceptionHandler.class.getName());
        assertThat(LogLines.text(line, "errorCode")).isEqualTo("PLT-SYS-0001");
        assertThat(LogLines.text(line, "error.type")).isEqualTo(IllegalStateException.class.getName());
        assertThat(LogLines.text(line, "trace.id")).isNotBlank();
        assertThat(LogLines.text(line, "user.id"))
                .isEqualTo(ReservationKeycloak.subject(token).toString());
        // Mesaj sabit şablon: veri alanlarda, metinde değil.
        assertThat(LogLines.text(line, "message")).isEqualTo("Request failed with status 500");
        assertThat(line.toString()).doesNotContain(USERNAME);
    }

    /** İstemcinin hatası (4xx) ERROR değildir: beklenen durum DEBUG'da kalır. */
    @Test
    void aClientErrorIsNotLoggedAsAnError(CapturedOutput output) {
        String traceId = traceIdOf(client.get()
                .uri(LoggingScenarioController.PATH + "/does-not-exist")
                .headers(bearer(ReservationKeycloak.accessToken(USERNAME)))
                .exchange()
                .expectStatus()
                .isNotFound());

        assertThat(errorLinesOf(output, traceId)).isEmpty();
    }

    /** Her satır şemaya uyar; yasak anahtar ve yasak değer kalıbı hiçbir satırda yoktur. */
    @Test
    void everyLineMatchesTheSchemaAndCarriesNoSensitiveData(CapturedOutput output) {
        String token = ReservationKeycloak.accessToken(USERNAME);
        client.get()
                .uri(LoggingScenarioController.PATH + "/server-error")
                .headers(bearer(token))
                .exchange()
                .expectStatus()
                .isEqualTo(500);
        client.get()
                .uri(LoggingScenarioController.PATH + "/server-error")
                .exchange()
                .expectStatus()
                .isUnauthorized();
        LOG.atWarn().addKeyValue("booking.id", "b-1").log("Schema check");

        List<JsonNode> lines = LogLines.of(output);
        assertThat(lines).hasSizeGreaterThanOrEqualTo(3);
        assertThat(lines).allSatisfy(line -> {
            assertThat(LogLineSchema.violations(line)).as("şema: %s", line).isEmpty();
            assertThat(LogLineSchema.sensitiveKeys(line))
                    .as("yasak anahtar: %s", line)
                    .isEmpty();
            assertThat(LogLineSchema.sensitiveValues(line.toString()))
                    .as("yasak değer: %s", line)
                    .isEmpty();
        });
    }

    /** Hata yanıtındaki {@code traceId} (ADR-0016): isteğin log satırları bununla seçilir. */
    private static String traceIdOf(RestTestClient.ResponseSpec response) {
        JsonNode problem = response.expectBody(JsonNode.class).returnResult().getResponseBody();
        assertThat(problem).isNotNull();
        String traceId = problem.path("traceId").asString();
        assertThat(traceId).as("hata yanıtında traceId").isNotBlank();
        return traceId;
    }

    private static List<JsonNode> errorLinesOf(CapturedOutput output, String traceId) {
        return LogLines.of(output).stream()
                .filter(line -> "ERROR".equals(LogLines.text(line, "log.level")))
                .filter(line -> traceId.equals(LogLines.text(line, "trace.id")))
                .toList();
    }

    protected static Consumer<HttpHeaders> bearer(String token) {
        return headers -> headers.setBearerAuth(token);
    }
}
