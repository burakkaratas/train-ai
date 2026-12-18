-- Ödeme tablosu (ADR-0047). Domain'deki Payment kaydının karşılığı.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V2__...).
create table payment (
    -- UUID v7 (PaymentId); sağlayıcıya tekrarlanabilirlik anahtarı olarak da gider.
    id                 uuid           primary key,
    -- booking-service'teki rezervasyon; yabancı anahtar yok.
    booking_id         uuid           not null,
    -- Keycloak'taki kullanıcı (token'daki sub).
    customer_id        uuid           not null,
    -- booking'deki fiyatla aynı biçim (numeric(12, 2), ISO 4217).
    amount             numeric(12, 2) not null check (amount > 0),
    currency           char(3)        not null,
    method             varchar(32)    not null,
    status             varchar(16)    not null
        check (status in ('PENDING', 'CAPTURED', 'DECLINED', 'FAILED', 'REFUNDED')),
    decline_reason     varchar(32),
    provider_reference varchar(64),
    created_at         timestamptz    not null,
    updated_at         timestamptz    not null,
    -- Reddin nedeni yalnızca reddedilende; sağlayıcı kimliği yalnızca para alınmış ya da iade edilmişte.
    constraint payment_decline_reason_check check ((status = 'DECLINED') = (decline_reason is not null)),
    constraint payment_provider_reference_check
        check ((status in ('CAPTURED', 'REFUNDED')) = (provider_reference is not null))
);

-- Bir rezervasyonun en çok bir etkin ödemesi (PaymentStatus.isActive): aynı anda gelen iki ödemeden biri yazılır
-- (insert ... on conflict do nothing), para iki kez alınmaz. Reddedilen ya da sağlayıcıya ulaşamayan ödemeden sonra
-- yenisi açılabilir: o satırlar indekste değil.
create unique index payment_active_booking_key on payment (booking_id) where status in ('PENDING', 'CAPTURED');
