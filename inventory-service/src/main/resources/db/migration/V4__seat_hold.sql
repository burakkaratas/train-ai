-- step-04.4: Redis kapalıyken koltuk tutma (ADR-0032).
--
-- Tutmanın asıl yeri Redis. Bu sütunlar yalnızca Redis'e ulaşılamazken dolar. Süresi dolan tutma silinmez:
-- held_until okunurken şimdiki anla karşılaştırılır, temizleyen bir zamanlayıcı gerekmez. Bir sonraki tutma eski
-- değerlerin üstüne yazar.
--
-- Yalnızca sütun ekleniyor, varsayılanı yok: PostgreSQL tabloyu yeniden yazmaz, büyük tabloda da anlık.
alter table event_seat
    add column hold_id    uuid,
    add column hold_owner uuid,
    add column held_until timestamptz,
    -- Üçü birlikte dolu ya da birlikte boş: yarım tutma olmaz.
    add constraint event_seat_hold_complete check (
        (hold_id is null and hold_owner is null and held_until is null)
        or (hold_id is not null and hold_owner is not null and held_until is not null));

-- Bırakma tutmanın kimliğiyle arar. Kısmi indeks: satırların çoğunda hold_id boş, indekse girmez.
create index event_seat_hold_id on event_seat (hold_id) where hold_id is not null;
