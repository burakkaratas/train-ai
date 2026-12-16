/**
 * Hata kataloğu (ADR-0016): hata kodunu kullanıcıya gösterilecek mesaja çevirir. Zincir, katman katman:
 *
 * <ul>
 *   <li>{@link com.ticketing.platform.error.catalog.ClasspathErrorCatalog}: classpath'teki {@code errors/*.properties}
 *       dosyaları, her dil ayrı (ADR-0017). Asıl kaynak; build sırasında denetlenir.
 *   <li>{@link com.ticketing.platform.error.catalog.DatabaseErrorCatalog}: veritabanı olan serviste, dosyanın önünde
 *       {@code error_message} tablosundaki değişiklikler; deploy etmeden mesaj değiştirmek için (ADR-0026).
 *   <li>{@link com.ticketing.platform.error.catalog.CachingErrorMessageStore}: tablonun servis belleğindeki kopyası
 *       (Caffeine); hata yanıtı tabloya gitmez, kopya arka planda yenilenir (ADR-0027).
 * </ul>
 *
 * <p>Servisler arası önbellek (Redis) ve başka kopyalardaki değişikliğin anında görünmesi step-04'te gelir.
 */
@NullMarked
package com.ticketing.platform.error.catalog;

import org.jspecify.annotations.NullMarked;
