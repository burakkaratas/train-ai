-- Üyeliğin son durumu (ADR-0107): üye, katılan ve ayrılan sayılarının kaynağı. Satırı membership.events'in her olayı ekler;
-- ReplacingMergeTree(version) üyelik başına en yenisini tutar, tekrar ve sıra dışı gelen olay zararsız.
--
-- Tarihçe tablosu yok: başlangıç ve bitiş son durumda durur, "o gün kaç üye vardı?" ikisinden bulunur. membership.events
-- sıkıştırılmış topic: baştan okununca yalnızca son hâller gelir, tablo onlardan eksiksiz yeniden kurulur.
--
-- Üyenin kimliği (customer_id) yazılmaz: rapor kişileri değil sayıları gösterir.
CREATE TABLE IF NOT EXISTS membership_current
(
    provider_id UUID,
    membership_id UUID,
    plan_id UUID,
    status LowCardinality(String),
    started_at DateTime64(3, 'UTC'),
    ended_at Nullable(DateTime64(3, 'UTC')),
    cancel_requested Bool,
    version UInt64,
    message_id UUID
)
ENGINE = ReplacingMergeTree(version)
ORDER BY (provider_id, membership_id);
