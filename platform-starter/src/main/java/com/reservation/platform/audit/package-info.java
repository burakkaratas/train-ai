/**
 * Denetim kaydı (ADR-0088): müşteri dışı kullanıcıların değiştirici işlemleri, kim, ne, neye, önce ve sonra. Kayıt iş
 * işlemiyle aynı transaction'da yazılır, yalnızca eklenir; log seviyesine ya da logger ayarına bağlı değildir.
 */
@NullMarked
package com.reservation.platform.audit;

import org.jspecify.annotations.NullMarked;
