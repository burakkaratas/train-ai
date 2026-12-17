-- step-04.7: rol ORGANIZER -> PROVIDER (ADR-0035). Sütun ve indeksin adı da değişiyor.
--
-- V1 değiştirilmez: onu uygulamış veritabanı açılmaz (ADR-0023). Yeniden adlandırma yalnızca katalogda bir değişiklik;
-- PostgreSQL tabloyu yeniden yazmaz, veri taşınmaz, büyük tabloda da anlık.
--
-- Sıfır kesintili dağıtımda bu tek adım yetmez: eski sürüm açıkken hâlâ organizer_id okur ve yazar. Doğru sıra
-- genişlet, taşı, daralt (ADR-0031): yeni sütun, iki yere yazma, sonra eskisinin silinmesi. Henüz üretim yok.
alter table event rename column organizer_id to provider_id;
alter index event_organizer_id_idx rename to event_provider_id_idx;
