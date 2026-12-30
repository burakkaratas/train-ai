-- step-15.7 (ADR-0107): planın üyeleri, sayfa sayfa (GET /api/v1/plans/{id}/members).
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V5__...).
--
-- Yazmayı kilitlememek için CONCURRENTLY, işlem dışında (V4__membership_members.sql.conf); yarıda kalırsa geçersiz indeks
-- kalır, "drop ... if exists" yeniden çalıştırmayı güvenli yapar (ADR-0052). Kısmi: hiç başlamamış üyelik üye değil.
drop index concurrently if exists membership_members_idx;
create index concurrently membership_members_idx on membership (plan_id, id) where started_at is not null;
