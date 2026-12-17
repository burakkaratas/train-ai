package com.reservation.platform.error.catalog;

import java.text.MessageFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

/**
 * Katalog zincirinin veritabanı katmanı (ADR-0026): önce {@code error_message} tablosundaki değişiklik, yoksa
 * dosyadaki mesaj ({@link ClasspathErrorCatalog}). Her dil için ayrı: İngilizce değişiklik yoksa İngilizce dosya,
 * o da yoksa varsayılan dilin önce değişikliği, sonra dosyası.
 *
 * <p>Tablo yalnızca değişiklikleri tutar; asıl kaynak dosyadır ve build sırasında denetlenir ({@code ErrorCatalogTest}).
 *
 * <p><b>Hata yanıtı hiçbir zaman başarısız olmaz.</b> Veritabanına ulaşılamazsa ya da satırdaki mesaj geçerli bir
 * {@code MessageFormat} değilse dosyadaki mesaj kullanılır ve uyarı loglanır. Tuzak: ulaşılamayan bir veritabanı
 * bağlantı havuzunun bekleme süresi kadar (Hikari'de varsayılan 30 saniye) hata yanıtını geciktirir. Serviste
 * {@code store} önbelleklidir ({@link CachingErrorMessageStore}, ADR-0027): veritabanı yalnızca ilk yüklemede beklenir,
 * sonraki yenilemeler arka plandadır.
 */
public final class DatabaseErrorCatalog extends AbstractErrorCatalog {

    private static final Logger LOG = LoggerFactory.getLogger(DatabaseErrorCatalog.class);

    private final ClasspathErrorCatalog files;
    private final ErrorMessageStore store;

    public DatabaseErrorCatalog(ClasspathErrorCatalog files, ErrorMessageStore store, Locale defaultLocale) {
        super(defaultLocale);
        this.files = files;
        this.store = store;
    }

    /** Dosya katmanı: yönetici bir mesajı değiştirirken dosyadaki mesajla karşılaştırılır. */
    public ClasspathErrorCatalog files() {
        return files;
    }

    @Override
    protected Optional<String> exact(String key, List<@Nullable Object> args, Locale locale) {
        return override(key, args, locale).or(() -> files.exact(key, args, locale));
    }

    private Optional<String> override(String key, List<@Nullable Object> args, Locale locale) {
        Optional<String> pattern;
        try {
            pattern = store.find(key, locale.getLanguage());
        } catch (DataAccessException exception) {
            LOG.warn("Error catalog database is unavailable, using the files: {}", exception.getMessage());
            return Optional.empty();
        }
        return pattern.flatMap(message -> {
            try {
                return Optional.of(new MessageFormat(message, locale).format(args.toArray()));
            } catch (IllegalArgumentException exception) {
                LOG.warn("Error catalog database has an invalid {} message for {}, using the files", locale, key);
                return Optional.empty();
            }
        });
    }
}
