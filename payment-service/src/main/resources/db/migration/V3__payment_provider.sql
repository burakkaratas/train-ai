-- step-05.15 (ADR-0057): ödemenin sağlayıcısı, raporlamanın güvenlik anahtarı: rezervasyonun sağlayıcısı (etkinliğin
-- sağlayıcısı ya da kaynağın sahibi; Keycloak'ta PROVIDER rolündeki kullanıcı). Ödeme sağlayıcısı DEĞİL: o
-- PaymentProvider, işlemin kimliği provider_reference. Ad bütün servislerde ve olaylarda aynı: provider_id = sub.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ; değişiklik yeni bir dosyayla yapılır (V4__...).
--
-- Genişlet, doldur, daralt (parallel change). Sütun şimdilik boş olabilir: yeni ödemede booking gönderir; eski
-- ödemelere booking'in doldurma işi yazar (POST /payments/provider-assignments). NOT NULL, doldurma bittikten sonraki
-- bir göçte (daraltma; ADR-0057). Varsayılansız ve boş olabilen sütun: tablo yeniden yazılmaz.
alter table payment add column provider_id uuid;
