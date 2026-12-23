/**
 * Okuma modelinin sorguları (ADR-0081) ve yazarı (ADR-0082): ClickHouse; sorgular platformun salt okur
 * {@code DataSource}'u ve {@code JdbcClient} ile, yazma {@code reporting_ingest} havuzuyla ({@code ClickHouseIngest}).
 * ClickHouse'a bağımlılık yalnızca bu pakette (ArchUnit {@code CLICKHOUSE_STAYS_IN_ITS_ADAPTER}).
 */
@NullMarked
package com.reservation.reporting.adapter.out.clickhouse;

import org.jspecify.annotations.NullMarked;
