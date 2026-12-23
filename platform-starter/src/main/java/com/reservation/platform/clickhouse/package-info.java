/**
 * Okuma modelinin ClickHouse'u (ADR-0079, ADR-0080): şemanın göçleri, sahibin kimliğiyle ve açılışta. Göçler sürümlü SQL
 * dosyaları ({@code db/clickhouse/migration/V<n>__<açıklama>.sql}); geçmiş {@code schema_migrations} tablosunda,
 * başladı ve bitti satırlarıyla. ClickHouse'ta DDL işlemsel değil: yarıda kalan göç baştan yeniden koşulur, her ifade
 * bu yüzden yeniden koşulabilir yazılır ({@code IF NOT EXISTS}, {@code IF EXISTS}).
 */
@NullMarked
package com.reservation.platform.clickhouse;

import org.jspecify.annotations.NullMarked;
