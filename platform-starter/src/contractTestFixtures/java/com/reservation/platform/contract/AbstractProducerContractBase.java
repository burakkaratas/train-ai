package com.reservation.platform.contract;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import io.restassured.module.mockmvc.RestAssuredMockMvc;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * Üreticinin sözleşme testlerinin tabanı (ADR-0048). Sözleşmeden üretilen test ({@code contracts/<tüketici>/*.yml})
 * servisin taban sınıfını ({@code <Tüketici>Base}) miras alır; taban sınıf bunu miras alır, {@code @WebMvcTest} ile
 * denetleyicileri seçer ve use case'leri sözleşmedeki kimliklere göre doldurur.
 *
 * <p>İstek tüketicinin token'ıyla gider: {@code SERVICE} rolü ve {@code azp} = tüketicinin adı. Sözleşme token'ı
 * yazmaz (o platformun işi, ADR-0041); güvenlik zinciri ve {@code @PreAuthorize} yine çalışır. Hata yanıtı da gerçek
 * olandır: ProblemDetail ve {@code errorCode}, platformun hata işleyicisinden.
 */
public abstract class AbstractProducerContractBase {

    @Autowired
    private WebApplicationContext context;

    /** Sözleşmenin tüketicisi: Keycloak'taki istemcinin adı, ör. {@code booking-service}. */
    protected abstract String consumer();

    @BeforeEach
    final void callAsTheConsumer() {
        RestAssuredMockMvc.mockMvc(MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .defaultRequest(get("/").with(service(consumer())))
                .build());
    }

    @AfterEach
    final void forgetTheMockMvc() {
        RestAssuredMockMvc.reset();
    }

    /**
     * Keycloak'a gitmeden bir servisin token'ı (client credentials): rol {@code SERVICE}, istemci {@code azp}. {@code sub}
     * Keycloak'taki gibi servis hesabının kullanıcı kimliği, bir UUID (istemcinin adından türer): kullanıcıyı da okuyan
     * bir uç nokta ({@code AuthenticatedUser}, ADR-0057: SERVICE'e açılan okumalar) sözleşme testinde de çalışır.
     */
    public static JwtRequestPostProcessor service(String clientId) {
        UUID account = UUID.nameUUIDFromBytes(("service-account-" + clientId).getBytes(StandardCharsets.UTF_8));
        return jwt().jwt(token -> token.subject(account.toString())
                        .claim("preferred_username", "service-account-" + clientId)
                        .claim("azp", clientId))
                .authorities(new SimpleGrantedAuthority("ROLE_SERVICE"));
    }
}
