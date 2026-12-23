-- step-14.5 (ADR-0082): rezervasyonun sürümü. Her durum değişikliği bir artırır; olay sürümü taşır, okuma modeli
-- (reporting-service, ClickHouse ReplacingMergeTree) son durumu bununla seçer: sıra dışı gelen eski olay yenisini
-- ezemez. Güncelleme beklenen sürümle koşullu (iyimser kilit): okuyup yazan arada başka bir yazmayı ezmez, durum
-- aynı yere dönse de (PAYING, ret, yeniden PENDING_PAYMENT).
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V9__...).

-- Varsayılanlı NOT NULL sütun PostgreSQL 11'den beri tabloyu yeniden yazmaz (varsayılan katalogda); var olan
-- rezervasyonlar 1'den başlar. booking bölünmüş tablo (V4): sütun bütün partition'lara yayılır.
alter table booking add column version bigint not null default 1;

alter table booking add constraint booking_version_check check (version > 0);
