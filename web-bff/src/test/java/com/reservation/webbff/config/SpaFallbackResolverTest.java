package com.reservation.webbff.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.webbff.config.SpaResourceConfiguration.SpaFallbackResolver;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;

/** SPA geri dönüşünün kuralı (ADR-0095): sayfa yolu kabuğa, API ve dosya yolu 404'e. */
class SpaFallbackResolverTest {

    @ParameterizedTest
    @CsvSource({
        "'', index.html",
        "bookings, index.html",
        "bookings/42/pay, index.html",
        "provider, provider/index.html",
        "provider/, provider/index.html",
        "provider/reports/revenue, provider/index.html",
    })
    void pagePathsFallBackToTheirApp(String path, String expected) {
        assertThat(SpaFallbackResolver.fallbackFor(path)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "api",
                "api/unknown",
                "api/v1/events",
                "assets/missing.js",
                "provider/assets/x.css",
                "favicon.ico"
            })
    void apiAndFilePathsDoNotFallBack(String path) {
        assertThat(SpaFallbackResolver.fallbackFor(path)).isNull();
    }

    @Test
    void providerPrefixMustBeAWholeSegment() {
        assertThat(SpaFallbackResolver.fallbackFor("providers")).isEqualTo("index.html");
    }

    /** Çözücünün kendisi (test kaynakları {@code spa/}: iki kabuk ve bir dosya). */
    @Test
    void servesTheFileWhenItExistsAndTheShellOtherwise() throws IOException {
        var resolver = new SpaFallbackResolver();
        var location = new ClassPathResource("spa/");

        Resource file = resolver.getResource("assets/app.js", location);
        Resource page = resolver.getResource("bookings/42", location);
        Resource providerPage = resolver.getResource("provider/reports", location);
        Resource api = resolver.getResource("api/v1/events", location);
        Resource missingFile = resolver.getResource("assets/missing.js", location);

        assertThat(file).isNotNull().extracting(Resource::getFilename).isEqualTo("app.js");
        assertThat(page).isNotNull().extracting(Resource::getFilename).isEqualTo("index.html");
        assertThat(providerPage).isNotNull();
        assertThat(providerPage.getURL().getPath()).endsWith("spa/provider/index.html");
        assertThat(api).isNull();
        assertThat(missingFile).isNull();
    }
}
