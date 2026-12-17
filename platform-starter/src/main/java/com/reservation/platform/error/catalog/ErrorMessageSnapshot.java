package com.reservation.platform.error.catalog;

import java.util.Map;
import java.util.stream.Collectors;

/**
 * Hata yanıtlarına yetecek kadarıyla tablonun kopyası: (kod, dil) → mesaj. Servis belleğindeki önbellek
 * ({@link CachingErrorMessageStore}, L1) kopyasını buradan yükler.
 *
 * <ul>
 *   <li>Redis varsa: servis kopyaları arasında paylaşılan kopya, L2 ({@link RedisErrorMessageSnapshot}, ADR-0030).
 *   <li>Yoksa: doğrudan tablo ({@link #of}).
 * </ul>
 */
public interface ErrorMessageSnapshot {

    Map<MessageKey, String> load();

    /**
     * Tablo değişti: paylaşılan kopya geçersiz, aynı servisin öbür kopyaları da haberdar edilmeli. Bu kopyanın kendi
     * belleğindeki önbelleği çağıran atar.
     */
    void changed();

    /** Paylaşılan kopya yok: her yükleme tabloyu okur, değişikliği duyuracak kimse yok. */
    static ErrorMessageSnapshot of(ErrorMessageStore table) {
        return new ErrorMessageSnapshot() {
            @Override
            public Map<MessageKey, String> load() {
                return messagesOf(table);
            }

            @Override
            public void changed() {}
        };
    }

    /** Tablonun satırları, hata yanıtının gerektirdiği biçimde. */
    static Map<MessageKey, String> messagesOf(ErrorMessageStore table) {
        return table.findAll().stream()
                .collect(Collectors.toUnmodifiableMap(
                        override -> new MessageKey(override.code(), override.locale()), ErrorMessageOverride::message));
    }
}
