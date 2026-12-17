/**
 * Kullanıcının dili (ADR-0017): her istekte hangi dilde yanıt verileceği. Öncelik: kullanıcının profilde seçtiği dil
 * (JWT {@code locale} claim'i), {@code Accept-Language} başlığı, yapılandırmadaki varsayılan dil.
 */
@NullMarked
package com.reservation.platform.i18n;

import org.jspecify.annotations.NullMarked;
