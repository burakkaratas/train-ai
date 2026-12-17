/**
 * Aynı kaynağı değiştiren istekler (ADR-0028): istemcinin gördüğü sürüm ({@link
 * com.reservation.platform.concurrency.ExpectedVersion}, HTTP'de {@code If-Match}) ve yanıttaki {@code ETag}.
 *
 * <p>Aynı anda gelen iki isteğin sırası satır kilidiyle ({@code SELECT ... FOR UPDATE}) servisin deposunda belirlenir;
 * kilit beklemesi zaman aşımına uğrarsa 409 ({@code PLT-BUS-0003}).
 */
@NullMarked
package com.reservation.platform.concurrency;

import org.jspecify.annotations.NullMarked;
