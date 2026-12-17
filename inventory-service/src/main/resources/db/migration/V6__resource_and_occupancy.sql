-- step-04.8: salon kaynak olur, etkinliğin bitişi ve kaynağın dolu aralıkları (ADR-0036).
--
--   venue -> resource, venue_row -> resource_row, venue_id -> resource_id
--   resource.turnover_minutes  etkinlikten sonra kaynağın hazırlanma süresi (temizlik, set değişimi)
--   event.ends_at              bitiş; var olan etkinliklere başlangıç + 2 saat
--   resource_occupancy         yayınlanmış etkinliklerin kapladığı aralıklar; aynı kaynakta iki aralık kesişemez
--
-- Kural veritabanında: "aynı kaynakta kesişen aralık yok" birden çok satıra bakar, tek satırın check'i onu tutamaz.
-- EXCLUDE USING gist, yeni satırı var olanlarla karşılaştırır (resource_id eşit VE period kesişiyor -> ihlal). Aynı anda
-- gelen iki INSERT'ten ikincisi ilkinin işlemini bekler: onaylanırsa ihlal, geri alınırsa yazılır. Uygulamada "önce oku
-- sonra yaz" yarışı yok.
--
-- uuid sütunu için GiST operatör sınıfı btree_gist eklentisinde. Eklentiyi şemanın sahibi kuramaz (veritabanında CREATE
-- yetkisi yok); yönetici "extensions" şemasına kurar (postgres/init/10-service-schemas.sh), sahibine USAGE verir.

do $$
begin
    if not exists (select 1 from pg_extension e join pg_namespace n on n.oid = e.extnamespace
                   where e.extname = 'btree_gist' and n.nspname = 'extensions') then
        raise exception 'btree_gist eklentisi extensions şemasında yok; yönetici kurmalı (ADR-0036)';
    end if;
end
$$;

alter table venue rename to resource;
alter table venue_row rename to resource_row;
alter table resource_row rename column venue_id to resource_id;
alter table event rename column venue_id to resource_id;

-- Tablo ve sütun adı değişince kısıtların (ve arkalarındaki indekslerin) adları eskide kalır. PostgreSQL 18 NOT NULL
-- kısıtlarına da ad verir (event_organizer_id_not_null, V5'ten kalan). Hata mesajları ve plan çıktıları yeni adları
-- göstersin: eski ad geçen her kısıt yeniden adlandırılır.
do $$
declare
    c record;
begin
    for c in select conrelid::regclass as tbl, conname from pg_constraint
             where conrelid in ('resource'::regclass, 'resource_row'::regclass, 'event'::regclass)
               and conname ~ 'venue|organizer'
    loop
        execute format('alter table %s rename constraint %I to %I', c.tbl, c.conname,
                       replace(replace(c.conname, 'venue', 'resource'), 'organizer', 'provider'));
    end loop;
end
$$;

alter table resource
    add column turnover_minutes integer not null default 0 check (turnover_minutes between 0 and 1440);

-- Var olan etkinliklerin süresi bilinmiyor: 2 saat. Sütun önce boş eklenir, doldurulur, sonra zorunlu olur.
alter table event add column ends_at timestamptz;
update event set ends_at = starts_at + interval '2 hours';
alter table event
    alter column ends_at set not null,
    add constraint event_ends_after_start check (ends_at > starts_at);

create table resource_occupancy (
    id          uuid      primary key default uuidv7(),
    -- Etkinlik başına en çok bir aralık (step-04.9'da doğrudan aralık tutmalarında event_id boş olacak).
    event_id    uuid      unique references event (id),
    resource_id uuid      not null references resource (id),
    -- [) : başlangıç dahil, bitiş hariç. 10:00-12:00 ile 12:00-14:00 kesişmez.
    period      tstzrange not null check (not isempty(period) and lower_inc(period) and not upper_inc(period)),
    constraint resource_occupancy_no_overlap
        exclude using gist (resource_id extensions.gist_uuid_ops with =, period with &&)
);

-- Yayınlanmış etkinlikler kaynağı kaplar. Var olan veride kesişme varsa göç durur (dışlama kısıtı ihlali): hangi
-- etkinliğin taşınacağına bir insan karar vermeli.
insert into resource_occupancy (event_id, resource_id, period)
select e.id, e.resource_id, tstzrange(e.starts_at, e.ends_at + make_interval(mins => r.turnover_minutes), '[)')
from event e
join resource r on r.id = e.resource_id
where e.status = 'PUBLISHED';
