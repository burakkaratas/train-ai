-- step-08.2 (ADR-0057, daraltma): ödemenin sağlayıcısı artık zorunlu. Genişlet (V3), doldur (booking'in doldurma işi,
-- POST /payments/provider-assignments), daralt (bu göç). Uç nokta ve doldurma işi bu adımda kalktı; yeni ödemede booking
-- sağlayıcıyı step-05.15'ten beri her zaman gönderiyor.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V5__...).
--
-- Önce denetim: sağlayıcısı boş ödeme kaldıysa doldurma bitmemiştir. Göç açık bir mesajla düşer, uygulama açılmaz;
-- NOT NULL'un kendi hatası ("column contains null values") nedenini söylemezdi. Çözüm: eski sürümle doldurma işini
-- bitirmek ya da satırı elle düzeltmek, sonra yeniden dağıtmak.
--
-- payment bölünmüş tablo değil. SET NOT NULL tabloyu bir kez tarar ve tarama boyunca ACCESS EXCLUSIVE kilit tutar
-- (okuma da bekler); bugünkü boyutta milisaniyeler. Büyük tabloda önce CHECK (provider_id is not null) NOT VALID,
-- sonra VALIDATE (yazmayı kilitlemez), sonra SET NOT NULL (geçerli CHECK'i görür, taramaz) yapılırdı.
do $$
declare
    missing bigint;
begin
    select count(*) into missing from payment where provider_id is null;
    if missing > 0 then
        raise exception 'ADR-0057: % ödemenin sağlayıcısı boş, doldurma bitmemiş (% payments without provider_id, backfill not finished)',
            missing, missing;
    end if;
end
$$;

alter table payment alter column provider_id set not null;
