package com.reservation.platform.clickhouse;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuit;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import java.io.IOException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.TransientDataAccessException;

/**
 * Okuma modelinin sorguları devreden geçer (ADR-0085): {@value #NAME} devresi, ortak kayıtta (ADR-0069), aynı log ve
 * metriklerle. Düşüş ulaşılamama ve süre: zincirde {@link IOException} (bağlantı reddi, okuma süresi, kopan bağlantı),
 * geçici SQL hatası (havuzdan bağlantı alma süresi) ya da Spring'in geçici erişim hatası. Sorgunun kendi hatası (sözdizimi,
 * yetki, satır politikası) ve iş kuralı başarıdır: sunucu ayakta ve yanıt veriyor.
 *
 * <ul>
 *   <li>Devre kapalıyken ulaşılamama {@code PLT-API-0001} (502): bağımlı servise ulaşılamadı.
 *   <li>Açıkken sorgu denenmez: {@code PLT-API-0004} (503), {@code Retry-After} devrenin bekleme süresi. Donmuş bir
 *       sunucu her isteği sorgu süresi kadar bekletmez.
 * </ul>
 */
public final class ClickHouseReads {

    /** Devrenin adı; log ve metriklerde {@code service}. */
    public static final String NAME = "clickhouse";

    private final ReservationCircuit circuit;

    ClickHouseReads(ReservationCircuitBreakers breakers, CircuitBreakerSettings settings) {
        this.circuit = breakers.circuit(NAME, settings, ClickHouseReads::isUnavailable, result -> false);
    }

    /** Sorguyu devreden geçirir; sorgunun hatası olduğu gibi, ulaşılamama {@code PLT-API-0001} olarak döner. */
    public <T extends @Nullable Object> T read(Supplier<T> query) {
        try {
            return circuit.execute(query::get);
        } catch (ApiCallException open) {
            throw open;
        } catch (RuntimeException failure) {
            if (isUnavailable(failure)) {
                throw new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, failure);
            }
            throw failure;
        } catch (Exception checked) {
            // Supplier checked exception atamaz; execute'un imzası için.
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, checked);
        }
    }

    /** Devre; testler durumunu okur ve sıfırlar. */
    public ReservationCircuit circuit() {
        return circuit;
    }

    static boolean isUnavailable(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof IOException
                    || cause instanceof SQLTransientException
                    || cause instanceof SQLRecoverableException
                    || cause instanceof TransientDataAccessException) {
                return true;
            }
        }
        return false;
    }
}
