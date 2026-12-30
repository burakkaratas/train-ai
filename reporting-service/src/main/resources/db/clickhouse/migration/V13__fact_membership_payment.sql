-- Alınan üyelik ücretleri (ADR-0107): plan gelirinin kaynağı. fact_payment'tan ayrı tablo: rezervasyon geliri raporu üyelik
-- ücretini hiç görmez, süzgeci unutan bir sorgu da ikisini toplayamaz. Yalnızca alınan ücret yazılır: ret raporda yok,
-- üyelik ücretinin iadesi yok (ADR-0104).
--
-- Tekilleştirme ödemeyle: payment aynı sonucu yeni bir olay kimliğiyle ama aynı anla yeniden yayınlayabilir (V3 gibi).
CREATE TABLE IF NOT EXISTS fact_membership_payment
(
    provider_id UUID,
    occurred_at DateTime64(3, 'UTC'),
    payment_id UUID,
    membership_id UUID,
    period UInt32,
    amount Decimal(12, 2),
    currency LowCardinality(String),
    message_id UUID
)
ENGINE = ReplacingMergeTree
PARTITION BY toYYYYMM(occurred_at)
ORDER BY (provider_id, occurred_at, payment_id);
