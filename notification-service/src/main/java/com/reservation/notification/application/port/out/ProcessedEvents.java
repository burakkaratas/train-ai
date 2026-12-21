package com.reservation.notification.application.port.out;

import java.time.Instant;
import java.util.UUID;

/** Çıkış portu: işlenmiş olayların kaydı (ADR-0072). Kafka en az bir kez teslim eder; tüketici tekrarı burada ayıklar. */
public interface ProcessedEvents {

    boolean contains(UUID eventId);

    /** Olayı işlenmiş sayar; zaten kayıtlıysa bir şey yapmaz. */
    void add(UUID eventId, Instant at);

    /** {@code before}'dan önce işlenmiş kayıtları siler; silinen sayısı. */
    int purgeBefore(Instant before);
}
