-- step-15.9 (ADR-0108, #97): daraltma. Alıcının e-postası ve dili step-15.8'den beri yazılmıyor ve okunmuyor.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V8__...).
--
-- Önkoşul: step-15.8'den eski hiçbir pod çalışmıyor. Eski pod sütunları adıyla yazar, sütun gidince her yazması düşer.

-- "alter table" bütün tabloyu kilitler; uzun bir sorgunun arkasında beklerse ardına giren herkes de bekler. Beş saniyede
-- kilidi alamazsa göç geri alınır, pod yeniden açılınca tekrar dener.
set local lock_timeout = '5s';

-- Önce değer, sonra sütun: PostgreSQL "drop column"da satırları yeniden yazmaz, sütunu yalnızca gizler. step-15.8'e
-- geçilirken eski podların yazdığı adres, boşaltılmazsa satırın içinde diskte kalırdı.
update membership set contact_email = null, contact_locale = null
 where contact_email is not null or contact_locale is not null;

alter table membership
    drop column contact_email,
    drop column contact_locale;
