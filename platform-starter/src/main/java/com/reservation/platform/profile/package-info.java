/**
 * Ortam profilleri (ADR-0045): {@code dev}, {@code test}, {@code prod}; profilsiz çalışma {@code prod} kadar sıkıdır.
 * Profillerin anlamı platformun ayar işlemcilerindedir (log, veritabanı, Redis, servis çağrısı, API belgesi, actuator);
 * bu paket adları ve adın denetimini taşır.
 */
@NullMarked
package com.reservation.platform.profile;

import org.jspecify.annotations.NullMarked;
