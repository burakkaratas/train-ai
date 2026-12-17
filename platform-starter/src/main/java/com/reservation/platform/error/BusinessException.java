package com.reservation.platform.error;

import org.jspecify.annotations.Nullable;

/**
 * İş kuralı reddetti: istek biçim olarak doğru, ama sistemin o anki durumunda yapılamaz. Kod tipi {@code BUS}.
 *
 * <p>Hangi iş kuralının reddettiğini {@link Reason} söyler; HTTP durumu ondan gelir. Sebep, hatanın türünü anlatır
 * (bulunamadı, sahibi değil, durum uygun değil); HTTP'yi bilmez:
 *
 * <pre>{@code
 * throw new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", id);
 * }</pre>
 */
public final class BusinessException extends ReservationException {

    private static final long serialVersionUID = 1L;

    private final Reason reason;

    public BusinessException(Reason reason, String code, @Nullable Object... args) {
        super(code, null, args);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    /** İş kuralının hangi türden reddettiği. Yanıttaki HTTP durumu buradan gelir (ADR-0016). */
    public enum Reason {
        /** Kural ihlali; aşağıdakilerin hiçbiri değil, ör. "satış kapandı". HTTP 422. */
        RULE_VIOLATION,
        /** Kaynak yok ya da bu kullanıcı için yok sayılıyor (başkasının taslağı, ADR-0014). HTTP 404. */
        NOT_FOUND,
        /** Kaynak görünüyor ama bu kullanıcı onu yönetemez (sahiplik, ADR-0014). HTTP 403. */
        ACCESS_DENIED,
        /** Kaynağın şu anki durumu buna izin vermiyor, ör. yayınlanmış etkinliği yeniden yayınlamak. HTTP 409. */
        CONFLICT,
        /**
         * İstemcinin koşulu tutmadı: okuduğu sürüm artık güncel değil ({@code If-Match}, ADR-0028). HTTP 412.
         */
        PRECONDITION_FAILED
    }
}
