package com.reservation.booking;

import com.reservation.booking.adapter.out.persistence.ConfirmedByTargetIndexMigration;
import com.reservation.booking.adapter.out.persistence.ExpiryDueIndexMigration;
import com.reservation.platform.test.AbstractSqlInspectionIT;
import org.springframework.context.annotation.Import;

/**
 * Sorguları sınayan araçlar bu serviste de çalışır (ADR-0025).
 *
 * <p>Dilim ({@code @DataJpaTest}) Java göçlerini kendiliğinden görmez; Flyway yalnızca SQL göçlerini çözer. Tam bağlam
 * aynı veritabanına V9'u (Java) uyguladığı için dilim onu "uygulanmış ama yerelde yok" sayar ve açılışta düşerdi (V10
 * gelene dek V9 en yeni sürümdü, Flyway gelecekteki göçü sessizce atlar). Java göçleri açıkça içe alınır.
 */
@Import({ExpiryDueIndexMigration.class, ConfirmedByTargetIndexMigration.class})
class SqlInspectionIT extends AbstractSqlInspectionIT {}
