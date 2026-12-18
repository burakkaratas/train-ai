-- Rezervasyon tablosu (ADR-0046). Domain'deki Booking kaydının karşılığı.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V2__...).
create table booking (
    -- UUID v7 (BookingId): zamana göre sıralı; liste bu sırayla sayfalanır.
    id             uuid          primary key,
    -- Keycloak'taki kullanıcı (token'daki sub). Kullanıcı tablosu bu serviste yok: yabancı anahtar yok.
    customer_id    uuid          not null,
    kind           varchar(16)   not null check (kind in ('SLOT', 'QUANTITY', 'RANGE')),
    -- inventory'deki tutma. Bir tutmanın en çok bir rezervasyonu: aynı anda gelen iki istekten biri yazılır
    -- (insert ... on conflict do nothing), tekrarlanan istek aynı rezervasyonu bulur.
    hold_id        uuid          not null constraint booking_hold_id_key unique,
    -- Tutmanın bağlı olduğu yer; inventory başka bir serviste, yabancı anahtar yok.
    event_id       uuid,
    section        varchar(16),
    resource_id    uuid,
    -- Fiyat inventory'nin teklifinden; inventory'deki sütunla aynı biçim (numeric(12, 2), ISO 4217).
    price_amount   numeric(12, 2) not null check (price_amount >= 0),
    price_currency char(3)        not null,
    -- Yazılan tek durum PENDING_PAYMENT; EXPIRED okurken hesaplanır. Ödeme step-05.5'te yeni bir durum ekler (V2).
    status         varchar(16)   not null check (status in ('PENDING_PAYMENT')),
    expires_at     timestamptz   not null,
    created_at     timestamptz   not null,
    -- Türün gerektirdiği adres dolu, diğerleri boş (domain'deki HoldRef'in kopyası, ikinci savunma hattı).
    constraint booking_target_check check (
        (kind = 'SLOT' and event_id is not null and section is null and resource_id is null)
        or (kind = 'QUANTITY' and event_id is not null and section is not null and resource_id is null)
        or (kind = 'RANGE' and resource_id is not null and event_id is null and section is null))
);

-- "Müşterinin rezervasyonları", kimlik sırasıyla sayfa sayfa: where customer_id = ? and id > ? order by id.
create index booking_customer_id_idx on booking (customer_id, id);
