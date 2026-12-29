package com.reservation.membership.application.port.in;

import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.PlanVersion;
import com.reservation.membership.domain.ProviderId;
import com.reservation.membership.domain.Requester;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Giriş portu: plan kataloğunu okumak. Planı herkes görür; kapatılmış plan listede yok, kimliğiyle okunur. */
public interface PlanQueries {

    /** Yoksa 404 ({@code MBR-BUS-0001}). */
    Plan get(PlanId id);

    /**
     * Açık planlar, eskiden yeniye; {@code provider} verilirse yalnızca onunkiler. {@code after} önceki sayfanın
     * {@code next}'i.
     */
    PlanPage list(@Nullable ProviderId provider, @Nullable PlanId after, int limit);

    /** Kullanıcının kendi planları, kapatılmışlar dahil, yeniden eskiye. Sahip {@code requester}'dan gelir. */
    PlanPage listOwned(@Nullable PlanId before, int limit, Requester requester);

    /** Planın sürümleri, yeniden eskiye; {@code before} önceki sayfanın {@code next}'i. Plan yoksa 404. */
    VersionPage versions(PlanId id, @Nullable Integer before, int limit);

    record PlanPage(List<Plan> items, @Nullable PlanId next) {}

    record VersionPage(List<PlanVersion> items, @Nullable Integer next) {}
}
