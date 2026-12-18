-- Satış onayı (ADR-0042): booking-service ödemeden sonra tutmayı satışa çevirir. Üç ayırma türü için tek tablo.
--
-- Birincil anahtar tutmanın kimliği: bir tutma en çok bir kez satılır. Aynı tutmanın ikinci onayı (ağ tekrarı,
-- booking'in yeniden denemesi) satırı bulur ve aynı satışı döner; aynı anda gelen iki onay bu anahtarın kilidinde
-- sıraya girer (insert ... on conflict do nothing).
--
-- Türe göre satışın izi:
--   SLOT      event_slot.status = 'SOLD', event_slot.sale_id = sale.hold_id
--   QUANTITY  event_pool.sold + quantity; satırın kendisi bölümü ve adedi taşır
--   RANGE     resource_occupancy'deki tutma satırı kalır, expires_at boşalır: aralık artık süresi olmayan bir doluluk
create table sale (
    hold_id        uuid           primary key,
    kind           varchar(16)    not null check (kind in ('SLOT', 'QUANTITY', 'RANGE')),
    holder_id      uuid           not null,
    event_id       uuid           references event (id),
    section        varchar(16),
    quantity       smallint       not null check (quantity between 1 and 10),
    resource_id    uuid           references resource (id),
    price_amount   numeric(12, 2) not null check (price_amount >= 0),
    price_currency varchar(3)     not null check (price_currency ~ '^[A-Z]{3}$'),
    sold_by        varchar(255)   not null check (btrim(sold_by) <> ''),
    sold_at        timestamptz    not null,
    constraint sale_kind_target check (
        (kind = 'SLOT' and event_id is not null and section is null and resource_id is null)
        or (kind = 'QUANTITY' and event_id is not null and section is not null and resource_id is null)
        or (kind = 'RANGE' and event_id is null and section is null and resource_id is not null and quantity = 1))
);

alter table event_slot
    add column sale_id uuid references sale (hold_id),
    add constraint event_slot_sold_by_sale check (sale_id is null or status = 'SOLD');

create index event_slot_sale_id on event_slot (sale_id) where sale_id is not null;

-- Satılmış aralığın süresi yok. Etkinlik satırı aynen kalır; tutma satırında expires_at artık boş olabilir.
-- Süresi geçenleri silen cümleler (expires_at <= now) boş değeri seçmez: satılmış aralık silinmez.
alter table resource_occupancy
    drop constraint resource_occupancy_event_or_hold,
    add constraint resource_occupancy_event_or_hold check (
        (event_id is not null and hold_id is null and holder_id is null and booked is null
            and price_amount is null and price_currency is null and expires_at is null)
        or (event_id is null and hold_id is not null and holder_id is not null and booked is not null
            and price_amount is not null and price_currency is not null));
