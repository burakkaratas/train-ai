/**
 * Hata modelinin HTTP tarafı (ADR-0016): her hata, aynı biçimde bir RFC 9457 ProblemDetail yanıtı olur.
 *
 * <pre>{@code
 * HTTP/1.1 409
 * Content-Type: application/problem+json
 *
 * {"detail":"Sadece taslak etkinlik yayınlanabilir; etkinliğin durumu: PUBLISHED",
 *  "errorCode":"INV-BUS-0002","status":409,"title":"Çakışma","traceId":"4bf92f3577b34da6a3ce929d0e0e4736"}
 * }</pre>
 */
@NullMarked
package com.reservation.platform.error.web;

import org.jspecify.annotations.NullMarked;
