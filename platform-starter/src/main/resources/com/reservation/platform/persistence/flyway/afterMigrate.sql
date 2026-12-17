-- Flyway callback (ADR-0023): her migrate'ten sonra, sahip rolüyle çalışır. Platformdan gelir, her serviste aynı.
--
-- Hazırlık betiğindeki varsayılan yetkiler (ALTER DEFAULT PRIVILEGES) sahibin açtığı HER tabloya uygulanır; Flyway'in
-- kendi geçmiş tablosu da buna dahildir. Uygulama bu tabloyu okuyabilir ama değiştirememelidir: geçmiş silinirse
-- Flyway migration'ları yeniden çalıştırmaya kalkar.
REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON "${flyway:defaultSchema}"."${flyway:table}" FROM "${application_role}";
