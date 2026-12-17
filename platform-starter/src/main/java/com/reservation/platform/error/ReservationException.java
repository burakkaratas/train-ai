package com.reservation.platform.error;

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
 */
public abstract sealed class ReservationException extends RuntimeException
        permits BusinessException, ValidationException, ApiCallException, SystemException {

    private static final long serialVersionUID = 1L;

    private final String code;

    // Parametreler mesaja girer ({0}, {1}); null da olabilir. Serileştirilmez: log ve yanıt için yeterli.
    private final transient List<@Nullable Object> args;

    ReservationException(String code, @Nullable Throwable cause, @Nullable Object... args) {
        super(code, cause);
        this.code = code;
        this.args = Collections.unmodifiableList(Arrays.<@Nullable Object>asList(args.clone()));
    }

    /** Hata kodu, ör. {@code INV-BUS-0002}. Yanıtta {@code errorCode} olarak döner; çevrilmez. */
    public String code() {
        return code;
    }

    /** Katalogdaki mesajın parametreleri, sırayla {@code {0}}, {@code {1}}, ... */
    public List<@Nullable Object> args() {
        return args;
    }

    @Override
    public String getMessage() {
        return args.isEmpty() ? code : code + " " + args;
    }
}
