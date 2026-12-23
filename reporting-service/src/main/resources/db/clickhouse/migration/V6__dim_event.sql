-- Etkinliğin son hali (ADR-0083): kaynağı, saati, durumu. Satırı inventory.catalog'un etkinlik olayları ekler (yayın,
-- erteleme, iptal); ReplacingMergeTree(version) etkinliğin en yüksek sürümünü tutar: geç gelen eski olay yeniyi ezmez.
-- Okuma FINAL ister.
CREATE TABLE IF NOT EXISTS dim_event
(
    provider_id UUID,
    event_id UUID,
    resource_id UUID,
    name String,
    starts_at DateTime64(3, 'UTC'),
    ends_at DateTime64(3, 'UTC'),
    status LowCardinality(String),
    version UInt64,
    changed_at DateTime64(3, 'UTC'),
    message_id UUID
)
ENGINE = ReplacingMergeTree(version)
ORDER BY (provider_id, event_id);
