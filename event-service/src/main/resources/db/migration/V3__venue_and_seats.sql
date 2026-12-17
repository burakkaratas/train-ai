-- Salon, bölüm fiyatları ve etkinlik koltukları (ADR-0031). Etkinliğin "venue" metni ve "capacity" sayısı yerine:
--
--   venue        salon: adı ve sahibi (organizatör)
--   venue_row    salonun sıraları, bölüm bölüm; koltuklar 1..seats diye numaralanır, tek tek saklanmaz
--   event.venue_id
--   event_price  etkinliğin bölüm başına fiyatı
--   event_seat   etkinliğin koltukları; etkinlik yayınlanınca salonun sıralarından oluşur
--
-- Var olan etkinlikler taşınır: her birine kendi "venue" metniyle tek bölümlü (GENEL) bir salon, capacity kadar koltuk
-- (100'lük sıralar), fiyat 0 TRY. Yayınlanmış ve iptal edilmişlerin koltukları da oluşur. Sonra eski sütunlar silinir.
--
-- Sıfır kesintili dağıtımda bu tek adım olmazdı: yeni sürüm açılırken eski sürüm hâlâ "venue" ve "capacity" yazıyor
-- olurdu. Doğrusu genişlet, taşı, daralt (expand/contract): önce yeni yapı ve taşıma, sütunlar ancak eski sürüm
-- kapandıktan sonraki bir göçte silinir. Henüz üretim yok; ADR-0031 bunu anlatır.

create table venue (
    id       uuid         primary key,
    -- Keycloak kullanıcısı (sub), event.organizer_id gibi: kullanıcı tablosu bu serviste yok.
    owner_id uuid         not null,
    name     varchar(200) not null check (btrim(name) <> '')
);

-- Kısıtlar domain kurallarının kopyası (SectionCode, SeatRow): ikinci savunma hattı.
create table venue_row (
    venue_id uuid        not null references venue (id),
    -- Salondaki sırası: bölümler ve sıralar tanımlandığı sırayla gösterilir (JPA @OrderColumn).
    position integer     not null check (position >= 0),
    section  varchar(16) not null check (section ~ '^[A-Z0-9][A-Z0-9-]{0,15}$'),
    label    varchar(8)  not null check (label ~ '^[A-Z0-9]{1,8}$'),
    seats    smallint    not null check (seats between 1 and 200),
    primary key (venue_id, position),
    unique (venue_id, section, label)
);

create table event_price (
    event_id uuid          not null references event (id),
    section  varchar(16)   not null,
    -- numeric, float değil: para tam saklanır. Domain'deki Money'nin sınırı bu sütuna sığar.
    amount   numeric(12, 2) not null check (amount >= 0),
    -- varchar, char(3) değil: char boşlukla doldurur ve Hibernate'in şema doğrulaması (ddl-auto=validate) String'e
    -- varchar bekler. Uzunluğu kısıt tutar.
    currency varchar(3)    not null check (currency ~ '^[A-Z]{3}$'),
    primary key (event_id, section)
);

create table event_seat (
    -- Kimliği veritabanı üretir (PostgreSQL 18): koltuklar tek bir INSERT ... SELECT ile oluşur.
    id           uuid        primary key default uuidv7(),
    event_id     uuid        not null references event (id),
    section      varchar(16) not null,
    -- Sıranın salondaki yeri: "10" metin olarak "2"den önce gelirdi, sıralama bununla.
    row_position integer     not null,
    row_label    varchar(8)  not null,
    number       smallint    not null check (number between 1 and 200),
    -- Geçici tutma burada değil, Redis'te (step-04.4). Satış step-05'te.
    status       varchar(16) not null default 'AVAILABLE' check (status in ('AVAILABLE', 'SOLD')),
    version      bigint      not null default 0 check (version >= 0),
    -- Aynı koltuk bir etkinlikte iki kez olamaz. İndeks "bir bölümün koltukları" sorgusunu da karşılar.
    unique (event_id, section, row_label, number)
);

-- Taşıma. Domain'in sınırını aşan eski bir etkinlik varsa göç durur: uygulama o salonu okuyamazdı.
do $$
begin
    if exists (select 1 from event where capacity > 20000) then
        raise exception 'capacity > 20000 olan etkinlik var; salonu elle bölün (ADR-0031)';
    end if;
end
$$;

alter table event add column venue_id uuid;
update event set venue_id = uuidv7();

insert into venue (id, owner_id, name)
select venue_id, organizer_id, venue from event;

insert into venue_row (venue_id, position, section, label, seats)
select e.venue_id, r - 1, 'GENEL', r::text, least(100, e.capacity - (r - 1) * 100)
from event e
cross join generate_series(1, (e.capacity + 99) / 100) as r;

insert into event_price (event_id, section, amount, currency)
select id, 'GENEL', 0, 'TRY' from event;

insert into event_seat (event_id, section, row_position, row_label, number)
select e.id, r.section, r.position, r.label, n
from event e
join venue_row r on r.venue_id = e.venue_id
cross join generate_series(1, r.seats) as n
where e.status <> 'DRAFT';

alter table event
    alter column venue_id set not null,
    add constraint event_venue_id_fkey foreign key (venue_id) references venue (id),
    drop column venue,
    drop column capacity;
