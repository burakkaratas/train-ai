package com.reservation.reporting;

import com.reservation.platform.test.AbstractMetricsIT;

/**
 * Metrikler (ADR-0062): HTTP histogramı yönlendirme kalıbıyla ve exemplar'la, JVM, havuz ve sorgu süreleri, yasak
 * öznitelik yok. Veritabanı ClickHouse'un okuyucusu (ADR-0081).
 */
class MetricsIT extends AbstractMetricsIT {

    @Override
    protected String databaseSystem() {
        return "clickhouse";
    }
}
