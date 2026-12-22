-- step-09 (ADR-0074): ödeme olaylarla ilerler (koreografi). Müşterinin isteği PAYING yazar; sonucu payment'ın ve
-- inventory'nin olayları getirir. Para alınamazsa (ret, sağlayıcıya ulaşılamadı) rezervasyon yeniden ödeme bekler ve
-- nedeni saklanır: istemci sonucu sorguyla öğrenir (POST 202, GET rezervasyon).
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V8__...).

-- Son ödeme denemesinin neden alınamadığı: sağlayıcının ret nedeni ya da provider-unreachable. Varsayılansız ve boş
-- olabilen sütun: tablo yeniden yazılmaz.
alter table booking add column payment_failure varchar(64);

-- Durum kısıtları PAYING'i de kabul eder. booking bölünmüş tablo (V4): kısıtlar üst tablodan LIKE ile kopyalandı,
-- partition'lar bağlanınca kendi kopyalarını yerel olarak tuttu. Üst tablodan silmek onları silmez; her partition'dan
-- da silinir. Yeni kısıt üst tabloya eklenir, bütün partition'lara (ve sonra açılanlara) yayılır.
do $$
declare
    part regclass;
begin
    alter table booking drop constraint booking_status_check;
    alter table booking drop constraint booking_payment_check;
    for part in select inhrelid::regclass from pg_inherits where inhparent = 'booking'::regclass loop
        execute format('alter table %s drop constraint if exists booking_status_check', part);
        execute format('alter table %s drop constraint if exists booking_payment_check', part);
    end loop;
end
$$;

alter table booking add constraint booking_status_check
    check (status in ('PENDING_PAYMENT', 'PAYING', 'CONFIRMED', 'FAILED', 'EXPIRED'));

-- Ödeme yalnızca sonuçlanmış satışta: para alınıp satılan (CONFIRMED) ya da iade edilen (FAILED). PAYING'de ödeme
-- henüz yok; sonucu inventory'nin ya da payment'ın olayı getirir.
alter table booking add constraint booking_payment_check
    check ((status in ('PENDING_PAYMENT', 'PAYING', 'EXPIRED')) = (payment_id is null));

-- Ret nedeni yalnızca yeniden ödeme bekleyen rezervasyonda.
alter table booking add constraint booking_payment_failure_check
    check (payment_failure is null or status = 'PENDING_PAYMENT');
