-- Satırın sürümü (ADR-0028): her kaydedilen değişiklikte bir artar (JPA @Version). İstemciye ETag olarak gider ve
-- If-Match ile geri gelir; istemcinin gördüğü hâlin hâlâ güncel olup olmadığını söyler. Var olan satırlar 0'dan başlar.
--
-- Aynı anda gelen iki komutun sırasını sürüm değil satır kilidi belirler (SELECT ... FOR UPDATE). Sürüm, kilit
-- almadan yazan bir koda karşı ikinci savunma hattıdır: UPDATE ... WHERE version = ? eski sürümü ezmez.
alter table event add column version bigint not null default 0 check (version >= 0);
