-- Satır politikası (ADR-0084): ikinci savunma hattı. Asıl kontrol reporting-service'in kapsamı (ReportScope, ADR-0081);
-- uygulama süzgeci unutsa da salt okur kullanıcı başka sağlayıcının satırını görmez.
--
-- Her tabloya iki politika:
--   *_readers  PERMISSIVE, USING 1: tabloyu okuyan kullanıcılar. users_without_row_policies_can_read_rows = false
--              (infra/clickhouse/config.xml): burada anılmayan kullanıcı satır görmez. Şemanın sahibi de anılır:
--              MV'ler onun yetkisiyle okur (V8-V10, SQL SECURITY DEFINER), anılmasaydı boş hesaplarlardı.
--   *_scope    RESTRICTIVE, yalnızca reporting_ro: sorgunun kapsamı SQL_provider ayarından ('all' ya da sağlayıcının
--              kimliği). Ayarsız sorgu UNKNOWN_SETTING ile düşer; bozuk değer hiçbir satıra uymaz (toUUIDOrZero).
-- MV hedefleri (revenue_daily, occupancy_event, funnel_daily) kaynaklarının politikasını devralmaz: kendi politikaları
-- var. Su seviyesi (ingest_watermark) sağlayıcı taşımaz, politikasız: herkese açık.

CREATE ROW POLICY IF NOT EXISTS booking_current_readers ON booking_current
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS booking_current_scope ON booking_current
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;

CREATE ROW POLICY IF NOT EXISTS fact_booking_status_change_readers ON fact_booking_status_change
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS fact_booking_status_change_scope ON fact_booking_status_change
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;

CREATE ROW POLICY IF NOT EXISTS fact_payment_readers ON fact_payment
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS fact_payment_scope ON fact_payment
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;

CREATE ROW POLICY IF NOT EXISTS dim_resource_section_readers ON dim_resource_section
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS dim_resource_section_scope ON dim_resource_section
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;

CREATE ROW POLICY IF NOT EXISTS dim_event_readers ON dim_event
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS dim_event_scope ON dim_event
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;

CREATE ROW POLICY IF NOT EXISTS fact_sale_readers ON fact_sale
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS fact_sale_scope ON fact_sale
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;

CREATE ROW POLICY IF NOT EXISTS revenue_daily_readers ON revenue_daily
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS revenue_daily_scope ON revenue_daily
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;

CREATE ROW POLICY IF NOT EXISTS occupancy_event_readers ON occupancy_event
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS occupancy_event_scope ON occupancy_event
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;

CREATE ROW POLICY IF NOT EXISTS funnel_daily_readers ON funnel_daily
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS funnel_daily_scope ON funnel_daily
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;
