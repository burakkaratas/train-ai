package com.reservation.platform.outbox;

import org.apache.avro.specific.SpecificRecord;

/**
 * Yayınlanacak olayın kaydı (ADR-0075). Olay çağıranın işlemine yazılır; işlem commit edilince yayınlayıcı Kafka'ya
 * gönderir. İşlem yoksa çağrı reddedilir: işlemsiz yazılan olay durumla birlikte geri alınamaz, outbox'ın anlamı kalmaz.
 */
public interface Outbox {

    /**
     * Silme satırının {@code event_type}'ı: yükü boştur, yayınlayıcı anahtarı boş değerle (tombstone) gönderir. Kafka
     * sıkıştırırken anahtarın eski olaylarını siler. Olay sınıfları {@code com.reservation.events} paketinde, bu adla
     * karışmaz. Satırı {@link com.reservation.platform.retention.RetentionRule#withTombstones} yazar.
     */
    String TOMBSTONE = "tombstone";

    /**
     * Olayı çağıranın işlemine yazar.
     *
     * @param topic olayın topic'i
     * @param key Kafka anahtarı; aynı anahtarın olayları yazıldıkları sırayla gönderilir
     * @param event Avro olayı; {@code eventId} alanı olmalı
     * @throws com.reservation.platform.error.SystemException etkin bir işlem yoksa
     *     ({@value com.reservation.platform.error.PlatformErrorCodes#OUTBOX_WITHOUT_TRANSACTION})
     */
    void add(String topic, String key, SpecificRecord event);
}
