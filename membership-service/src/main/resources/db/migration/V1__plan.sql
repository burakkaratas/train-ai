-- Üyelik planları (ADR-0101, ADR-0103). Domain'deki Plan ve PlanVersion'ın karşılığı.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V2__...).
create table plan (
    -- UUID v7 (PlanId): zamana göre sıralı; liste bu sırayla sayfalanır.
    id          uuid         primary key,
    -- Keycloak'taki sağlayıcı (token'daki sub). Kullanıcı tablosu bu serviste yok: yabancı anahtar yok.
    provider_id uuid         not null,
    name        varchar(100) not null,
    created_at  timestamptz  not null,
    -- Kapatılmış plan yeni üye almaz; yeniden açılmaz.
    closed_at   timestamptz,
    -- Planın kaç kez değiştiği (yeni sürüm, kapatma): ETag ve If-Match (ADR-0028). Sürümün numarası değil.
    revision    bigint       not null default 0 check (revision >= 0)
);

-- Sağlayıcının planları, kimlik sırasıyla sayfa sayfa (müşteri artan, sağlayıcının kendi listesi azalan okur).
create index plan_provider_id_idx on plan (provider_id, id);

-- Yayınlanmış sürümler. Yürürlükteki sürüm numarası en büyük olandır; ayrıca yazılmaz, iki kayıt ayrışamaz.
create table plan_version (
    plan_id            uuid          not null references plan (id),
    number             integer       not null check (number >= 1),
    -- Dönemlik ücret (numeric(12, 2), ISO 4217). Ücretsiz plan yok: ödeme sıfır tutar almaz.
    price_amount       numeric(12, 2) not null check (price_amount > 0),
    price_currency     char(3)       not null,
    period_months      integer       not null check (period_months between 1 and 12),
    discount_percent   integer       not null check (discount_percent between 0 and 99),
    early_access_hours integer       not null check (early_access_hours between 0 and 720),
    -- Müşteri başına açık tutma kotası; boşsa sistemin taban sınırı geçerli (step-15.5).
    max_open_holds     integer       check (max_open_holds between 1 and 100),
    published_at       timestamptz   not null,
    -- Aynı numara iki kez yazılamaz; "yürürlükteki sürüm" bu indeksin sonundan okunur.
    primary key (plan_id, number)
);

-- Yayınlanan sürüm değişmez. Varsayılan yetkiler (hazırlık betiği) uygulamaya UPDATE ve DELETE de verir; bu tabloda geri
-- alınır: üyenin ödediği ücret, uygulamada hata olsa da sonradan değiştirilemez.
revoke update, delete on plan_version from "${application_role}";
