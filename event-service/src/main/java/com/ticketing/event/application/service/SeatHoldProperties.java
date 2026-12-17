package com.ticketing.event.application.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Koltuk tutma ayarları (ADR-0032), {@code event.seat-hold.*}.
 *
 * @param ttl tutmanın süresi; bu süre içinde satın alınmayan koltuk kendiliğinden yeniden boşa çıkar
 */
@ConfigurationProperties("event.seat-hold")
public record SeatHoldProperties(@DefaultValue("10m") Duration ttl) {}
