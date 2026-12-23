-- Rezervasyonların son durumu (ADR-0078, ADR-0081): rezervasyon listesi, süre aşımı ve doluluk raporlarının kaynağı.
-- Satırları olaylar yazar (step-14.5): her olay rezervasyonun bütün satırını ekler, ReplacingMergeTree aynı anahtarın
-- (provider_id, booking_id) en yüksek version'lı satırını tutar. Eski sürümler arka plandaki birleştirmede silinir; o
-- zamana kadar okuma FINAL ister, yoksa bir rezervasyon her sürümüyle bir kez daha sayılır.
-- ORDER BY'ın başında provider_id: sağlayıcının raporu yalnızca kendi aralığını okur. Müşteri yok (kişisel veri girmez).
CREATE TABLE IF NOT EXISTS booking_current
(
    provider_id UUID,
    booking_id UUID,
    status LowCardinality(String),
    allocation LowCardinality(String),
    event_id Nullable(UUID),
    section Nullable(String),
    resource_id Nullable(UUID),
    amount Decimal(12, 2),
    currency LowCardinality(String),
    created_at DateTime64(3, 'UTC'),
    expires_at DateTime64(3, 'UTC'),
    updated_at DateTime64(3, 'UTC'),
    version UInt64
)
ENGINE = ReplacingMergeTree(version)
ORDER BY (provider_id, booking_id);
