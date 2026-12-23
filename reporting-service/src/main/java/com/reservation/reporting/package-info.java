/**
 * reporting-service: okuma modelinin tek sahibi (ADR-0078, ADR-0081). Liste, KPI ve raporlar adı belli, parametreli,
 * salt okur uç noktalardan ({@code /api/v1/reports/**}); her rapor bir kapsamla ({@code ReportScope}) okunur: sağlayıcı
 * yalnızca kendi satırlarını görür. Depo ClickHouse; besleme alan olaylarından (step-14.5).
 *
 * <p>Sorumluluklar ve veri sahipliği: arch/services.md
 */
@NullMarked
package com.reservation.reporting;

import org.jspecify.annotations.NullMarked;
