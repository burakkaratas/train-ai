-- Rezervasyonun ödemesi (ADR-0047). V1 değiştirilmez (ADR-0023); durumlar ve ödeme sütunu burada eklenir.

-- Yazılan durumlar: ödeme bekleyen, ödenip satılan, ödenip satılamayan (para iade edildi). EXPIRED okurken hesaplanır.
-- V1'deki adsız kısıtın adı PostgreSQL'in verdiği: <tablo>_<sütun>_check.
alter table booking drop constraint booking_status_check;
alter table booking add constraint booking_status_check
    check (status in ('PENDING_PAYMENT', 'CONFIRMED', 'FAILED'));

-- payment-service'teki ödeme; başka serviste, yabancı anahtar yok. Ödeme bekleyende boş, ödenende dolu.
alter table booking add column payment_id uuid;
alter table booking add constraint booking_payment_check check ((status = 'PENDING_PAYMENT') = (payment_id is null));
