-- Hata kataloğunun veritabanı katmanı (ADR-0026). Platformun migration'ı: veritabanı olan her servisin kendi şemasında,
-- servisin migration'larından ayrı bir geçmişle (platform_schema_history) çalışır. Numaraları servisinkilerle çakışmaz.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V2__...).
--
-- Tablo yalnızca DEĞİŞİKLİKLERİ tutar, boş başlar: asıl mesajlar servisin ve platformun errors/*.properties
-- dosyalarındadır. Bir satır, aynı kodun aynı dildeki dosya mesajının yerine geçer; silinince dosyadaki geri gelir.
create table error_message (
    -- Hata kodu (EVT-BUS-0001) ya da başka bir katalog anahtarı (problem.title.404). Var olduğunu API denetler.
    code       varchar(64)   not null,
    -- Dilin kodu: tr, en. Bölge yok (en-GB değil): katalog dosyaları da dil başına.
    locale     varchar(8)    not null check (locale ~ '^[a-z]{2,3}$'),
    -- Java MessageFormat: {0}, {1}; kesme işareti iki kez yazılır. Biçimi API denetler, okurken de yeniden denenir.
    message    varchar(1000) not null check (btrim(message) <> ''),
    updated_at timestamptz   not null default now(),
    -- Değiştiren yönetici: Keycloak'taki kimliği (token'daki sub).
    updated_by uuid          not null,
    primary key (code, locale)
);
