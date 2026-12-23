package com.reservation.reporting.domain;

import org.jspecify.annotations.Nullable;

/**
 * Rezervasyon listesinin süzgeci: açılış anı aralıkta, durum verildiyse o durum.
 *
 * @param status son durum; {@code null} ise hepsi
 */
public record BookingQuery(ReportPeriod period, @Nullable BookingStatus status) {}
