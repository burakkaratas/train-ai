package com.reservation.booking.application.port.out;

import com.reservation.booking.domain.BookingId;
import java.time.Instant;

/**
 * Çıkış portu: rezervasyonun süre aşımı tetiği (ADR-0044). Tetik kalıcıdır (veritabanında) ve cluster'da bir kez, tek
 * kopyada çalışır; tetik çalışınca {@code BookingCommands.expire} çağrılır.
 */
public interface BookingExpiries {

    /** Rezervasyonun süre aşımını {@code at} anına kurar; kuruluysa yeni ana taşır. */
    void schedule(BookingId id, Instant at);

    /** Kurulu tetiği kaldırır; yoksa bir şey yapmaz. */
    void cancel(BookingId id);
}
