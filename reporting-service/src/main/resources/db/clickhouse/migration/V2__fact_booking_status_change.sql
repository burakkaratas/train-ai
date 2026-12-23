-- Rezervasyonun her durum değişikliği (ADR-0082): dönüşüm hunisinin kaynağı (açıldı, ödeme istendi, onaylandı; dallar
-- süresi doldu, ödenemedi). Satırı booking.events'in her olayı ekler; olay değişikliğin sonucunu (status) ve
-- rezervasyonun sürümünü taşır. Açılış sürüm 1; ödeme reddedilip yeniden açılan rezervasyonun PENDING_PAYMENT'ı daha
-- yüksek sürümdür.
--
-- Tekilleştirme durum değişikliğiyle: aynı rezervasyonun aynı sürümü aynı andadır (booking olayı bir kez yazar, outbox
-- yeniden gönderirse aynı anla). ReplacingMergeTree anahtarı aynı satırların birini tutar; birleşmeden önce okuma FINAL
-- ya da uniq ister. message_id olayın kimliği (BookingEvent.eventId); anahtarda değil, yalnızca iz için.
-- PARTITION BY ay: aynı satırın kopyaları aynı aya düşer (aynı occurred_at), FINAL partition içinde birleştirir.
CREATE TABLE IF NOT EXISTS fact_booking_status_change
(
    provider_id UUID,
    occurred_at DateTime64(3, 'UTC'),
    booking_id UUID,
    version UInt64,
    status LowCardinality(String),
    allocation LowCardinality(String),
    message_id UUID
)
ENGINE = ReplacingMergeTree
PARTITION BY toYYYYMM(occurred_at)
ORDER BY (provider_id, occurred_at, booking_id, version);
