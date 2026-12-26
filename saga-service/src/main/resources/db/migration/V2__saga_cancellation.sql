-- step-16.1 (ADR-0094): iptal saga'sı aynı tabloda. Rezervasyonun CANCEL_REQUESTED olayıyla açılır (anahtar
-- cancel:<rezervasyon>:<sürüm>), inventory satışı geri alır (RELEASING_SALE), payment parayı iade eder
-- (REFUNDING_CANCELLATION), booking'e söylenir (CANCELLED); inventory reddederse CANCEL_REJECTED. İptal saga'sı parayı
-- almaz: ödeme yöntemi yok, iade edilecek ödeme baştan belli, iptalin nedeni satırda (inventory'nin iade kuralı için).
--
-- Kısmi tekil indeks (rezervasyon başına tek etkin saga) yeni adımları alır: CONCURRENTLY ile (ADR-0052, ArchUnit
-- migrationsBuildIndexesWithoutLocking), bu yüzden göç işlem dışında (V2__saga_cancellation.sql.conf). Önce yenisi
-- kurulur, sonra eskisi silinir; yarıda kalırsa "drop ... if exists" yeniden çalıştırmayı güvenli yapar.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V3__...).

alter table saga add column cancellation text;
alter table saga alter column method drop not null;

alter table saga drop constraint saga_status_check;
alter table saga add constraint saga_status_check
    check (status in ('CHARGING', 'CONFIRMING_SALE', 'REFUNDING', 'CONFIRMED', 'PAYMENT_FAILED', 'FAILED',
                      'RELEASING_SALE', 'REFUNDING_CANCELLATION', 'CANCELLED', 'CANCEL_REJECTED'));

alter table saga drop constraint saga_deadline_check;
alter table saga add constraint saga_deadline_check
    check ((deadline is not null) =
           (status in ('CHARGING', 'CONFIRMING_SALE', 'REFUNDING', 'RELEASING_SALE', 'REFUNDING_CANCELLATION')));

-- Ödeme saga'sının yöntemi var, iptalin nedeni; biri ve yalnızca biri.
alter table saga add constraint saga_kind_check check ((method is null) = (cancellation is not null));

drop index concurrently if exists saga_active_booking_v2;
create unique index concurrently saga_active_booking_v2 on saga (booking_id)
    where status in ('CHARGING', 'CONFIRMING_SALE', 'REFUNDING', 'RELEASING_SALE', 'REFUNDING_CANCELLATION');
drop index concurrently if exists saga_active_booking;
