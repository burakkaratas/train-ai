-- Etkinlik ve bölüm başına doluluk (ADR-0083): satılan / kapasite, yalnızca yayınlanmış etkinlikler.
--
-- Refreshable MV: üç tablonun birleştirmesi (dim_event, dim_resource_section, fact_sale). Artımlı MV yalnızca soldaki
-- tabloya eklemede tetiklenir; etkinlik iptal edilince ya da saati değişince (dim_event'e yeni sürüm) hedef
-- güncellenmez, bayat kalırdı. Yenileme her dakika baştan hesaplar.
-- as_of: yenilemenin gördüğü SALE ve CATALOG su seviyelerinin küçüğü; biri hiç yoksa boş.
CREATE TABLE IF NOT EXISTS occupancy_event
(
    provider_id UUID,
    event_id UUID,
    resource_id UUID,
    starts_at DateTime64(3, 'UTC'),
    section String,
    numbered Bool,
    capacity UInt32,
    sold UInt64,
    as_of Nullable(DateTime64(3, 'UTC'))
)
ENGINE = MergeTree
ORDER BY (provider_id, event_id, section);

CREATE MATERIALIZED VIEW IF NOT EXISTS occupancy_event_refresh
REFRESH EVERY 1 MINUTE
TO occupancy_event
DEFINER = CURRENT_USER SQL SECURITY DEFINER
AS SELECT
    e.provider_id AS provider_id,
    e.event_id AS event_id,
    e.resource_id AS resource_id,
    e.starts_at AS starts_at,
    r.section AS section,
    r.numbered AS numbered,
    r.capacity AS capacity,
    s.sold AS sold,
    least(
        (SELECT max(occurred_at) FROM ingest_watermark WHERE source = 'SALE'),
        (SELECT max(occurred_at) FROM ingest_watermark WHERE source = 'CATALOG')) AS as_of
FROM (SELECT provider_id, event_id, resource_id, starts_at FROM dim_event FINAL WHERE status = 'PUBLISHED') AS e
INNER JOIN (SELECT provider_id, resource_id, section, numbered, capacity FROM dim_resource_section FINAL) AS r
    ON r.provider_id = e.provider_id AND r.resource_id = e.resource_id
LEFT JOIN
(
    SELECT provider_id, assumeNotNull(event_id) AS event_id, section, sum(units) AS sold
    FROM fact_sale FINAL
    WHERE event_id IS NOT NULL
    GROUP BY provider_id, event_id, section
) AS s ON s.provider_id = e.provider_id AND s.event_id = e.event_id AND s.section = r.section;
