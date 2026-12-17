package com.reservation.platform.error.catalog;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Dosyadaki mesajların veritabanındaki değişiklikleri (ADR-0026). Gerçekleştirimi: {@link JdbcErrorMessageStore}. */
public interface ErrorMessageStore {

    /** Kodun bu dildeki değişikliği; yoksa boş, dosyadaki mesaj geçerlidir. */
    Optional<String> find(String code, String locale);

    List<ErrorMessageOverride> findAll();

    /** Yoksa ekler, varsa değiştirir. */
    ErrorMessageOverride save(String code, String locale, String message, UUID updatedBy);

    /** Değişikliği siler: kod yeniden dosyadaki mesajı kullanır. Satır yoksa bir şey yapmaz. */
    void delete(String code, String locale);
}
