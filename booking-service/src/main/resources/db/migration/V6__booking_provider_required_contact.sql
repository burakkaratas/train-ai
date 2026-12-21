-- step-08.2 (ADR-0057 daraltması, ADR-0072): rezervasyonun sağlayıcısı zorunlu, bildirimin alıcısı saklanır.
--
-- 1. Daraltma. Genişlet (V5), doldur (doldurma işi, step-05.15), daralt (burada). Doldurma bitmemişse göç düşer ve
--    servis açılmaz: NOT NULL'u ancak boş satır kalmadığında kurmak güvenli. Hata mesajı satır sayısını söyler; çözüm
--    doldurma işinin olduğu sürümde (step-08.1) işin bitmesini beklemek.
--
--    Bölünmüş tabloda SET NOT NULL her partition'a iner ve her birini bir kez tarar (ACCESS EXCLUSIVE kilidiyle).
--    Tablo bugün küçük; büyük tabloda yol önce her partition'a NOT VALID bir CHECK kısıtı, sonra VALIDATE (kilitsiz
--    tarama), sonra SET NOT NULL (PostgreSQL geçerli kısıtı görünce taramaz) olurdu.
do $$
declare
    missing bigint;
begin
    select count(*) into missing from booking where provider_id is null;
    if missing > 0 then
        raise exception 'booking.provider_id: % rezervasyonun sağlayıcısı yok; doldurma bitmeden daraltılamaz (ADR-0057)',
            missing;
    end if;
end
$$;

alter table booking alter column provider_id set not null;

-- 2. Bildirimin alıcısı (ADR-0072): rezervasyonu açan kullanıcının token'ındaki e-posta ve dil. Sonraki olaylar
--    (ödeme, süre aşımı) token olmadan yayınlanır, alıcıyı buradan alır. Kişisel veri: yalnızca bildirim için.
--    Varsayılansız ve boş olabilir: tablo yeniden yazılmaz. Eski rezervasyonların alıcısı yok, bildirimleri gitmez.
--    E-posta en çok 254 karakter (RFC 5321'in yol sınırı), dil etiketi BCP 47'nin önerdiği 35.
alter table booking add column contact_email varchar(254);
alter table booking add column contact_locale varchar(35);

-- 3. Doldurma işi kalktı: Quartz'ın kalıcı tanımı (tekrarlayan iş ve tetiği) silinir. Silinmezse zamanlayıcı tetiği
--    alınca sınıfı bulamaz, tetiği ERROR durumunda bırakır ve her açılışta uyarı yazar. qrtz_* tablolarını platformun
--    göçleri açar ve servisinkilerden SONRA çalışır (PlatformMigrations): yeni bir veritabanında tablolar henüz yoktur,
--    silinecek bir şey de yoktur.
do $$
begin
    if to_regclass('qrtz_job_details') is not null then
        delete from qrtz_simple_triggers where trigger_group = 'recurring' and trigger_name = 'provider-backfill';
        delete from qrtz_triggers where trigger_group = 'recurring' and trigger_name = 'provider-backfill';
        delete from qrtz_job_details where job_group = 'recurring' and job_name = 'provider-backfill';
    end if;
end
$$;
