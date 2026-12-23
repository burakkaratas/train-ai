-- Tüketicinin su seviyesi (ADR-0082): her kaynağın (booking, payment) okuma modeline yazılmış en yeni olayının anı.
-- Raporların asOf'u buradan: "veri şu ana kadarki olaylarla". Her toplu yazma kaynağın satırını ekler;
-- ReplacingMergeTree(occurred_at) kaynak başına en yenisini tutar, max() birleşmeden önce de doğru.
CREATE TABLE IF NOT EXISTS ingest_watermark
(
    source LowCardinality(String),
    occurred_at DateTime64(3, 'UTC'),
    written_at DateTime64(3, 'UTC') DEFAULT now64(3)
)
ENGINE = ReplacingMergeTree(occurred_at)
ORDER BY source;
