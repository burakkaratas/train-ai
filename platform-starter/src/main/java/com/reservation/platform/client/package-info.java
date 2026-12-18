/**
 * Servisler arası çağrılar (ADR-0041): HTTP Interface istemcileri servisin kendi token'ıyla (client credentials) çağırır,
 * karşı servisin hata yanıtı {@link com.reservation.platform.error.ApiCallException}'a çevrilir, kodu {@link com.reservation.platform.error.RemoteError}'da.
 */
@NullMarked
package com.reservation.platform.client;

import org.jspecify.annotations.NullMarked;
