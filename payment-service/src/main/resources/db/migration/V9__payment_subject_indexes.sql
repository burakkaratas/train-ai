-- step-15.4 (ADR-0104): konunun indeksleri. payment doluyken yazmayı kilitlememek için CONCURRENTLY (ADR-0052); Flyway bu
-- göçü işlem dışında çalıştırır (V9__payment_subject_indexes.sql.conf). Yarıda kalan indeks geçersiz (INVALID) kalır; önceki
-- "drop ... if exists" yeniden çalıştırmayı güvenli yapar.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V10__...).

-- Bir üyelik döneminin en çok bir etkin ödemesi: rezervasyondaki payment_active_booking_key'in karşılığı.
drop index concurrently if exists payment_active_membership_key;
create unique index concurrently payment_active_membership_key on payment (membership_id, membership_period)
    where status in ('PENDING', 'CAPTURED') and membership_id is not null and membership_period is not null;

-- Rezervasyonun ödemeleri (V2'nin payment_booking indeksi): booking_id artık boş olabilir, üyelik ücretleri indekste yer
-- tutmasın. Önce yenisi kurulur, sonra eskisi kalkar: sorgu arada indekssiz kalmaz.
drop index concurrently if exists payment_booking_history;
create index concurrently payment_booking_history on payment (booking_id, created_at) where booking_id is not null;
drop index concurrently if exists payment_booking;
