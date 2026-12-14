package com.ticketing.event.adapter.in.web;

import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * GEÇİCİ hata eşlemesi: step-01.17'de kodlu ve i18n destekli hata modeli (ADR-0016) bunun yerini alacak.
 *
 * <p>Bu sınıfın eksikleri, step-01.17'nin çözeceği sorunları gösteriyor: hata kodu yok, mesaj tek dilde, mesaj
 * exception'ın içinden geliyor (iç ayrıntı sızabilir) ve hangi JDK exception'ının ne anlama geldiği bir varsayım.
 */
@RestControllerAdvice
class TemporaryErrorMapping {

    @ExceptionHandler(NoSuchElementException.class)
    ProblemDetail notFound(NoSuchElementException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, String.valueOf(ex.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid(IllegalArgumentException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, String.valueOf(ex.getMessage()));
    }

    /** Sahiplik ihlali (ADR-0014): etkinlik görünür ama bu kullanıcıya ait değil. */
    @ExceptionHandler(SecurityException.class)
    ProblemDetail forbidden(SecurityException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, String.valueOf(ex.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    ProblemDetail conflict(IllegalStateException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, String.valueOf(ex.getMessage()));
    }
}
