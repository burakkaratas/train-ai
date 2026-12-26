-- #77 (ADR-0092 daraltması, ADR-0044): süre aşımı rezervasyon başına tek seferlik tetikten tekrarlayan taramaya geçti
-- (V9, BookingExpiryScanJob). Önceki sürümün işi (booking-expiry) ve BookingCommands.expire(BookingId) geçiş boyunca
-- kaldı: kalan tetikler çalışsın, eski kopyalar tetik kurabilsin. Bu sürümde sınıf kalkar; kalıcı tanımı ve kalan
-- tetikler silinir (V6'nın deseni). Silinmezse zamanlayıcı tetiği alınca sınıfı bulamaz, tetiği ERROR durumunda bırakır
-- ve her açılışta uyarı yazar.
--
-- Kalan tetiğin rezervasyonu kaybolmaz: tarama ödeme bekleyen ve bitişi geçmiş her rezervasyonu zaten kapatır; tetik
-- yalnızca aynı işin ikinci yoluydu. qrtz_* tablolarını platformun göçleri açar ve servisinkilerden SONRA çalışır
-- (PlatformMigrations): yeni bir veritabanında tablolar yoktur, silinecek bir şey de yoktur. Taramanın tetiği
-- (recurring/booking-expiry-scan) başka grupta, dokunulmaz.
do $$
begin
    if to_regclass('qrtz_job_details') is not null then
        delete from qrtz_simple_triggers where sched_name = 'booking' and trigger_group = 'booking-expiry';
        delete from qrtz_triggers where sched_name = 'booking' and trigger_group = 'booking-expiry';
        delete from qrtz_job_details where sched_name = 'booking' and job_group = 'booking' and job_name = 'booking-expiry';
    end if;
end
$$;
