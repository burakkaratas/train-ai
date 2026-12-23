-- Kaynağın bölümleri ve kapasiteleri (ADR-0083): doluluğun paydası. Satırı inventory.catalog'un RESOURCE_DEFINED
-- olayı ekler, bölüm başına bir satır. Kaynak tanımlandıktan sonra değişmez; tekrar gelen olay aynı anahtara düşer.
-- numbered: numaralı bölüm (slot), değilse ayakta (adet).
CREATE TABLE IF NOT EXISTS dim_resource_section
(
    provider_id UUID,
    resource_id UUID,
    section String,
    capacity UInt32,
    numbered Bool,
    defined_at DateTime64(3, 'UTC'),
    message_id UUID
)
ENGINE = ReplacingMergeTree
ORDER BY (provider_id, resource_id, section);
