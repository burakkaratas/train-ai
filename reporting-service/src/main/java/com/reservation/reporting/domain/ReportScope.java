package com.reservation.reporting.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir raporun kimin satırlarını okuduğu (ADR-0081). Her rapor portunun ilk argümanı: kapsamsız bir sorgu yazılamaz,
 * ArchUnit de denetler ({@code ArchitectureTest}). Depo kapsamı {@code provider_id} süzgecine çevirir; süzgeç olmayan
 * tek kapsam {@link Everyone}, o da yalnızca yöneticinin.
 */
public sealed interface ReportScope {

    /** Yalnızca bu sağlayıcının satırları. */
    record Provider(UUID providerId) implements ReportScope {

        public Provider {
            Objects.requireNonNull(providerId, "providerId");
        }
    }

    /** Bütün sağlayıcıların satırları: yalnızca yönetici. */
    record Everyone() implements ReportScope {}

    /**
     * İsteği yapanın kapsamı (ADR-0014'ün sahiplik kuralı). Sağlayıcı yalnızca kendini görür; başka bir sağlayıcıyı
     * isterse {@code RPT-BUS-0001} (403), kendini isterse aynı kapsam. Yönetici bir sağlayıcı seçebilir, seçmezse hepsini
     * görür.
     *
     * @param requester isteği yapanın kimliği (JWT {@code sub}); sağlayıcının kimliği de bu (ADR-0057)
     * @param admin isteği yapan yönetici mi
     * @param providerId istekte seçilen sağlayıcı, yoksa {@code null}
     */
    static ReportScope of(UUID requester, boolean admin, @Nullable UUID providerId) {
        if (admin) {
            return providerId == null ? new Everyone() : new Provider(providerId);
        }
        if (providerId != null && !providerId.equals(requester)) {
            throw new BusinessException(Reason.ACCESS_DENIED, "RPT-BUS-0001", providerId);
        }
        return new Provider(requester);
    }
}
