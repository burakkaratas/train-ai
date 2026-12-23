/**
 * Okuma modelinin sorguları (ADR-0081): ClickHouse, platformun salt okur {@code DataSource}'u ve {@code JdbcClient} ile.
 * ClickHouse'a bağımlılık yalnızca bu pakette (ArchUnit {@code CLICKHOUSE_STAYS_IN_ITS_ADAPTER}).
 */
@NullMarked
package com.reservation.reporting.adapter.out.clickhouse;

import org.jspecify.annotations.NullMarked;
