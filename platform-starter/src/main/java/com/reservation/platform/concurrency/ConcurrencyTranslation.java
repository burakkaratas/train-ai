package com.reservation.platform.concurrency;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;

/**
 * Veritabanının eşzamanlılık hatası transaction sınırında açık tipe çevrilir (ADR-0053, ADR-0028): 409,
 * {@code PLT-BUS-0003}. İki kaynağı var:
 *
 * <ul>
 *   <li>Satır kilidi beklenen sürede alınamadı: {@code CannotAcquireLockException}, PostgreSQL {@code 55P03}.
 *   <li>Kilitsiz yazmada sürüm tutmadı: {@code ObjectOptimisticLockingFailureException}, {@code @Version}.
 * </ul>
 *
 * <p>İkisinin ortak atası Spring'in {@link ConcurrencyFailureException}'ıdır. İstemci biraz sonra yeniden dener,
 * sunucu denemez.
 *
 * <p>Yeri transaction'ın dışı, çünkü JPA'nın sürüm hatası çoğu zaman metot döndükten sonra, commit'te çıkar. Bu
 * yüzden çeviri repository'de ya da metodun içinde değil, {@code @Transactional} metodu saran katmanda yapılır.
 * Advisor'ın sırası transaction'ınkinden öncedir ({@link ReservationConcurrencyTranslationAutoConfiguration}). Hata
 * işleyicisi bu tipi tanımaz, yalnızca {@link BusinessException}'ı görür. Zamanlanmış bir iş de aynı tipi alır.
 */
final class ConcurrencyTranslation implements MethodInterceptor {

    private static final Logger LOG = LoggerFactory.getLogger(ConcurrencyTranslation.class);

    @Override
    public @Nullable Object invoke(MethodInvocation invocation) throws Throwable {
        try {
            return invocation.proceed();
        } catch (ConcurrencyFailureException concurrent) {
            LOG.debug("Concurrent modification in {}: {}", invocation.getMethod(), concurrent.getMessage());
            throw new BusinessException(Reason.CONFLICT, PlatformErrorCodes.CONCURRENT_MODIFICATION);
        }
    }
}
