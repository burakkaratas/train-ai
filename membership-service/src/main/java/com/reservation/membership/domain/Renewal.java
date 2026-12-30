package com.reservation.membership.domain;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Süren dönemin yenilenmesi (ADR-0106).
 *
 * @param remindAt hatırlatmanın gideceği an; gittiyse ya da yenileme yoksa yok
 * @param version hatırlatmada bildirilen, dönem sonunda geçilecek plan sürümü; hatırlatılana kadar yok
 */
public record Renewal(@Nullable Instant remindAt, @Nullable PlanVersion version) {

    /** Bekleyen hatırlatma ve bildirilmiş sürüm yok. */
    public static final Renewal NONE = new Renewal(null, null);
}
