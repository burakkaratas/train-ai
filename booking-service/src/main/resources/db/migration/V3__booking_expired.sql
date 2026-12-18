-- Süresi dolan rezervasyon (ADR-0044): EXPIRED artık yazılır (süre aşımı işi, Quartz). V2 değiştirilmez (ADR-0023).
--
-- EXPIRED rezervasyonun ödemesi yoktur: para alınmışsa süre aşımı işi rezervasyonu EXPIRED değil, satışa göre
-- CONFIRMED ya da (para iade edildi) FAILED yazar.
alter table booking drop constraint booking_status_check;
alter table booking add constraint booking_status_check
    check (status in ('PENDING_PAYMENT', 'CONFIRMED', 'FAILED', 'EXPIRED'));

alter table booking drop constraint booking_payment_check;
alter table booking add constraint booking_payment_check
    check ((status in ('PENDING_PAYMENT', 'EXPIRED')) = (payment_id is null));
