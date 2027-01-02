package com.reservation.platform.retention;

import com.reservation.platform.outbox.Outbox;

/**
 * Bir tablonun saklama kuralı (ADR-0109). Servis tablo başına bir bean bildirir; zamanı, partileri ve açma kapamayı
 * platform yürütür ({@link RetentionPurge}).
 *
 * <p>Cümle bir partiyi siler ve sildiği ana satırın sayısını döner. Parametreleri:
 *
 * <ul>
 *   <li>{@code :before}: son değişikliği bundan önce olan kayıt silinir.
 *   <li>{@code :idBefore}: bu andan önce üretilmiş UUIDv7'lerin üst sınırı. Kayıt oluşmadan değişemez; birincil anahtardan
 *       süzmek, silinecek kayıt yokken bütün tabloyu okutmaz.
 *   <li>{@code :batch}: partinin en çok satırı.
 * </ul>
 *
 * Bağlı satırlar aynı cümlede silinir ({@code with ... delete}): biri olmadan öbürü kalmaz.
 *
 * @param table logda görünen ad
 * @param period hangi süre
 * @param delete bir partiyi silen cümle
 */
public record RetentionRule(String table, RetentionPeriod period, String delete) {

    /**
     * Durumu sıkıştırılmış bir topic'te yayınlanan tablonun kuralı: silinen her satır için, kimliğiyle, bir silme mesajı
     * (tombstone) da gider. Yoksa Kafka kaydın son olayını süresiz tutardı. Silme ve outbox satırı tek cümlede: biri
     * olmadan öbürü kalmaz.
     *
     * @param delete bir partiyi silen cümle, {@code returning} olmadan; tablonun anahtarı {@code id}
     * @param topic olayları tablonun kimliğiyle anahtarlanmış topic
     */
    public static RetentionRule withTombstones(String table, RetentionPeriod period, String delete, String topic) {
        return new RetentionRule(
                table,
                period,
                "with gone as (" + delete + "\n returning id)\n"
                        + "insert into outbox_event (event_id, topic, message_key, event_type, payload)\n"
                        + "select gen_random_uuid(), '" + topic + "', id::text, '" + Outbox.TOMBSTONE
                        + "', ''::bytea from gone");
    }
}
