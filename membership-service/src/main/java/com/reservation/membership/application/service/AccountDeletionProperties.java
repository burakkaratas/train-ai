package com.reservation.membership.application.service;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Hesap silme (ADR-0108).
 *
 * @param retryAfter bitirilemeyen silme ne kadar sonra yeniden denenir
 */
@ConfigurationProperties("membership.account-deletion")
record AccountDeletionProperties(@DefaultValue("1m") Duration retryAfter) {}
