-- step-05.11 (ADR-0052): booking aylık partition'lara bölünür. Partition anahtarı birincil anahtarın kendisi: kimlik
-- UUIDv7, ilk 48 biti zaman; bir ayın kimlikleri iki UUID arasında kalır. Birincil anahtar (id) tek başına geçerli
-- kalır: PostgreSQL bölünmüş tablonun her tekil kısıtının partition anahtarını içermesini ister.
--
-- Bedeli: hold_id tekilliği. "Tutma başına tek rezervasyon" kısıtı partition anahtarını içermez, bölünmüş tabloda
-- yazılamaz (partition başına tekillik yetmez: aynı tutma iki ayda iki rezervasyon olurdu). Kural bölünmemiş, küçük
-- bir koruma tablosuna taşınır: booking_hold. Rezervasyon ikisine tek cümlede yazılır (JdbcBookingRepository).
--
-- İleriki ayların partition'larını platform açar (MonthlyPartitions): göçlerden hemen sonra ve her gün.

create table booking_hold (
    -- inventory'deki tutma: en çok bir rezervasyon. Aynı anda gelen iki istekten biri yazılır (on conflict do nothing).
    hold_id    uuid primary key,
    -- Rezervasyon. Yabancı anahtar yok: iki satır tek cümlede yazılır, biri olmadan öbürü kalmaz.
    booking_id uuid not null
);

insert into booking_hold (hold_id, booking_id)
select hold_id, id from booking;

alter table booking drop constraint booking_hold_id_key;

-- Mevcut tablo, içinde bulunulan ayın partition'ı olur; veri kopyalanmaz. Alt sınırı yok (minvalue): daha önceki
-- ayların satırları da onda. Adı ve sınırı göçün çalıştığı aya bağlı, bu yüzden dinamik SQL.
do $$
declare
    this_month  date := date_trunc('month', now() at time zone 'utc')::date;
    first_part  text := format('booking_%s', to_char(this_month, 'YYYY_MM'));
    -- Sonraki ayın ilk milisaniyesinin en küçük UUIDv7'si: 48 bit zaman, sürüm 7, varyant 10, gerisi sıfır.
    -- MonthlyPartitions.lowerBound ile aynı hesap (BookingPartitionIT ikisini karşılaştırır).
    upper_bound uuid := (lpad(to_hex((extract(epoch from this_month + interval '1 month') * 1000)::bigint), 12, '0')
                         || '70008000000000000000')::uuid;
begin
    execute format('alter table booking rename to %I', first_part);
    -- İndeks adları şemada tekil: üst tablo eski adları alacak. Yeni adlar PostgreSQL'in sonraki partition'lara
    -- verdiği adlarla aynı biçimde.
    execute format('alter index booking_pkey rename to %I', first_part || '_pkey');
    execute format('alter index booking_customer_id_idx rename to %I', first_part || '_customer_id_id_idx');

    -- Üst tablo: aynı sütunlar, varsayılanlar ve CHECK kısıtları.
    execute format(
        'create table booking (like %I including defaults including constraints) partition by range (id)', first_part);
    alter table booking add constraint booking_pkey primary key (id);
    -- "Müşterinin rezervasyonları": her partition'da (customer_id, id); sayfa partition'lardan sırayla okunur.
    create index booking_customer_id_idx on booking (customer_id, id);

    -- Bağlamadan önce sınır bir CHECK kısıtı olarak yazılır. ATTACH, tablonun partition sınırına uyduğunu kısıtlardan
    -- çıkarabilirse tabloyu taramaz; yoksa üst tabloyu kilitleyip satır satır tarardı.
    execute format('alter table %I add constraint booking_partition_bound check (id < %L)', first_part, upper_bound);
    execute format(
        'alter table booking attach partition %I for values from (minvalue) to (%L)', first_part, upper_bound);
    execute format('alter table %I drop constraint booking_partition_bound', first_part);
end
$$;
