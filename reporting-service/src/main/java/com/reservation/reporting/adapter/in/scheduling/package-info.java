/**
 * Zamanlanmış işler (ADR-0037, ADR-0044, ADR-0087): okuma modelinin günlük mutabakatı. Zamanlayıcı bellekte (reporting'in
 * veritabanı yok); günde tek koşuyu Redis kilidi sağlar. İş yalnızca giriş portunu çağırır.
 */
@NullMarked
package com.reservation.reporting.adapter.in.scheduling;

import org.jspecify.annotations.NullMarked;
