package com.reservation.platform.error.web;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Aynı kaynağı aynı anda değiştiren istekler (ADR-0028): 409, {@code PLT-BUS-0003}. Satır kilidi beklenen sürede
 * alınamadı ({@code CannotAcquireLockException}, PostgreSQL {@code 55P03 lock_not_available}) ya da kilitsiz bir
 * yazmada sürüm tutmadı ({@code ObjectOptimisticLockingFailureException}, {@code @Version}). İkisinin de ortak atası
 * Spring'in {@link ConcurrencyFailureException}'ıdır. İstemci biraz sonra yeniden dener; sunucu denemez.
 *
 * <p>Ayrı bir sınıf, çünkü {@code spring-tx} yalnızca veritabanı olan serviste var; {@link ReservationExceptionHandler}
 * bu tipi anabilseydi gateway'de yüklenemezdi. {@code Ordered.HIGHEST_PRECEDENCE}: Spring hata işleyicilerini sırayla
 * dener ve ilk eşleşeni kullanır; {@link ReservationExceptionHandler}'ın {@code Exception} işleyicisi önce gelseydi bu
 * hata 500 olurdu.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ConcurrencyExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ConcurrencyExceptionHandler.class);

    private final ReservationExceptionHandler handler;

    public ConcurrencyExceptionHandler(ReservationExceptionHandler handler) {
        this.handler = handler;
    }

    @ExceptionHandler(ConcurrencyFailureException.class)
    ResponseEntity<ProblemDetail> handleConcurrency(ConcurrencyFailureException ex, HttpServletRequest request) {
        LOG.debug("Concurrent modification: {}", ex.getMessage());
        return handler.handleReservation(
                new BusinessException(Reason.CONFLICT, PlatformErrorCodes.CONCURRENT_MODIFICATION), request);
    }
}
