package com.reservation.booking.application.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Süre aşımı işinin ayarı ({@code booking.expiry.*}, ADR-0044).
 *
 * @param grace iş, tutmanın bitişinden bu kadar sonra çalışır
 * @param retry rezervasyon ödemenin sonucunu bekliyorsa ({@code PAYING}, saga'nın; ADR-0076) iş bu kadar sonra yeniden
 *     çalışır: saga sonucu yazınca rezervasyon kapanır ya da yeniden ödeme bekler, o zaman iş onu kapatır
 */
@ConfigurationProperties("booking.expiry")
public record BookingExpiryProperties(
        @DefaultValue("1m") Duration grace,
        @DefaultValue("1m") Duration retry) {}
