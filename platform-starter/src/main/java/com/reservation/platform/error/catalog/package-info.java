/**
 * Hata kataloğu (ADR-0016): hata kodunu kullanıcıya gösterilecek mesaja çevirir. Zincir, katman katman:
 *
 * <ul>
 *   <li>{@link com.reservation.platform.error.catalog.ClasspathErrorCatalog}: classpath'teki {@code errors/*.properties}
 *       dosyaları, her dil ayrı (ADR-0017). Asıl kaynak; build sırasında denetlenir.
 *   <li>{@link com.reservation.platform.error.catalog.DatabaseErrorCatalog}: veritabanı olan serviste, dosyanın önünde
 *       {@code error_message} tablosundaki değişiklikler; deploy etmeden mesaj değiştirmek için (ADR-0026).
 *   <li>{@link com.reservation.platform.error.catalog.CachingErrorMessageStore}: tablonun servis belleğindeki kopyası
 *       (Caffeine, L1); hata yanıtı tabloya gitmez, kopya arka planda yenilenir (ADR-0027).
 *   <li>{@link com.reservation.platform.error.catalog.RedisErrorMessageSnapshot}: Redis'li serviste, kopyanın servis
 *       kopyaları arasında paylaşılanı (L2); değişiklik pub/sub ile duyurulur, öbür kopyalar hemen görür
 *       ({@link com.reservation.platform.error.catalog.RedisErrorMessageListener}, ADR-0030).
 * </ul>
 */
@NullMarked
package com.reservation.platform.error.catalog;

import org.jspecify.annotations.NullMarked;
