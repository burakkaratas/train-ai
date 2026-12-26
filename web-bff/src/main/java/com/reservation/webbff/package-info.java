/**
 * web-bff (ADR-0095): tarayıcı uygulamalarının backend for frontend'i. Kullanıcı Keycloak'a web-bff üzerinden girer
 * (Authorization Code + PKCE, gizli istemci); token'lar sunucudaki oturumda (Redis), tarayıcıda yalnızca {@code HttpOnly}
 * oturum çerezi. {@code /api/v1/**} istekleri kullanıcının token'ıyla api-gateway'e taşınır; React uygulamalarının
 * statik dosyaları jar'ın içinden verilir.
 *
 * <p>Sorumluluklar ve veri sahipliği: arch/services.md
 */
@NullMarked
package com.reservation.webbff;

import org.jspecify.annotations.NullMarked;
