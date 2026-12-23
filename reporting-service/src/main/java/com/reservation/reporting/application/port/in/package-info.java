/**
 * Raporların girişleri (ADR-0081). Her metodun ilk argümanı {@code ReportScope}: kapsam okunan veriyi belirler, kimlik
 * doğrulamayı değil. ArchUnit bunu bu pakette ve {@code port.out}'ta denetler.
 */
@NullMarked
package com.reservation.reporting.application.port.in;

import org.jspecify.annotations.NullMarked;
