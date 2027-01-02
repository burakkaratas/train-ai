package com.reservation.platform.retention;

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
public record RetentionRule(String table, RetentionPeriod period, String delete) {}
