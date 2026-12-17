-- step-04.12: ayakta bölüm ve havuzdan adet tutma (ADR-0040).
--
--   resource_row   ayakta bölüm tek satırdır: sırası ve slotu yok, kapasitesi var
--   event_pool     etkinliğin ayakta bölüm havuzu; etkinlik yayınlanınca kaynaktan oluşur
--   pool_hold      Redis'e ulaşılamazken yazılan adet tutmaları (asıl yer Redis, ADR-0032 ile aynı düzen)
--
-- Var olan satırlar numaralı bölümlerin sıralarıdır; yeni kısıtı sağlarlar. Yalnızca NOT NULL kalkıyor ve sütun
-- ekleniyor (varsayılanı yok): tablo yeniden yazılmaz.

alter table resource_row
    alter column label drop not null,
    alter column slots drop not null,
    -- Domain'deki sınır (Section.MAX_STANDING): ikinci savunma hattı.
    add column capacity integer check (capacity between 1 and 50000),
    -- Satır ya numaralı bir sıradır (ad ve slot) ya da ayakta bir bölümdür (kapasite); ikisi birden olmaz.
    add constraint resource_row_numbered_or_standing check (
        (label is not null and slots is not null and capacity is null)
        or (label is null and slots is null and capacity is not null));

create table event_pool (
    event_id uuid        not null references event (id),
    section  varchar(16) not null,
    capacity integer     not null check (capacity between 1 and 50000),
    -- Satış step-05'te artırır. Kısıt fazla satışa karşı son savunma: tutma Redis'te ve tabloda ikiye bölünse de
    -- satılan kapasiteyi geçemez.
    sold     integer     not null default 0 check (sold >= 0),
    primary key (event_id, section),
    constraint event_pool_sold_within_capacity check (sold <= capacity)
);

create table pool_hold (
    id         uuid        primary key,
    event_id   uuid        not null,
    section    varchar(16) not null,
    holder_id  uuid        not null,
    quantity   smallint    not null check (quantity between 1 and 10),
    held_until timestamptz not null,
    foreign key (event_id, section) references event_pool (event_id, section)
);

-- Boş yer sayımı (event_id, section, held_until > now) ve temizlik (held_until <= now) bu indeksle.
create index pool_hold_pool on pool_hold (event_id, section, held_until);
