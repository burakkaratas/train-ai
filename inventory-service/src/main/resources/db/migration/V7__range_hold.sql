-- step-04.9: kaynağı doğrudan kiralamak ve aralık tutması (ADR-0037).
--
--   resource.rental_*     kiralama koşulları: saatlik ücret, adım, en kısa ve en uzun süre; hepsi boş = kiralanmaz
--   resource_occupancy    satır ya bir etkinlik (step-04.8) ya bir tutma: tutan, kiralanan aralık, fiyat, bitiş
--
-- Tutma etkinlikle aynı tabloda, aynı dışlama kısıtının içinde: tutma ile etkinlik de, iki tutma da kesişmez. Süresi
-- geçen tutma kısıtın dışında bırakılamaz (kısıt now() kullanamaz); yazan her işlem önce kesişen süresi geçmiş
-- tutmaları siler, okuyan göstermez, zamanlanmış bir iş de arada temizler.
--
-- Yalnızca boş sütun ve kısıt ekleniyor: var olan satırlar etkinlik satırı, yeni kısıtları zaten sağlıyor.

-- Kısıtlar domain kurallarının kopyası (RentalTerms): ikinci savunma hattı.
alter table resource
    add column rental_hourly_amount numeric(12, 2) check (rental_hourly_amount >= 0),
    add column rental_currency      varchar(3)     check (rental_currency ~ '^[A-Z]{3}$'),
    add column rental_increment_minutes  integer        check (rental_increment_minutes between 5 and 1440
                                                          and 1440 % rental_increment_minutes = 0),
    add column rental_min_minutes   integer,
    add column rental_max_minutes   integer,
    -- Beşi birlikte dolu ya da birlikte boş; en kısa ve en uzun adımın katı, adım <= en kısa <= en uzun <= 31 gün.
    add constraint resource_rental_terms check (
        (rental_hourly_amount is null and rental_currency is null and rental_increment_minutes is null
            and rental_min_minutes is null and rental_max_minutes is null)
        or (rental_hourly_amount is not null and rental_currency is not null and rental_increment_minutes is not null
            and rental_min_minutes is not null and rental_max_minutes is not null
            and rental_min_minutes % rental_increment_minutes = 0
            and rental_max_minutes % rental_increment_minutes = 0
            and rental_increment_minutes <= rental_min_minutes
            and rental_min_minutes <= rental_max_minutes
            and rental_max_minutes <= 31 * 1440));

alter table resource_occupancy
    add column hold_id        uuid unique,
    add column holder_id      uuid,
    -- Kiralanan aralık; period buna hazırlık süresi eklenmiş hâli.
    add column booked         tstzrange,
    -- Tutma anındaki fiyat: satış (step-05) bu fiyatla yapılır, kaynağın ücreti sonra değişse de.
    add column price_amount   numeric(12, 2) check (price_amount >= 0),
    add column price_currency varchar(3)     check (price_currency ~ '^[A-Z]{3}$'),
    add column expires_at     timestamptz,
    -- Satır ya etkinliğin ya tutmanın; tutmanın bütün alanları birlikte.
    add constraint resource_occupancy_event_or_hold check (
        (event_id is not null and hold_id is null and holder_id is null and booked is null
            and price_amount is null and price_currency is null and expires_at is null)
        or (event_id is null and hold_id is not null and holder_id is not null and booked is not null
            and price_amount is not null and price_currency is not null and expires_at is not null)),
    -- Kaplanan aralık kiralananla başlar, onu içerir.
    add constraint resource_occupancy_booked_within check (
        booked is null or (lower(booked) = lower(period) and upper(booked) <= upper(period)));

-- Temizlik süresi geçenleri arar. Kısmi indeks: etkinlik satırlarında expires_at boş, indekse girmez.
create index resource_occupancy_expires_at on resource_occupancy (expires_at) where expires_at is not null;
