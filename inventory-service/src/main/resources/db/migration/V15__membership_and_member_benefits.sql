-- Üyeliğin rezervasyona etkisi (ADR-0105). Yalnızca ekleme: eski sürümün podları çalışırken koşar (ADR-0068); boş
-- olabilen sütun eklemek tabloyu yeniden yazmaz.

-- membership-service'teki üyeliğin kopyası, membership.events'ten. Müşterinin aynı sağlayıcıda zamanla birden çok
-- üyeliği olur (biten ve yenisi); geçerli olanı valid_until söyler.
create table membership (
    id                 uuid        primary key,
    customer_id        uuid        not null,
    provider_id        uuid        not null,
    -- Sahibindeki sürüm: kopya yalnızca daha yenisiyle güncellenir.
    version            bigint      not null,
    discount_percent   smallint    not null check (discount_percent between 0 and 99),
    early_access_hours integer     not null check (early_access_hours >= 0),
    max_open_holds     integer     check (max_open_holds >= 1),
    valid_until        timestamptz not null
);

-- Her tutmada bakılır.
create index membership_customer_provider on membership (customer_id, provider_id, valid_until);

-- Tutma anında sabitlenen tutar. Slotta tutmanın toplamı her satırında yinelenir; boşsa tutmayı eski sürüm yazmıştır.
alter table event_slot
    add column hold_price_amount   numeric(12, 2),
    add column hold_price_currency varchar(3);

alter table pool_hold
    add column price_amount   numeric(12, 2),
    add column price_currency varchar(3);

-- Genel satış başlangıcı; boşsa yayınlanınca açık.
alter table event add column sale_opens_at timestamptz;
alter table event add constraint event_sale_opens_before_start check (sale_opens_at < starts_at) not valid;

-- En uzak rezervasyon tarihi, bugünden gün; boşsa sınır yok.
alter table resource add column rental_horizon_days integer;
alter table resource
    add constraint resource_rental_horizon check (rental_horizon_days between 1 and 730) not valid;
