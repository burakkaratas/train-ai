package com.reservation.platform.retention;

/** Kaydın saklama süresinin türü (ADR-0109); yıl sayısı {@link RetentionProperties}'ten. */
public enum RetentionPeriod {
    /** Ticari kayıt: rezervasyon, ödeme, satış, üyelik (TTK m.82/5). */
    BUSINESS_RECORD,
    /** Silme isteğinin kaydı (Yönetmelik m.7/3). */
    DELETION_REQUEST
}
