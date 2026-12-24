package com.reservation.backoffice.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Gelir raporu. {@code asOf}: okuma modelinin gördüğü en yeni ödeme (ADR-0078); görünüm henüz yenilenmediyse yok.
 * Ekran bunu "veri hh:mm:ss UTC itibarıyla" diye gösterir: rapor anlık değildir.
 */
public record Revenue(List<Day> days, @Nullable Instant asOf) {

    public record Day(LocalDate day, String currency, BigDecimal net, long captured, long refunded) {}
}
