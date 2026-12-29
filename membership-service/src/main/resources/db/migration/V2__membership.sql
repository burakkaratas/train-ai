-- Üyelikler (ADR-0101, ADR-0104). Domain'deki Membership'in karşılığı.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V3__...).
create table membership (
    -- UUID v7 (MembershipId): zamana göre sıralı; liste bu sırayla sayfalanır.
    id                  uuid        primary key,
    -- Keycloak'taki kullanıcılar (token'daki sub); yabancı anahtar yok.
    customer_id         uuid        not null,
    -- Planın sahibi. Plandan okunabilir; burada da durur: "sağlayıcı başına bir açık üyelik" indeksi buna bakar. Planın
    -- sahibi değişmez, ikisi ayrışmaz.
    provider_id         uuid        not null,
    -- Üyenin içinde bulunduğu dönemin sürümü: ücret ve avantajlar oradan, kopyalanmaz (yayınlanan sürüm değişmez).
    plan_id             uuid        not null,
    plan_version        integer     not null,
    status              varchar(16) not null
        check (status in ('PENDING_PAYMENT', 'ACTIVE', 'PAST_DUE', 'EXPIRED', 'CANCELED')),
    -- Dönemin sırası; ücret dönem başına bir kez alınır.
    period              integer     not null check (period >= 1),
    -- Dönemin son ödeme denemesi: sırası, yöntemi, reddedildiyse nedeni.
    payment_attempt     integer     not null check (payment_attempt >= 1),
    payment_method      varchar(32) not null,
    payment_failure     varchar(64),
    -- Doluysa ödemenin sonucu bekleniyor; bu anda hâlâ gelmediyse komut yeniden gönderilir.
    payment_resend_at   timestamptz,
    -- İlk ücret bu ana kadar alınmalı.
    pay_by              timestamptz not null,
    started_at          timestamptz,
    -- Dönemin sonu (hariç); avantajlar buraya kadar.
    valid_until         timestamptz,
    cancel_requested_at timestamptz,
    -- Zamanlanmış işin bu üyeliğe bakacağı an (Membership.dueAt); kapanmış üyelikte yok.
    due_at              timestamptz,
    created_at          timestamptz not null,
    updated_at          timestamptz not null,
    -- Her değişiklikte artar; olay taşır, kopyayı tutan yalnızca daha yenisini yazar.
    revision            bigint      not null check (revision >= 0),
    foreign key (plan_id, plan_version) references plan_version (plan_id, number),
    constraint membership_validity_check check ((started_at is null) = (valid_until is null)),
    constraint membership_started_check check (status not in ('ACTIVE', 'PAST_DUE') or started_at is not null)
);

-- Bir müşterinin bir sağlayıcıda en çok bir açık üyeliği: aynı anda gelen iki istekten biri yazılır
-- (insert ... on conflict do nothing).
create unique index membership_open_key on membership (customer_id, provider_id)
    where status in ('PENDING_PAYMENT', 'ACTIVE', 'PAST_DUE');

-- Müşterinin üyelikleri, yeniden eskiye.
create index membership_customer_id_idx on membership (customer_id, id);

-- Planın üyeleri; yabancı anahtarın indeksi.
create index membership_plan_idx on membership (plan_id, plan_version);

-- Vakti gelenler (MembershipDeadlineJob).
create index membership_due_idx on membership (due_at) where due_at is not null;
