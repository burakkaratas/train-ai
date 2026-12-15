package com.ticketing.platform.error.catalog;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Hata kodundan kullanıcı mesajı: {@code EVT-BUS-0002} + {@code [PUBLISHED]} → "Sadece taslak etkinlik yayınlanabilir;
 * etkinliğin durumu: PUBLISHED".
 *
 * <p>Katalogda olmayan kod hata vermez: {@link #message} mesaj olarak kodun kendisini döner ve bir uyarı loglar.
 * Kullanıcı asla boş mesaj ya da stack trace görmez. Kodun katalogda olduğunu zaten build sırasında
 * {@code ErrorCatalogTest} denetler.
 */
public interface ErrorCatalog {

    /** Anahtarın mesajı; katalogda yoksa boş. */
    Optional<String> find(String key, List<@Nullable Object> args);

    /** Kodun mesajı; katalogda yoksa kodun kendisi. */
    String message(String code, List<@Nullable Object> args);
}
