package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;

/**
 * Her servis ECS JSON log yazar (ADR-0018). Servis bu sınıfı boş bir alt sınıfla çalıştırır:
 *
 * <pre>{@code
 * class StructuredLoggingIT extends AbstractStructuredLoggingIT {}
 * }</pre>
 *
 * <p>Testler {@code local} profili olmadan çalışır: CI ve üretimdeki biçim denetlenir. Annotation'lar
 * {@link AbstractErrorModelIT} ile aynı: Spring aynı context'i yeniden kullanır, uygulama ikinci kez kalkmaz.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ExtendWith(OutputCaptureExtension.class)
public abstract class AbstractStructuredLoggingIT {

    private final Logger log = LoggerFactory.getLogger(getClass());

    @Autowired
    protected Environment environment;

    @Test
    void everyLineIsEcsJsonNamingTheService(CapturedOutput output) {
        log.atInfo().addKeyValue("event.id", "42").log("Structured logging check");

        JsonNode line = LogLines.from(output, getClass()).getFirst();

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
        log.atError().setCause(new RuntimeException("wrapper", cause)).log("Stack trace check");

        JsonNode line = LogLines.from(output, getClass()).getFirst();

        assertThat(LogLines.text(line, "error.type")).isEqualTo(RuntimeException.class.getName());
        assertThat(LogLines.text(line, "error.stack_trace"))
                // root=first: önce kök neden, sonra onu saran exception.
                .startsWith(IllegalStateException.class.getName() + ": root cause")
                .hasSizeLessThanOrEqualTo(8192);
    }
}
