package com.reservation.inventory.application.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Tutma ayarları (ADR-0032, ADR-0037), {@code inventory.hold.*}. Slot ve aralık tutması aynı ayarı kullanır.
 *
 * @param ttl tutmanın süresi; bu süre içinde satın alınmayan slot ya da aralık kendiliğinden yeniden boşa çıkar
 * @param purgeInterval süresi geçen aralık tutmalarının ne sıklıkla silineceği
 * @param maxOpen müşterinin bir sağlayıcıda aynı anda açık tutabileceği tutma, üç tür birlikte; üyelik planı yükseltebilir
 *     (ADR-0105)
 */
@ConfigurationProperties("inventory.hold")
public record HoldProperties(
        @DefaultValue("10m") Duration ttl,
        @DefaultValue("5m") Duration purgeInterval,
        @DefaultValue("20") int maxOpen) {}
