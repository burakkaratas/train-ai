-- step-08.2 (ADR-0072): işlenmiş olaylar. Kafka olayı en az bir kez teslim eder (yeniden deneme, dengeleme sonrası
-- yeniden okuma); bildirim olayın kimliğiyle bir kez gönderilir. Satır bildirim gönderildikten sonra yazılır.
--
-- Eski kayıtlar silinir (ProcessedEventPurgeJob, günde bir): topic'in saklama süresinden eski olay yeniden gelemez.
-- processed_at indeksi o silme için; tabloyu taramaz.
create table processed_event (
    event_id     uuid        primary key,
    processed_at timestamptz not null
);

create index processed_event_processed_at on processed_event (processed_at);
