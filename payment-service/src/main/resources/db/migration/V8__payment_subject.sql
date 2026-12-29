-- step-15.4 (ADR-0104): ödemenin konusu. Bugüne kadar hep rezervasyondu; artık rezervasyon ya da üyeliğin bir dönemi.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V9__...).
--
-- Genişletme: eski sürüm (dağıtım sürerken açık olan pod) booking_id'yi yazmaya ve okumaya devam eder. Üç ifade de
-- yalnızca kataloğa dokunur, tabloyu taramaz; ACCESS EXCLUSIVE kilit anlıktır. Kısıt NOT VALID: yeni satırları hemen
-- denetler, var olanları V10 yazmayı kilitlemeden tarar.
alter table payment add column membership_id uuid;
alter table payment add column membership_period integer;
alter table payment alter column booking_id drop not null;

-- Tam bir konu: ya rezervasyon ya da üyelik ve dönemi. NOT NULL'un yerini bu tutar.
alter table payment add constraint payment_subject_check check (
    num_nonnulls(booking_id, membership_id) = 1
    and num_nonnulls(membership_id, membership_period) in (0, 2)
    and (membership_period is null or membership_period >= 1)
) not valid;
