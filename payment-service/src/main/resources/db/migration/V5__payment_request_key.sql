-- step-09 (ADR-0074): ödeme olayla istenir (booking.events, PAYMENT_REQUESTED). Kafka olayı en az bir kez getirir;
-- aynı istek ikinci kez gelirse para ikinci kez alınmamalı. Anahtar booking'den gelir (rezervasyon ve müşterinin
-- Idempotency-Key'i, UUID v3); HTTP ile açılan ödemede yok (orada Idempotency-Key, Redis).
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V6__...).
--
-- Varsayılansız ve boş olabilen sütun: tablo yeniden yazılmaz. Tekil indeks kısmi: yalnızca anahtarı olan satırlar
-- (HTTP ödemeleri indekste yer tutmaz). Tam indeksi pg-index-health "boş olabilen sütunda tekil indeks" diye
-- yakaladı (SchemaIT): boşlar arasında çakışma olmaması (NULLS DISTINCT) okuyana açık değil, kısmi indeks açık.
alter table payment add column request_key varchar(64);

create unique index payment_request_key on payment (request_key) where request_key is not null;
