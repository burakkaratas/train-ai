-- Günlük net gelir (ADR-0083): sağlayıcı, gün (UTC) ve para birimi başına alınan eksi iade edilen.
--
-- Refreshable MV, artımlı değil: fact_payment yalnızca-ekleme değil, tekrarı ReplacingMergeTree birleştirmede siler
-- (ADR-0082). Artımlı MV her INSERT'i ayrı görür: yeniden yayınlanan tahsilat iki kez toplanırdı ve birleştirme MV'nin
-- hedefini düzeltmez. Yenileme her dakika FINAL'lı sorguyu baştan koşar, hedefin içeriğini atomik olarak değiştirir.
-- as_of: yenilemenin gördüğü PAYMENT su seviyesi (rapor bununla "veri şu ana kadarki ödemelerle" der).
CREATE TABLE IF NOT EXISTS revenue_daily
(
    provider_id UUID,
    day Date,
    currency LowCardinality(String),
    net Decimal(18, 2),
    captured UInt64,
    refunded UInt64,
    as_of Nullable(DateTime64(3, 'UTC'))
)
ENGINE = MergeTree
ORDER BY (provider_id, day, currency);

CREATE MATERIALIZED VIEW IF NOT EXISTS revenue_daily_refresh
REFRESH EVERY 1 MINUTE
TO revenue_daily
DEFINER = CURRENT_USER SQL SECURITY DEFINER
AS SELECT
    provider_id,
    toDate(occurred_at) AS day,
    currency,
    sum(signed_amount) AS net,
    countIf(outcome = 'CAPTURED') AS captured,
    countIf(outcome = 'REFUNDED') AS refunded,
    (SELECT max(occurred_at) FROM ingest_watermark WHERE source = 'PAYMENT') AS as_of
FROM fact_payment FINAL
WHERE outcome IN ('CAPTURED', 'REFUNDED')
GROUP BY provider_id, day, currency;
