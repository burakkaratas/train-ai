package com.reservation.booking.application.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Süre aşımı işinin ayarı ({@code booking.expiry.*}, ADR-0044).
 *
 * @param grace iş, tutmanın bitişinden bu kadar sonra çalışır. Son anda gelen ödeme isteği bu arada biter (payment ve
 *     inventory çağrılarının zaman aşımı birkaç saniye); iş yarıda kalmış ödemeyi sürmekte olandan ayırt edebilir.
 * @param retry ödeme hâlâ sürüyorsa, payment ya da inventory'ye ulaşılamıyorsa iş bu kadar sonra yeniden çalışır
 */
@ConfigurationProperties("booking.expiry")
public record BookingExpiryProperties(
        @DefaultValue("1m") Duration grace,
        @DefaultValue("1m") Duration retry) {}
