-- step-17.5 (ADR-0098): sağlayıcının kendi etkinlikleri ve kaynakları (mine=true), yeniden eskiye, imleçle sayfa sayfa.
--
-- V11 event_provider_id_idx'i "sorgu hiç yazılmadı" diye silmişti; sorgu artık var. İndeks (sahip, kimlik): sahibin
-- satırları kimlik sırasıyla durur, sayfa sondan okunur, LIMIT'te durur; ayrıca sıralama yok (EventQueryPlanIT).
--
-- CONCURRENTLY: tablolar doluyken yazma kilitlenmez; işlem dışında çalışır (V14__owner_indexes.sql.conf), yarıda kalırsa
-- "drop ... if exists" yeniden çalıştırmayı güvenli yapar (V11 ile aynı).
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V15__...).
drop index concurrently if exists event_provider_id_id_idx;
create index concurrently event_provider_id_id_idx on event (provider_id, id);

drop index concurrently if exists resource_owner_id_id_idx;
create index concurrently resource_owner_id_id_idx on resource (owner_id, id);
