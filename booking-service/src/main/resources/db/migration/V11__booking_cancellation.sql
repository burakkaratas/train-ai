-- step-16.1 (ADR-0094): onaylı rezervasyonun iptali. İstek CANCELLING yazar; saga satışı geri aldırır, parayı iade
-- ettirir ve CANCELLED (ya da ret: yeniden CONFIRMED) yazar. İptalin nedeni saklanır: müşterinin iptali, etkinliğin
-- iptali, kaynağın kapatılması. Bildirimin metni ve inventory'nin iade kuralı nedene göre.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V12__...).

-- Varsayılansız ve boş olabilen sütun: tablo yeniden yazılmaz.
alter table booking add column cancellation_reason varchar(32);

-- Durum kısıtı yeni durumları alır. booking bölünmüş tablo (V4): kısıt üst tablodan ve her partition'dan silinir, yeni
-- kısıt üst tabloya eklenir ve bütün partition'lara yayılır (V7'nin yolu). Ödeme kısıtı değişmez: iptalde ödeme kalır,
-- iade edilen odur (CANCELLING ve CANCELLED'da payment_id dolu).
do $$
declare
    part regclass;
begin
    alter table booking drop constraint booking_status_check;
    for part in select inhrelid::regclass from pg_inherits where inhparent = 'booking'::regclass loop
        execute format('alter table %s drop constraint if exists booking_status_check', part);
    end loop;
end
$$;

alter table booking add constraint booking_status_check
    check (status in ('PENDING_PAYMENT', 'PAYING', 'CONFIRMED', 'FAILED', 'EXPIRED', 'CANCELLING', 'CANCELLED'));

-- İptalin nedeni yalnızca iptal eden ve iptal edilmiş rezervasyonda; onlarda zorunlu.
alter table booking add constraint booking_cancellation_check
    check ((cancellation_reason is not null) = (status in ('CANCELLING', 'CANCELLED')));
