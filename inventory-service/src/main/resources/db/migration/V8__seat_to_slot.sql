-- step-04.10: koltuk -> slot (ADR-0038). Rezervasyon bir slot tutar; koltuk yalnızca bir örnekti.
--
--   event_seat         -> event_slot
--   resource_row.seats -> resource_row.slots
--
-- V3 ve V4 değiştirilmez: onları uygulamış veritabanı açılmaz (ADR-0023). Yeniden adlandırma yalnızca katalogda bir
-- değişiklik; PostgreSQL tabloyu yeniden yazmaz, büyük tabloda da anlık. Sıfır kesintili dağıtımda bu tek adım yetmez
-- (eski sürüm hâlâ event_seat okur): genişlet, taşı, daralt (ADR-0031, ADR-0035). Henüz üretim yok.
alter table event_seat rename to event_slot;
alter table resource_row rename column seats to slots;

-- Tablo ve sütun adı değişince kısıtların (ve arkalarındaki indekslerin) adları eskide kalır; PostgreSQL 18 NOT NULL
-- kısıtlarına da ad verir. Hata mesajları ve plan çıktıları yeni adları göstersin (V6'daki gibi).
do $$
declare
    c record;
begin
    for c in select conrelid::regclass as tbl, conname from pg_constraint
             where conrelid in ('event_slot'::regclass, 'resource_row'::regclass)
               and conname ~ 'seat'
    loop
        execute format('alter table %s rename constraint %I to %I', c.tbl, c.conname,
                       replace(c.conname, 'seat', 'slot'));
    end loop;
end
$$;

-- Kısıta bağlı olmayan indeks (V4, tutmanın kısmi indeksi).
alter index event_seat_hold_id rename to event_slot_hold_id;
