package com.reservation.platform.error;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Projedeki bütün hataların kökü (ADR-0016). Hata başına sınıf yazılmaz; hata, bir <b>kod</b> ve mesaj
 * <b>parametreleriyle</b> tanımlanır:
 *
 * <pre>{@code
 * throw new BusinessException(Reason.CONFLICT, "INV-BUS-0002", status);
 * throw new ValidationException("INV-VAL-0004", startsAt);
 * }</pre>
 *
 * <p>{@code sealed}: yalnızca dört alt tip vardır. HTTP katmanı onları pattern matching {@code switch} ile eşler;
 * yeni bir tip eklenirse derleyici, eşlemenin eksik kaldığı her yeri gösterir.
 *
 * <p><b>Kod biçimi:</b> {@code SERVİS-TİP-NUMARA}, ör. {@code INV-BUS-0002}. Tip parçası fırlatılan sınıfa uymalıdır
 * ({@code BUS}, {@code VAL}, {@code API}, {@code SYS}). Kullanıcıya giden mesaj koddan, servisin hata kataloğundan
 * ({@code errors/messages.properties}) gelir; exception'ın içinde metin yoktur. Bu yüzden iç ayrıntı kullanıcıya
 * sızmaz ve mesaj kod değişmeden düzeltilir. Kodun katalogda olduğunu ve tipine uyduğunu build sırasında bir test
 * denetler ({@code ErrorCatalogTest}).
 *
 * <p>{@link #getMessage()} log içindir: kod ve parametreler. Kullanıcının dilinden bağımsızdır.
 *
 * <p>{@link #retryAfter()} dolu hata geçicidir ve istemciye ne kadar sonra yeniden deneyebileceğini söyler; yanıt
 * {@code Retry-After} başlığını taşır: bağımlı servisin devresi açık (503, ADR-0069) ya da istek sınırı doldu (429,
 * ADR-0077).
 */
public abstract sealed class ReservationException extends RuntimeException
        permits BusinessException, ValidationException, ApiCallException, SystemException {

    private static final long serialVersionUID = 1L;

    private final String code;

    // Parametreler mesaja girer ({0}, {1}); null da olabilir. Serileştirilmez: log ve yanıt için yeterli.
    private final transient List<@Nullable Object> args;

    private final @Nullable Duration retryAfter;

    ReservationException(String code, @Nullable Throwable cause, @Nullable Object... args) {
        this(code, cause, null, args);
    }

    ReservationException(
            String code, @Nullable Throwable cause, @Nullable Duration retryAfter, @Nullable Object[] args) {
        super(code, cause);
        this.code = code;
        this.args = Collections.unmodifiableList(Arrays.<@Nullable Object>asList(args.clone()));
        this.retryAfter = retryAfter;
    }

    /** Hata kodu, ör. {@code INV-BUS-0002}. Yanıtta {@code errorCode} olarak döner; çevrilmez. */
    public String code() {
        return code;
    }

    /** Katalogdaki mesajın parametreleri, sırayla {@code {0}}, {@code {1}}, ... */
    public List<@Nullable Object> args() {
        return args;
    }

    /**
     * Ne kadar sonra yeniden denenebileceği: yanıtın {@code Retry-After} başlığı. Yalnızca geçici hatada dolu (açık
     * devre, dolan istek sınırı); başka hatada yok.
     */
    public @Nullable Duration retryAfter() {
        return retryAfter;
    }

    @Override
    public String getMessage() {
        return args.isEmpty() ? code : code + " " + args;
    }
}
