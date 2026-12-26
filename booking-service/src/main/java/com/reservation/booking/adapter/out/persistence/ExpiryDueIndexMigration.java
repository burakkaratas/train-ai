package com.reservation.booking.adapter.out.persistence;

import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Göç V9 (#65, ADR-0092): süre aşımı taramasının kısmi indeksi, yazmayı kilitlemeden
 * ({@link ConcurrentPartitionIndexMigration}). Tarama her turda ödeme bekleyen ve tutmasının bitişi geçmiş
 * rezervasyonları bitiş sırasıyla okur ({@link JdbcBookingRepository#FIND_DUE}); indeks yalnızca ödeme bekleyenleri
 * tutar, rezervasyonların çoğu kısa sürede kapandığı için tabloyla büyümez.
 *
 * <p>İfadelerin metni ilk halindeki gibi: Flyway'in özeti (checksum) uygulanmış göçle aynı kalır.
 */
@Component
public final class ExpiryDueIndexMigration extends ConcurrentPartitionIndexMigration {

    static final String INDEX = "booking_expiry_due_idx";

    ExpiryDueIndexMigration() {
        super(
                "9",
                "booking expiry due",
                List.of(new Index(INDEX, "_expires_at_idx", "(expires_at) where status = 'PENDING_PAYMENT'")));
    }
}
