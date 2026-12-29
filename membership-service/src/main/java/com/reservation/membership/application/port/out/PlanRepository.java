package com.reservation.membership.application.port.out;

import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.PlanVersion;
import com.reservation.membership.domain.ProviderId;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Çıkış portu: planların deposu. Yayınlanmış sürümü değiştiren ya da silen bir işlem yok; veritabanında da uygulamanın
 * buna yetkisi yok (V1).
 */
public interface PlanRepository {

    /** Yeni plan ve 1. sürümü. */
    void add(Plan plan);

    /** Planın yeni hâli ve yeni sürümü ({@link Plan#current()}). Plan {@link #findForUpdate} ile kilitlenmiş olmalı. */
    void addVersion(Plan plan);

    /** Planın yeni hâli, sürümü aynı (kapatma). Plan {@link #findForUpdate} ile kilitlenmiş olmalı. */
    void update(Plan plan);

    Optional<Plan> findById(PlanId id);

    /** Planı işlem bitene kadar kilitler: aynı plana gelen iki değişiklik sırayla işlenir. */
    Optional<Plan> findForUpdate(PlanId id);

    /** Açık planlar, kimliğe göre artan. */
    List<Plan> findOpenAfter(@Nullable ProviderId provider, @Nullable PlanId after, int limit);

    /** Sağlayıcının bütün planları, kimliğe göre azalan. */
    List<Plan> findOwnedBefore(ProviderId provider, @Nullable PlanId before, int limit);

    /** Planın sürümleri, numaraya göre azalan. */
    List<PlanVersion> findVersionsBefore(PlanId id, @Nullable Integer before, int limit);
}
