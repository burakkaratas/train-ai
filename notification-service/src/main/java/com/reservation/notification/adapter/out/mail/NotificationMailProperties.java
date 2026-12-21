package com.reservation.notification.adapter.out.mail;

import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Bildirim e-postasının ayarı ({@code notification.mail.*}, ADR-0072). SMTP sunucusu Spring Boot'un
 * {@code spring.mail.*}'ından (yerelde Mailpit).
 *
 * @param from gönderen adresi
 * @param zone metindeki saatlerin dilimi (olay UTC taşır)
 */
@ConfigurationProperties("notification.mail")
record NotificationMailProperties(
        @DefaultValue("no-reply@reservation.test") String from,
        @DefaultValue("Europe/Istanbul") ZoneId zone) {}
