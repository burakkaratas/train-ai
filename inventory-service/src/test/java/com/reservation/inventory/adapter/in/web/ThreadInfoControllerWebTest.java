package com.reservation.inventory.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Slice testi (piramidin orta seviyesi, ADR-0006).
 *
 * <p>{@code @WebMvcTest} uygulamanın tamamını değil, sadece web katmanını (controller, JSON dönüşümü,
 * hata yönetimi) yükler. Gerçek sunucu yoktur; istekler MockMvc ile bellekte işlenir.
 * Bu sayede URL eşleşmesi, HTTP durum kodu ve JSON biçimi hızlıca test edilir.
 *
 * <p>YENİ (Framework 6.2 / Boot 3.4+): {@link MockMvcTester}. Klasik MockMvc'nin
 * {@code andExpect(jsonPath(...))} zinciri yerine AssertJ ile akıcı doğrulama yapar.
 *
 * <p>YENİ (Boot 4): {@code @WebMvcTest} paketi değişti
 * ({@code org.springframework.boot.webmvc.test.autoconfigure}) ve {@code @MockBean} kaldırıldı.
 * Yerine Framework'ün {@code @MockitoBean} anotasyonu kullanılır (step-01.12'de göreceğiz).
 */
@WebMvcTest(ThreadInfoController.class)
class ThreadInfoControllerWebTest {

    @Autowired
    MockMvcTester mvc;

    @Test
    void returnsThreadInfoAsJson() {
        assertThat(mvc.get()
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .uri("/api/v1/internal/thread-info"))
                .hasStatusOk()
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON)
                .bodyJson()
                .hasPathSatisfying(
                        "$.javaVersion", v -> assertThat(v).asString().startsWith("25"))
                // DİKKAT: MockMvc'de gerçek Tomcat olmadığı için istek test thread'inde işlenir.
                // Sanal thread davranışı bu seviyede GÖRÜLEMEZ, onu integration testi doğrular.
                .hasPathSatisfying("$.virtual", v -> assertThat(v).asBoolean().isFalse());
    }

    /** Teşhis bilgisi sadece yöneticiye (ADR-0014). */
    @Test
    void onlyAdminSeesThreadInfo() {
        assertThat(mvc.get()
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_PROVIDER")))
                        .uri("/api/v1/internal/thread-info"))
                .hasStatus(403);
    }

    @Test
    void returnsNotFoundForUnknownPath() {
        assertThat(mvc.get()
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .uri("/api/v1/internal/yok"))
                .hasStatus(404);
    }
}
