package com.reservation.platform.persistence;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Aylık partition'lar ({@code reservation.persistence.partitions.*}, ADR-0052). Tabloyu servisin göçü partition'lı açar;
 * platform ileriki ayları açar ({@link MonthlyPartitions}):
 *
 * <pre>{@code
 * reservation:
 *   persistence:
 *     partitions:
 *       tables:
 *         booking:
 *           months-ahead: 3
 * }</pre>
 *
 * @param tables partition'lı tablolar; yoksa bakım da yok
 * @param interval bakım işinin aralığı (ADR-0044); iş cluster'da tek kopyada çalışır
 */
@ConfigurationProperties("reservation.persistence.partitions")
public record PartitionProperties(
        @DefaultValue Map<String, Table> tables,
        @DefaultValue("1d") Duration interval) {

    /**
     * Bir tablonun ayarı.
     *
     * @param monthsAhead içinde bulunulan aydan sonra kaç ayın partition'ı hazır dursun
     */
    public record Table(@DefaultValue("3") int monthsAhead) {}
}
