package com.reservation.saga.application.port.out;

import com.reservation.saga.domain.Saga;
import com.reservation.saga.domain.SagaStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Saga'ların kalıcılığı (ADR-0076): {@code saga} ve geçiş günlüğü {@code saga_step}. */
public interface SagaRepository {

    /**
     * Yeni saga'yı yazar.
     *
     * @return {@code false}: aynı anahtarla saga zaten var ya da rezervasyonun etkin bir saga'sı var
     */
    boolean insert(Saga saga);

    /** Rezervasyonun sürmekte olan saga'sı. */
    Optional<Saga> findActive(UUID bookingId);

    /**
     * Koşullu güncelleme: satırın sürümü {@code expectedVersion} ise yazar.
     *
     * @return {@code false}: başka bir işlem araya girdi
     */
    boolean update(Saga next, int expectedVersion);

    /** Son tarihi {@code now}'dan önce olan sürmekte saga'lar, en eski son tarih önce. */
    List<Saga> findOverdue(Instant now, int limit);

    /** Geçiş günlüğüne bir satır: saga'nın hangi adımdan hangisine, hangi komutla geçtiği. */
    void recordStep(Saga saga, @Nullable SagaStatus from, String command, Instant at);
}
