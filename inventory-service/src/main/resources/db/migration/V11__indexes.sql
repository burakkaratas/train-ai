-- step-05.11 (ADR-0052): sorguların ve yabancı anahtarların indeksleri; şema denetiminin (SchemaIT) bulguları.
--
-- Tablolar doluyken yazmayı kilitlememek için CONCURRENTLY. CONCURRENTLY bir işlemin (transaction) içinde çalışamaz:
-- Flyway bu göçü işlem dışında, cümle cümle çalıştırır (V11__indexes.sql.conf). Bedeli: yarıda kalırsa geri alınmaz.
-- Yarıda kalan CREATE INDEX CONCURRENTLY geçersiz (INVALID) bir indeks bırakır; her indeksten önceki
-- "drop ... if exists" yeniden çalıştırmayı güvenli yapar.

-- Yabancı anahtarlar: üst satır silinirken ya da anahtarı değişirken PostgreSQL alt tabloda bu sütunla arar. İndeks
-- yoksa her seferinde alt tablo baştan sona taranır. sale'de sütunlar türe göre boş: kısmi indeks yalnızca dolu satırları
-- tutar.
drop index concurrently if exists event_resource_id_idx;
create index concurrently event_resource_id_idx on event (resource_id);

drop index concurrently if exists sale_event_id_idx;
create index concurrently sale_event_id_idx on sale (event_id) where event_id is not null;

drop index concurrently if exists sale_resource_id_idx;
create index concurrently sale_resource_id_idx on sale (resource_id) where resource_id is not null;

-- Süresi geçen havuz tutmalarının temizliği (delete ... where held_until <= ?). pool_hold_pool'da held_until üçüncü
-- sütun: aralık taraması yapılamıyordu.
drop index concurrently if exists pool_hold_held_until_idx;
create index concurrently pool_hold_held_until_idx on pool_hold (held_until);

-- Bir bölümün slotları sırayla okunur (order by row_position, number). Tekil kısıt aynı kuralı (bölümde sıra ve numara
-- bir kez) row_label yerine row_position ile söyler: kaynakta etiket ve sıra birebir (resource_row). İndeks sırayı da
-- verir, sorgu ayrıca sıralamaz. Eski kısıt, yeni indeks hazır olduktan sonra tek bir ALTER ile yenisine devredilir:
-- arada kuralsız bir an yok.
drop index concurrently if exists event_slot_position_number_key;
create unique index concurrently event_slot_position_number_key on event_slot (event_id, section, row_position, number);
alter table event_slot
    drop constraint event_slot_event_id_section_row_label_number_key,
    add constraint event_slot_position_number_key unique using index event_slot_position_number_key;

-- Ayakta bölümün satırında etiket yok (null). Tekil kısıtta null'lar birbirinden farklı sayılır: aynı bölüme ikinci bir
-- ayakta satır girebiliyordu (sonra etkinlik yayınlanırken event_pool'un birincil anahtarı patlardı). NULLS NOT
-- DISTINCT (PostgreSQL 15+) null'ları eşit sayar: bölüm başına bir ayakta satır, domain'deki gibi (Section).
drop index concurrently if exists resource_row_section_label_key;
create unique index concurrently resource_row_section_label_key
    on resource_row (resource_id, section, label) nulls not distinct;
alter table resource_row
    drop constraint resource_row_resource_id_section_label_key,
    add constraint resource_row_section_label_key unique using index resource_row_section_label_key;

-- Kullanılmayan indeks: "sağlayıcının etkinlikleri" sorgusu için açılmıştı (V1), sorgu hiç yazılmadı. Görünürlük
-- süzgeci sayfayı birincil anahtardan okur (EventQueryPlanIT). Her yazmada bakımı ödeniyordu.
drop index concurrently if exists event_provider_id_idx;
