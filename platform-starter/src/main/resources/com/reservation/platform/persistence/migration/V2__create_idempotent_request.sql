-- Tekrarlanabilir istekler (ADR-0047): Idempotency-Key başlığıyla gelen isteğin sonucu. Platformun migration'ı:
-- veritabanı olan her servisin kendi şemasında, servisin migration'larından ayrı bir geçmişle.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V3__...).
--
-- Bir satır, bir çağıranın bir anahtarla yaptığı bir istektir. İstek işlenirken IN_PROGRESS, bitince COMPLETED ve
-- sonucu. İş hatayla biterse satır silinir: aynı anahtarla yeniden denemek işi yeniden çalıştırır.
create table idempotent_request (
    -- Kimin, hangi işlem için: "payments:booking-service", "booking-payment:<kullanıcı>". Başka bir çağıranın aynı
    -- anahtarı ayrı bir istektir.
    scope           varchar(128) not null,
    -- İstemcinin ürettiği anahtar (genellikle UUID); 1-255 görünür ASCII karakter, platform denetler.
    idempotency_key varchar(255) not null,
    -- İsteğin gövdesinin SHA-256 özeti: aynı anahtar başka bir istekle gelirse 422.
    fingerprint     char(64)     not null,
    state           varchar(16)  not null check (state in ('IN_PROGRESS', 'COMPLETED')),
    -- Sonuç (JSON); COMPLETED satırda dolu.
    result          text,
    created_at      timestamptz  not null default now(),
    primary key (scope, idempotency_key),
    check ((state = 'COMPLETED') = (result is not null))
);

-- Süresi geçenleri silmek için (step-05.6'da zamanlanmış iş): where created_at < now() - interval '24 hours'.
create index idempotent_request_created_at_idx on idempotent_request (created_at);
