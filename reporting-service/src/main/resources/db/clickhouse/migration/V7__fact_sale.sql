-- Satılan (ADR-0083): doluluğun payı. Satırı inventory.events'in SOLD olayı ekler: slot ve adette bölüm başına bir
-- satır (units), aralıkta bir satır (section boş, range_start ve range_end dolu). Bir rezervasyon en çok bir kez
-- satılır; yeniden yayınlanan satış aynı anahtara (provider_id, booking_id, section) düşer.
CREATE TABLE IF NOT EXISTS fact_sale
(
    provider_id UUID,
    booking_id UUID,
    section String,
    sold_at DateTime64(3, 'UTC'),
    allocation LowCardinality(String),
    event_id Nullable(UUID),
    resource_id Nullable(UUID),
    units UInt32,
    range_start Nullable(DateTime64(3, 'UTC')),
    range_end Nullable(DateTime64(3, 'UTC')),
    message_id UUID
)
ENGINE = ReplacingMergeTree
ORDER BY (provider_id, booking_id, section);
