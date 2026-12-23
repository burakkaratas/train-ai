-- step-14.5 (ADR-0082): ödemenin sürümü. Her durum değişikliği bir artırır; olay sürümü taşır, okuma modeli
-- (reporting-service, ClickHouse ReplacingMergeTree) aynı durum değişikliğini kaç kez yayınlanırsa yayınlansın bir kez
-- sayar (tekrar gelen ödeme isteği sonucu yeniden yayınlar). Güncelleme beklenen sürümle koşullu (iyimser kilit).
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V8__...).

-- Varsayılanlı NOT NULL sütun PostgreSQL 11'den beri tabloyu yeniden yazmaz; var olan ödemeler 1'den başlar.
alter table payment add column version bigint not null default 1;

alter table payment add constraint payment_version_check check (version > 0);
