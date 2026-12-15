-- Etkinlik tablosu (ADR-0023). Domain'deki Event kaydının (record) karşılığı; adapter step-02.3'te gelir.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ: Flyway her açılışta dosyanın checksum'ını geçmiş tablosuyla karşılaştırır,
-- farklıysa uygulama açılmaz. Değişiklik yeni bir dosyayla yapılır (V2__...).
--
-- Kısıtlar domain kurallarının bir kopyasıdır, ikinci savunma hattıdır: domain'i atlayan bir yazma (elle SQL, hatalı
-- bir adapter) bozuk satır bırakamaz. Asıl kural ve kullanıcıya dönen hata kodu domain'dedir (EVT-VAL-...).
create table event (
    -- UUID v7 (EventId): zamana göre sıralı, B-tree indeksine sona eklenir; rastgele UUID v4 gibi sayfa bölmez.
    id           uuid         primary key,
    -- Keycloak'taki kullanıcının kimliği (token'daki sub). Kullanıcı tablosu bu serviste yok: yabancı anahtar yok.
    organizer_id uuid         not null,
    -- Uzunluk API'deki sınırla aynı (CreateEventRequest: @Size(max = 200)).
    name         varchar(200) not null check (btrim(name) <> ''),
    venue        varchar(200) not null check (btrim(venue) <> ''),
    -- timestamptz: an UTC olarak saklanır (java.time.Instant). timestamp (saat dilimsiz) sunucunun saatine göre kayar.
    starts_at    timestamptz  not null,
    capacity     integer      not null check (capacity > 0),
    -- Enum PostgreSQL ENUM tipi değil, metin + check: yeni bir durum eklemek ALTER TYPE gerektirmez, okunur kalır.
    status       varchar(16)  not null check (status in ('DRAFT', 'PUBLISHED', 'CANCELLED'))
);

-- "Organizatörün etkinlikleri" ve taslak görünürlüğü (sahibi görür) bu sütunla süzülür. Sorgular step-02.4'te.
create index event_organizer_id_idx on event (organizer_id);
