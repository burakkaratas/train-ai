package com.reservation.reporting.adapter.out.clickhouse;

import com.reservation.reporting.domain.ReportScope;
import java.util.Map;

/**
 * Raporun kapsamı sorguya iki yoldan (ADR-0081, ADR-0084). Asıl kontrol {@link #where} süzgeci; ikinci savunma hattı
 * satır politikası: her sorgunun sonuna {@link #SETTINGS}, kapsam ClickHouse'a {@code SQL_provider} ayarıyla gider, politika
 * süzgeç unutulsa da başka sağlayıcının satırını göstermez. Ayarsız sorgu politikalı tabloda düşer (açık kalmaz).
 * Değer bağlı parametre ({@code :scope}): SQL'e birleştirilmez.
 */
final class ScopeFilter {

    /** Sorgunun son yan tümcesi; {@code ORDER BY} ve {@code LIMIT}'ten sonra. */
    static final String SETTINGS = "\nSETTINGS SQL_provider = :scope";

    /** Yöneticinin bütün sağlayıcıları gördüğü kapsamın politikadaki adı. */
    static final String EVERYONE = "all";

    private ScopeFilter() {}

    /** Uygulamanın süzgeci ve politikanın ayarı; sorgu {@code WHERE} içindeyken çağrılır. */
    static void where(ReportScope scope, StringBuilder sql, Map<String, Object> parameters) {
        switch (scope) {
            case ReportScope.Provider provider -> {
                sql.append("  AND provider_id = toUUID(:provider)\n");
                parameters.put("provider", provider.providerId().toString());
            }
            case ReportScope.Everyone _ -> {
                // Yönetici: süzgeç yok.
            }
        }
        parameters.put("scope", value(scope));
    }

    /** Politikanın ayarı: sağlayıcının kimliği ya da {@value #EVERYONE}. */
    static String value(ReportScope scope) {
        return switch (scope) {
            case ReportScope.Provider provider -> provider.providerId().toString();
            case ReportScope.Everyone _ -> EVERYONE;
        };
    }
}
