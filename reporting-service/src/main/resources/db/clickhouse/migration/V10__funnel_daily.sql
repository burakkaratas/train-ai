-- Dönüşüm hunisi (ADR-0083): sağlayıcı, gün (UTC) ve durum başına o duruma geçen rezervasyonlar.
--
-- Artımlı MV, çünkü toplama tekrara dayanıklı: uniqExact aynı rezervasyonu kaç kez görürse görsün bir sayar.
-- fact_booking_status_change'e yeniden gelen olay (aynı rezervasyon, aynı durum) hedefte yeni bir kısmi durum yazar
-- ama birleşince sayı değişmez. Toplam (sum) tekrara dayanıklı olmadığı için gelir refreshable MV'de (V8).
-- MV yalnızca kurulduktan sonraki INSERT'leri görür; tablo boşken kurulur (göç), geçmiş yok.
-- DEFINER: MV şemanın sahibinin yetkisiyle çalışır. Yan tümce yazılmazsa ClickHouse 26.8 ekleyenin yetkisini istiyor
-- (reporting_ingest'ten fact_booking_status_change'e SELECT: "while pushing to view"); booking olaylarının yazımı
-- durur. Ingest kullanıcısı yalnızca INSERT'le kalır (ADR-0079). Refreshable MV'lerde (V8, V9) de aynı yan tümce: yenileme
-- kimin yetkisiyle koştuğu açık olsun.
CREATE TABLE IF NOT EXISTS funnel_daily
(
    provider_id UUID,
    day Date,
    status LowCardinality(String),
    bookings AggregateFunction(uniqExact, UUID)
)
ENGINE = AggregatingMergeTree
ORDER BY (provider_id, day, status);

CREATE MATERIALIZED VIEW IF NOT EXISTS funnel_daily_insert
TO funnel_daily
DEFINER = CURRENT_USER SQL SECURITY DEFINER
AS SELECT
    provider_id,
    toDate(occurred_at) AS day,
    status,
    uniqExactState(booking_id) AS bookings
FROM fact_booking_status_change
GROUP BY provider_id, day, status;
