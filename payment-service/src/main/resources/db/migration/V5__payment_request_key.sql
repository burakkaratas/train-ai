-- step-09 (ADR-0074): ödeme olayla istenir (booking.events, PAYMENT_REQUESTED). Kafka olayı en az bir kez getirir;
-- aynı istek ikinci kez gelirse para ikinci kez alınmamalı. Anahtar booking'den gelir (rezervasyon ve müşterinin
-- Idempotency-Key'i, UUID v3); HTTP ile açılan ödemede yok (orada Idempotency-Key, Redis).
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V6__...).
--
-- Varsayılansız ve boş olabilen sütun: tablo yeniden yazılmaz. Tekil indeksi V6 kilitlemeden kurar.
alter table payment add column request_key varchar(64);
