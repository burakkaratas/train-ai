-- step-09 (ADR-0074): ödeme koreografisi. Satış artık booking'in HTTP onayıyla değil, payment'ın "para alındı" olayıyla
-- (payment.events, CAPTURED) başlar. O olay yalnızca rezervasyonu ve ödemeyi taşır; hangi tutmanın kimin adına
-- satılacağını inventory booking'in olaylarından (booking.events: CREATED, PAYMENT_REQUESTED) öğrenip burada tutar.
-- Başka servisin verisinin yerel kopyası (izdüşüm): yabancı anahtar yok, booking'in tablosuna dokunulmaz.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V13__...).
create table booking_allocation (
    -- booking'deki rezervasyon (UUID v7); olayın anahtarı da bu. Aynı olay iki kez gelirse ikinci yazma bir şey
    -- değiştirmez (insert ... on conflict do nothing): rezervasyonun tutması değişmez.
    booking_id  uuid        primary key,
    kind        varchar(16) not null check (kind in ('SLOT', 'QUANTITY', 'RANGE')),
    hold_id     uuid        not null,
    -- Tutan müşteri (JWT sub): satış onun adına; inventory tutanla aynı olduğunu denetler.
    holder_id   uuid        not null,
    event_id    uuid,
    section     varchar(16),
    resource_id uuid,
    recorded_at timestamptz not null,
    constraint booking_allocation_target check (
        (kind = 'SLOT' and event_id is not null and section is null and resource_id is null)
        or (kind = 'QUANTITY' and event_id is not null and section is not null and resource_id is null)
        or (kind = 'RANGE' and resource_id is not null and event_id is null and section is null))
);
