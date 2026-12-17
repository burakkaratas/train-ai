package com.reservation.platform.error.catalog;

import java.time.Instant;
import java.util.UUID;

/**
 * Veritabanında, dosyadaki mesajın yerine geçen bir mesaj ({@code error_message} tablosunun bir satırı, ADR-0026).
 *
 * @param code hata kodu ya da başka bir katalog anahtarı ({@code problem.title.404})
 * @param locale dilin kodu: {@code tr}, {@code en}
 * @param message Java {@code MessageFormat} biçiminde, dosyadakiyle aynı kurallarla (kesme işareti iki kez)
 * @param updatedAt son değişiklik
 * @param updatedBy değiştiren yöneticinin kimliği (token'daki {@code sub})
 */
public record ErrorMessageOverride(String code, String locale, String message, Instant updatedAt, UUID updatedBy) {}
