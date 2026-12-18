-- Ödemeleri okuyan iki sorgunun indeksleri (ADR-0044).
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V3__...).

-- Rezervasyonun ödemeleri (GET /payments?bookingId=): booking'in süre aşımı işi alınmış ama yazılamamış ödemeyi arar.
-- payment_active_booking_key yalnızca etkin ödemeleri tutar; reddedilmiş ve iade edilmişler de listelenir.
create index payment_booking on payment (booking_id, created_at);

-- Takılı ödemeler (StalePaymentJob): PENDING kalmış, eskimiş ödemeler. Kısmi indeks: neredeyse bütün satırlar kapanmış
-- ödemedir, indekste yalnızca PENDING olanlar durur.
create index payment_pending on payment (created_at) where status = 'PENDING';
