package com.reservation.platform.retention;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.time.LocalTime;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Saklama süreleri (ADR-0109), {@code reservation.retention}.
 *
 * <p>Yasal alt sınırın altındaki değer uygulamayı açtırmaz: silme geri alınamaz, yazım hatası (10 yerine 1) bütün kaydı
 * götürürdü.
 *
 * @param enabled silme açık mı; varsayılan kapalı, süreleri bir hukukçu onaylayınca açılır
 * @param businessRecordYears ticari kayıt, son değişikliğinin takvim yılı bittikten sonra kaç yıl; en az 10
 * @param deletionRequestYears silme isteğinin kaydı, tamamlandığı takvim yılı bittikten sonra kaç yıl; en az 3
 * @param at işin her gün çalıştığı saat (UTC)
 */
@ConfigurationProperties("reservation.retention")
public record RetentionProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("10") int businessRecordYears,
        @DefaultValue("3") int deletionRequestYears,
        @DefaultValue("02:30") LocalTime at) {

    static final int MINIMUM_BUSINESS_RECORD_YEARS = 10;
    static final int MINIMUM_DELETION_REQUEST_YEARS = 3;

    public RetentionProperties {
        atLeast("business-record-years", businessRecordYears, MINIMUM_BUSINESS_RECORD_YEARS);
        atLeast("deletion-request-years", deletionRequestYears, MINIMUM_DELETION_REQUEST_YEARS);
    }

    int years(RetentionPeriod period) {
        return switch (period) {
            case BUSINESS_RECORD -> businessRecordYears;
            case DELETION_REQUEST -> deletionRequestYears;
        };
    }

    private static void atLeast(String property, int years, int minimum) {
        if (years < minimum) {
            throw new SystemException(
                    PlatformErrorCodes.CONFIGURATION_INVALID, null, "reservation.retention." + property, years);
        }
    }
}
