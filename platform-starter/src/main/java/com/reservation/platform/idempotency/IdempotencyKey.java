package com.reservation.platform.idempotency;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.ValidationException;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * İstemcinin bir isteğe verdiği anahtar (ADR-0047), {@code Idempotency-Key} başlığından. Aynı anahtarla tekrarlanan
 * istek işi yeniden yapmaz, ilk isteğin sonucunu alır. İstemci her yeni istek için yeni bir anahtar üretir (UUID).
 *
 * <p>Başlık zorunlu: yoksa ya da 1-255 görünür ASCII karakter değilse 400 ({@code PLT-VAL-0011}).
 */
public record IdempotencyKey(String value) {

    /** Başlığın adı (IETF taslağı draft-ietf-httpapi-idempotency-key-header). */
    public static final String HEADER = "Idempotency-Key";

    private static final Pattern FORMAT = Pattern.compile("[\\x21-\\x7E]{1,255}");

    public IdempotencyKey {
        if (!FORMAT.matcher(value).matches()) {
            throw invalid();
        }
    }

    /** Başlığın değeri; başlık yoksa {@code null}. */
    public static IdempotencyKey fromHeader(@Nullable String header) {
        if (header == null) {
            throw invalid();
        }
        return new IdempotencyKey(header.strip());
    }

    private static ValidationException invalid() {
        return new ValidationException(PlatformErrorCodes.IDEMPOTENCY_KEY_INVALID);
    }
}
