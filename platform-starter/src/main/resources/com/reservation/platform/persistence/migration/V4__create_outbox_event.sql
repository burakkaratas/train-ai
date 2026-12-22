-- Transactional Outbox (ADR-0075): yayınlanacak olay, durumu değiştiren işlemle aynı işlemde bu tabloya yazılır. İşlem
-- geri alınırsa olay da yoktur; commit edilirse olay kaybolmaz: yayınlayıcı (platformun OutboxRelay'i) satırı okuyup
-- Kafka'ya gönderir ve gönderildi diye işaretler. Platformun migration'ı: veritabanı olan her servisin kendi şemasında.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V5__...).
create table outbox_event (
    -- Yazılış sırası: yayınlayıcı bu sırayla gönderir. Kimlik sütunu: değeri veritabanı verir, uygulama yazamaz.
    id           bigint generated always as identity primary key,
    -- Olayın kendi kimliği (Avro kaydının eventId'si): tüketici tekrarlanan teslimi bununla ayırır; logda da bu.
    event_id     uuid         not null,
    topic        varchar(249) not null,
    -- Kafka anahtarı: bölümü, dolayısıyla aynı anahtarın olaylarının sırasını belirler (rezervasyonun kimliği).
    message_key  varchar(255) not null,
    -- Avro sınıfının tam adı (com.reservation.events...): yayınlayıcı yükü bu sınıfla okur.
    event_type   varchar(255) not null,
    -- Avro ikili kodlaması, şemasız: kayıt servisine (Apicurio) yazarken gidilmez, işlem ağ beklemez. Şema kimliğini
    -- yayınlayıcının serializer'ı gönderirken ekler.
    payload      bytea        not null,
    -- Olayı yazan isteğin izi (W3C traceparent): yayın başka bir thread'de, sonra olur; iz oradan sürer.
    trace_parent varchar(55),
    created_at   timestamptz  not null default now(),
    -- Kafka'nın onayladığı an; boşsa bekliyor.
    sent_at      timestamptz,
    -- Gönderilemeyecek olay (yük okunamadı, kayıt servisi şemayı reddetti, kayıt çok büyük): kenara konur, sonrakiler
    -- beklemez. Tekrar denemek için failed_at ve error boşaltılır.
    failed_at    timestamptz,
    error        varchar(512),
    check (sent_at is null or failed_at is null),
    check ((failed_at is null) = (error is null))
);

-- Bekleyenler: yayınlayıcının sorgusu (where sent_at is null and failed_at is null order by id). Kısmi: gönderilen
-- satırlar indekste yer tutmaz, tablo büyüse de indeks bekleyen kadar.
create index outbox_event_pending_idx on outbox_event (id) where sent_at is null and failed_at is null;

-- Temizlik: saklama süresi dolan gönderilmiş satırlar (where sent_at <= now() - saklama).
create index outbox_event_sent_at_idx on outbox_event (sent_at) where sent_at is not null;
