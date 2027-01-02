-- step-15.8 (ADR-0108): e-posta ve dil yalnızca Keycloak'ta. Bu sürüm sütunları ne yazar ne okur; var olan değerler
-- burada silinir.
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V15__...).
--
-- Sütunlar kalır: göç yeni sürümün ilk podunda çalışır, o sırada eski podlar bu sütunlara yazıp onlardan okur
-- (genişlet/daralt, ADR-0068). Geçiş boyunca eski podun yazdığı değer sütunla birlikte sonraki sürümün daraltmasında
-- gider. Tek ifade: tablo bugün küçük; büyük tabloda partition partition, küçük işlemlerle yapılırdı.
update booking set contact_email = null, contact_locale = null
 where contact_email is not null or contact_locale is not null;
