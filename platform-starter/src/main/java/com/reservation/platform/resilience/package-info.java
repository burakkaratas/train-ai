/**
 * Devre kesicilerin ortak çekirdeği (Resilience4j; ADR-0069, ADR-0070): tek kayıt, ortak log ve OpenTelemetry
 * sayaçları, ortak ayar kaydı. Servisler arası çağrı ({@code client}) ve Redis ({@code redis}) devrelerini buradan
 * kurar; servisler Resilience4j tipini görmez.
 */
@NullMarked
package com.reservation.platform.resilience;

import org.jspecify.annotations.NullMarked;
