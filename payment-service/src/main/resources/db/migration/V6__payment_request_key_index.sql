-- step-09 (ADR-0074): isteğin anahtarı tekil (V5'in sütunu). payment doluyken yazmayı kilitlememek için CONCURRENTLY
-- (ADR-0052, ArchUnit migrationsBuildIndexesWithoutLocking); CONCURRENTLY işlemin içinde çalışamaz, Flyway bu göçü işlem
-- dışında çalıştırır (V6__payment_request_key_index.sql.conf). Yarıda kalan indeks geçersiz (INVALID) kalır; önceki
-- "drop ... if exists" yeniden çalıştırmayı güvenli yapar.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V7__...).
--
-- Kısmi indeks: yalnızca anahtarı olan satırlar (HTTP ödemeleri indekste yer tutmaz). Tam indeksi pg-index-health "boş
-- olabilen sütunda tekil indeks" diye yakaladı (SchemaIT): boşlar arasında çakışma olmaması (NULLS DISTINCT) okuyana
-- açık değil, kısmi indeks açık.
drop index concurrently if exists payment_request_key;
create unique index concurrently payment_request_key on payment (request_key) where request_key is not null;
