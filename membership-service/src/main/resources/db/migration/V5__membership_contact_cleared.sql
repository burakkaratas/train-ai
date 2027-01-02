-- step-15.8 (ADR-0108): e-posta ve dil yalnızca Keycloak'ta. Bu sürüm sütunları ne yazar ne okur; var olan değerler
-- burada silinir. Sütunlar eski podlar için kalır, sonraki sürümün daraltmasında kalkar (ADR-0068).
--
-- Bu dosya uygulandıktan sonra DEĞİŞTİRİLMEZ (ADR-0023); değişiklik yeni bir dosyayla (V6__...).
update membership set contact_email = null, contact_locale = null
 where contact_email is not null or contact_locale is not null;
