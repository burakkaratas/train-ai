package com.reservation.booking.application.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Süre aşımı taramasının ayarı ({@code booking.expiry.*}, ADR-0044, #65).
 *
 * @param grace rezervasyon, tutmasının bitişinden bu kadar sonra kapanır
 * @param interval tarama bu aralıkla çalışır: rezervasyon bitiş + {@code grace} ile bitiş + {@code grace} +
 *     {@code interval} arasında kapanır
 * @param batch taramanın bir sayfası: bu kadar rezervasyon okunur, kapatılır, sayfa dolu geldikçe sonraki okunur
 */
@ConfigurationProperties("booking.expiry")
public record BookingExpiryProperties(
        @DefaultValue("1m") Duration grace,
        @DefaultValue("10s") Duration interval,
        @DefaultValue("200") int batch) {}
