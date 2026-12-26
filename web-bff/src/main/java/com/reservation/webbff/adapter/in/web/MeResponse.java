package com.reservation.webbff.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Giriş yapmış kullanıcı: arayüzün üst çubuğu ve dil seçimi için (ADR-0095). */
@Schema(description = "Giriş yapmış kullanıcı")
public record MeResponse(
        @Schema(description = "Görünen ad (Keycloak profili); yoksa kullanıcı adı", example = "Ayşe Yılmaz")
        String name,

        @Schema(
                description =
                        "Etkin roller, hiyerarşi açılmış (ADMIN sağlayıcı ve müşteri rollerini de taşır), alfabetik",
                example = "[\"CUSTOMER\", \"PROVIDER\"]")
        List<String> roles,

        @Schema(description = "Keycloak profilindeki dil (locale); yoksa yok", example = "tr", nullable = true)
        @Nullable
        String locale) {}
