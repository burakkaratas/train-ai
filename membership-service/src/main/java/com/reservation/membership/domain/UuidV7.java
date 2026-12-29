package com.reservation.membership.domain;

import java.security.SecureRandom;
import java.util.UUID;

/**
 * RFC 9562 UUID sürüm 7: ilk 48 bit Unix zamanı (milisaniye), kalanı rastgele.
 *
 * <pre>
 *  0                   1                   2                   3
 *  0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
 * |                      unix_ts_ms (48 bit)                      |
 * |       unix_ts_ms              |  ver  |    rand_a (12 bit)    |
 * |var|                     rand_b (62 bit)                       |
 * |                            rand_b                             |
 * </pre>
 *
 * <p>Neden v7: v4 ({@code UUID.randomUUID()}) tamamen rastgele olduğu için veritabanı indeksine dağınık yazılır.
 * v7 zamanla arttığı için yeni kayıtlar indeksin sonuna eklenir ve listeleme için doğal bir sıra (cursor) sağlar.
 *
 * <p>YENİ: JDK 26 aynı işi {@code UUID.ofEpochMillis(long)} ile yapar (JDK-8334015). Java 25 LTS'de bu metot yok;
 * JDK 26+'ya geçince bu sınıf silinebilir.
 */
public final class UuidV7 {

    private static final SecureRandom RANDOM = new SecureRandom();

    private UuidV7() {}

    public static UUID generate(long epochMillis) {
        long mostSigBits = ((epochMillis & 0xFFFF_FFFF_FFFFL) << 16) // 48 bit zaman
                | 0x7000L // sürüm: 7
                | (RANDOM.nextInt() & 0x0FFFL); // 12 bit rastgele
        long leastSigBits = (RANDOM.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL) // 62 bit rastgele
                | 0x8000_0000_0000_0000L; // varyant: 10 (RFC 9562)
        return new UUID(mostSigBits, leastSigBits);
    }

    /** UUID v7'nin içindeki zaman damgası (milisaniye). */
    public static long epochMillis(UUID uuid) {
        return uuid.getMostSignificantBits() >>> 16;
    }
}
