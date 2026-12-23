-- step-11 (ADR-0076): ödeme saga'sı. Bir satır bir ödeme isteği: booking'in PAYMENT_REQUESTED olayıyla açılır,
-- payment'ın ve inventory'nin yanıtlarıyla ilerler, booking'e sonucu söyleyince biter. Rezervasyonun anlık görüntüsü
-- (müşteri, sağlayıcı, fiyat, yöntem, ayırma) satırda: saga komutları için booking'e sormaz.
--
-- request_key tekil: aynı ödeme isteği ikinci kez gelirse saga açılmaz. Rezervasyon başına tek etkin saga (kısmi
-- tekil indeks); reddedilen ödemeden sonra müşteri yeni anahtarla öder, yeni saga açılır.
--
-- deadline yalnızca süren adımda dolu: zaman aşımı işi (SagaTimeoutJob) süresi geçenleri kısmi indeksle bulur, komutu
-- yeniden gönderir. version her güncellemede artar; güncelleme koşullu (iki pod aynı yanıtı işlerse biri yazar).
create table saga (
    id              uuid           primary key,
    booking_id      uuid           not null,
    request_key     text           not null,
    status          text           not null,
    customer_id     uuid           not null,
    provider_id     uuid           not null,
    amount          numeric(12, 2) not null,
    currency        text           not null,
    method          text           not null,
    allocation_kind text           not null,
    target_id       uuid           not null,
    section         text,
    hold_id         uuid           not null,
    payment_id      uuid,
    failure         text,
    attempts        integer        not null,
    deadline        timestamptz,
    version         integer        not null,
    created_at      timestamptz    not null,
    updated_at      timestamptz    not null,
    constraint saga_request_key unique (request_key),
    constraint saga_status_check
        check (status in ('CHARGING', 'CONFIRMING_SALE', 'REFUNDING', 'CONFIRMED', 'PAYMENT_FAILED', 'FAILED')),
    -- Ayırma türü (ADR-0039): bölüm yalnızca adetli ayırmada.
    constraint saga_allocation_check
        check (allocation_kind in ('SLOT', 'QUANTITY', 'RANGE') and (section is not null) = (allocation_kind = 'QUANTITY')),
    -- Süren adımın son tarihi var, bitmişin yok.
    constraint saga_deadline_check
        check ((deadline is not null) = (status in ('CHARGING', 'CONFIRMING_SALE', 'REFUNDING'))),
    -- Para alındıktan sonraki adımlar ödemeyi bilir.
    constraint saga_payment_check
        check (status in ('CHARGING', 'PAYMENT_FAILED') or payment_id is not null),
    constraint saga_attempts_check check (attempts >= 0)
);

create unique index saga_active_booking on saga (booking_id)
    where status in ('CHARGING', 'CONFIRMING_SALE', 'REFUNDING');

create index saga_due on saga (deadline) where deadline is not null;

-- Geçiş günlüğü: saga'nın hangi adımdan hangisine, hangi komutla geçtiği. "Bu rezervasyon şimdi nerede, ne oldu"
-- sorusu tek sorgu (ADR-0076, gözlenebilirlik). from_status saga açılırken boş.
create table saga_step (
    id          bigint      generated always as identity primary key,
    saga_id     uuid        not null references saga (id),
    from_status text,
    to_status   text        not null,
    command     text        not null,
    attempts    integer     not null,
    at          timestamptz not null
);

create index saga_step_saga on saga_step (saga_id, id);
