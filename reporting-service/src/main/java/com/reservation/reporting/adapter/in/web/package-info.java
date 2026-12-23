/**
 * Raporların REST API'si, sürüm 1 (ADR-0078, ADR-0081): {@code /api/v1/reports/**}, yalnızca {@code GET}. Token'daki
 * kimlik ve rol kapsama çevrilir ({@code ReportScope}); müşteri giremez.
 */
@NullMarked
package com.reservation.reporting.adapter.in.web;

import org.jspecify.annotations.NullMarked;
