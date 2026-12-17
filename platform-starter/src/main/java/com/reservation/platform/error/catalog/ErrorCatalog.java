package com.reservation.platform.error.catalog;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Hata kodundan kullanıcı mesajı, istenen dilde: {@code INV-BUS-0002} + {@code [PUBLISHED]} + {@code en} → "Only a
 * draft event can be published; the event is PUBLISHED".
 *
 * <p>Güvenli düşüş (ADR-0017): istenen dil → varsayılan dil → kodun kendisi. Kullanıcı asla boş mesaj ya da stack
 * trace görmez. Her düşüş bir uyarı loglar; build sırasında {@code ErrorCatalogTest} her kodun her dilde mesajı
 * olduğunu zaten denetler, bu yüzden düşüş çalışma anında beklenmez.
 *
 * <p>Dil parametre olarak verilir, istekten okunmaz: istek dışındaki mesajlar (ör. notification-service'in
 * e-postaları) da aynı kataloğu kullanır.
 */
public interface ErrorCatalog {

    /** Anahtarın istenen dildeki, yoksa varsayılan dildeki mesajı; ikisinde de yoksa boş. */
    Optional<String> find(String key, List<@Nullable Object> args, Locale locale);

    /** Kodun mesajı; katalogda hiç yoksa kodun kendisi. */
    String message(String code, List<@Nullable Object> args, Locale locale);
}
