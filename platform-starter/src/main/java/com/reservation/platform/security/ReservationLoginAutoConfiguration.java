package com.reservation.platform.security;

import com.reservation.platform.client.ReservationServiceClientAutoConfiguration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.security.oauth2.client.autoconfigure.OAuth2ClientAutoConfiguration;
import org.springframework.boot.security.oauth2.client.autoconfigure.servlet.OAuth2ClientWebSecurityAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenValidator;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;

/**
 * Tarayıcı girişi (ADR-0089), yalnızca {@code reservation.security.mode=login}. Resource server zinciri bu modda yok
 * ({@link ReservationSecurityAutoConfiguration}); zinciri uygulama {@link ReservationLoginSecurity} ile kurar.
 *
 * <ul>
 *   <li><b>Token'lar oturumda:</b> giriş kullanıcının token'larını HTTP oturumuna yazar, tarayıcıya gitmez. Oturum
 *       kapanınca token'lar da gider; uygulamanın belleğinde kullanıcı başına kalan bir kopya olmaz (Spring Boot'un
 *       varsayılanı bellekteki {@code OAuth2AuthorizedClientService}'tir).
 *   <li><b>Token relay:</b> {@code @ClientRegistrationId(ReservationLogin.REGISTRATION_ID)} olan HTTP Interface
 *       çağrısına oturumdaki access token eklenir; süresi dolmuşsa refresh token'la yenilenir. Servis istemcisinin
 *       yöneticisi ({@link ReservationServiceClientAutoConfiguration}) bu modda devreye girmez; bu yönetici client
 *       credentials'ı da bilir.
 *   <li><b>ID token'ın issuer'ı:</b> adresler keşifsiz verildiği için Spring issuer'ı bilmez ve denetlemez; burada
 *       servislerin issuer'ı ({@code spring.security.oauth2.resourceserver.jwt.issuer-uri}) denetlenir.
 * </ul>
 */
@AutoConfiguration(
        after = OAuth2ClientAutoConfiguration.class,
        before = {OAuth2ClientWebSecurityAutoConfiguration.class, ReservationServiceClientAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(name = ReservationLogin.MODE_PROPERTY, havingValue = ReservationLogin.MODE)
public final class ReservationLoginAutoConfiguration {

    @Bean
    OAuth2AuthorizedClientRepository reservationLoginAuthorizedClients() {
        return new HttpSessionOAuth2AuthorizedClientRepository();
    }

    @Bean
    OAuth2AuthorizedClientManager reservationLoginAuthorizedClientManager(
            ClientRegistrationRepository registrations, OAuth2AuthorizedClientRepository authorizedClients) {
        var manager = new DefaultOAuth2AuthorizedClientManager(registrations, authorizedClients);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
                .authorizationCode()
                .refreshToken()
                .clientCredentials()
                .build());
        return manager;
    }

    @Bean
    JwtDecoderFactory<ClientRegistration> reservationLoginIdTokenDecoderFactory(
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer) {
        var factory = new OidcIdTokenDecoderFactory();
        factory.setJwtValidatorFactory(registration -> new DelegatingOAuth2TokenValidator<>(
                new OidcIdTokenValidator(registration), new JwtIssuerValidator(issuer)));
        return factory;
    }

    @Bean
    ReservationLoginSecurity reservationLoginSecurity(
            JwtDecoder accessTokens,
            ClientRegistrationRepository registrations,
            @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer) {
        ClientRegistration user = registrations.findByRegistrationId(ReservationLogin.REGISTRATION_ID);
        String clientId = user == null ? ReservationLogin.REGISTRATION_ID : user.getClientId();
        return new ReservationLoginSecurity(
                new KeycloakOidcUserService(accessTokens), new KeycloakLogoutSuccessHandler(issuer, clientId));
    }
}
