-- step-15.8 (ADR-0108): kendi kaydolan kullanıcının adı e-postasıdır (ADR-0102). Denetim satırında bundan sonra adın
-- yerine kimliği yazılır (AuditInterceptor); eski satırlar burada düzeltilir. Kimin yaptığı kaybolmaz: actor_id aynı.
--
-- Tablo yalnızca eklenir (V5); tetikleyici V5'in öngördüğü gibi bilerek, yalnızca bu düzeltme için ve aynı transaction'da
-- kapatılıp açılır. Göç düşerse tetikleyici de eski halinde kalır.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V7__...).
alter table audit_event disable trigger audit_event_no_change;
update audit_event set actor_name = actor_id::text where actor_name like '%@%';
alter table audit_event enable trigger audit_event_no_change;
