package com.reservation.platform.error.admin;

import com.reservation.platform.error.catalog.ErrorMessageOverride;
import java.time.Instant;
import java.util.UUID;

/** Veritabanındaki bir mesaj değişikliği. */
record ErrorMessageResponse(String code, String locale, String message, Instant updatedAt, UUID updatedBy) {

    static ErrorMessageResponse from(ErrorMessageOverride override) {
        return new ErrorMessageResponse(
                override.code(), override.locale(), override.message(), override.updatedAt(), override.updatedBy());
    }
}
