-- Ödemenin her sonucu (ADR-0082): günlük net gelirin ve ret nedenlerinin kaynağı. Satırı payment.events'in her olayı
-- ekler. signed_amount gelirin işaretli tutarı: alındı +tutar, iade -tutar, ret ve ulaşılamadı 0. Para birimleri
-- toplanmaz (raporlar para birimine göre ayırır).
--
-- Tekilleştirme durum değişikliğiyle (payment_id, version): payment tekrar gelen ödeme isteğinde sonucu yeni bir olay
-- kimliğiyle yeniden yayınlar, ama aynı sürüm ve aynı anla (durumun değiştiği an). Anahtar olay kimliğiyle bitseydi
-- aynı tahsilat iki kez sayılırdı. message_id yalnızca iz için.
CREATE TABLE IF NOT EXISTS fact_payment
(
    provider_id UUID,
    occurred_at DateTime64(3, 'UTC'),
    payment_id UUID,
    version UInt64,
    booking_id UUID,
    outcome LowCardinality(String),
    amount Decimal(12, 2),
    signed_amount Decimal(12, 2),
    currency LowCardinality(String),
    decline_reason LowCardinality(Nullable(String)),
    message_id UUID
)
ENGINE = ReplacingMergeTree
PARTITION BY toYYYYMM(occurred_at)
ORDER BY (provider_id, occurred_at, payment_id, version);
