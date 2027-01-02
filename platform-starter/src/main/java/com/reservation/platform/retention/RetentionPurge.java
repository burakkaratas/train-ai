package com.reservation.platform.retention;

import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Saklama süresi dolan kayıtları siler (ADR-0109): servisin her {@link RetentionRule}'u için partiler hâlinde, her parti
 * kendi işleminde. Yarım kalan tur ertesi gün kaldığı yerden sürer.
 */
public final class RetentionPurge {

    /**
     * Takvim yılının sınırı Türkiye saatiyle. UTC ile 1 Ocak 00:00-03:00 arasında oluşan kayıt önceki yıla sayılır, bir
     * yıl erken silinirdi.
     */
    static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");

    static final int BATCH = 1000;

    private static final Logger LOG = LoggerFactory.getLogger(RetentionPurge.class);

    private final JdbcClient jdbc;
    private final RetentionProperties properties;
    private final List<RetentionRule> rules;
    private final Clock clock;

    public RetentionPurge(JdbcClient jdbc, RetentionProperties properties, List<RetentionRule> rules, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.rules = List.copyOf(rules);
        this.clock = clock;
    }

    /** Silme açıksa bütün kuralları uygular; silinen ana satırların sayısı. */
    public int purge() {
        return properties.enabled() ? rules.stream().mapToInt(this::purge).sum() : 0;
    }

    private int purge(RetentionRule rule) {
        Instant before = cutoff(clock.instant(), properties.years(rule.period()));
        int total = 0;
        int deleted;
        do {
            deleted = jdbc.sql(rule.delete())
                    .param("before", before.atOffset(ZoneOffset.UTC))
                    .param("idBefore", lowestIdAt(before))
                    .param("batch", BATCH)
                    .update();
            total += deleted;
        } while (deleted == BATCH);
        if (total > 0) {
            LogEvents.event(LOG.atInfo(), "retention.purge", EventOutcome.SUCCESS)
                    .addKeyValue("table", rule.table())
                    .addKeyValue("purged", total)
                    .log("Records past their retention period purged");
        }
        return total;
    }

    /**
     * Süre, kaydın son değiştiği takvim yılının bitişinden sayılır (TTK m.82/6): 2026'nın kaydı on yıl sonra, 1 Ocak
     * 2037'de silinebilir. O gün sınır 1 Ocak 2027'dir.
     */
    static Instant cutoff(Instant now, int years) {
        return LocalDate.of(now.atZone(ZONE).getYear() - years, 1, 1)
                .atStartOfDay(ZONE)
                .toInstant();
    }

    /** O milisaniyenin en küçük UUIDv7'si; öncesinde üretilen her kimlik bundan küçük. */
    private static UUID lowestIdAt(Instant moment) {
        return new UUID(moment.toEpochMilli() << 16, 0L);
    }
}
