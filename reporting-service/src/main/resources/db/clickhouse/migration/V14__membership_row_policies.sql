-- Üyelik tablolarının satır politikaları (ADR-0107); iki politikanın anlamı V11'de.

CREATE ROW POLICY IF NOT EXISTS membership_current_readers ON membership_current
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS membership_current_scope ON membership_current
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;

CREATE ROW POLICY IF NOT EXISTS fact_membership_payment_readers ON fact_membership_payment
AS PERMISSIVE FOR SELECT USING 1
TO admin, reporting_owner, reporting_ro, grafana_ro;

CREATE ROW POLICY IF NOT EXISTS fact_membership_payment_scope ON fact_membership_payment
AS RESTRICTIVE FOR SELECT
USING getSetting('SQL_provider') = 'all' OR provider_id = toUUIDOrZero(getSetting('SQL_provider'))
TO reporting_ro;
