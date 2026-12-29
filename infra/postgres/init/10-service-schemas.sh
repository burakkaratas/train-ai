#!/usr/bin/env bash
# Servislerin veritabanı hazırlığı (ADR-0022, ADR-0023): tek veritabanı (reservation), servis başına bir şema ve iki rol.
#
# PostgreSQL resmi imajı bu klasördeki betikleri yalnızca veri klasörü BOŞKEN, ilk açılışta bir kez çalıştırır
# (/docker-entrypoint-initdb.d). Değiştirdikten sonra yeniden çalışması için: docker compose down -v
#
# Aynı betik testlerde de çalışır (platform-starter testFixtures: ReservationPostgres): test ile yerel ortam aynı rolleri,
# şemaları ve yetkileri kullanır.
#
# Yetki modeli (inventory için; diğer servisler aynı):
#   * inventory_owner: şemanın sahibi. Yalnızca Flyway bununla bağlanır; tabloları o açar, değiştirir (DDL).
#   * inventory: uygulamanın rolü. Tablolarda yalnızca SELECT, INSERT, UPDATE, DELETE; tablo açamaz, silemez, değiştiremez.
#     Uygulamada bir SQL injection olsa bile şema bozulamaz.
#   * Başka bir servisin şemasına iki rolün de erişimi yoktur ("permission denied for schema"). Servisler birbirinin
#     tablolarını okuyamaz; veri API ya da olay (step-08) ile paylaşılır.
#   * public şeması ve veritabanının kendisi kimseye varsayılan olarak açık değildir.
set -euo pipefail

services=(inventory booking payment notification saga membership)

psql_admin() {
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" "$@"
}

# PostgreSQL 15'ten beri public şemasında CREATE yetkisi zaten yok; USAGE de kaldırılır. Veritabanına bağlanma
# (CONNECT) ve geçici tablo (TEMP) yetkisi de herkesten alınır, servislere tek tek verilir. Bakım veritabanına
# (postgres) da varsayılan olarak herkes bağlanabilir; o da kapatılır.
psql_admin -v db="$POSTGRES_DB" <<'SQL'
REVOKE ALL ON SCHEMA public FROM PUBLIC;
REVOKE ALL ON DATABASE :"db" FROM PUBLIC;
REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
SQL

# Eklentiler (ADR-0036): ayrı bir "extensions" şemasında, yönetici kurar. Şema sahipleri eklenti kuramaz (veritabanında
# CREATE yetkileri yok); göçleri yalnızca kullanır. btree_gist: uuid gibi düz tipler için GiST operatör sınıfları; bir
# dışlama kısıtı "aynı kaynak VE kesişen aralık" der. Servis şemalarına kurulmaz: dört kopya olurdu ve şemayı silen göç
# eklentiyi de silerdi.
psql_admin <<'SQL'
CREATE SCHEMA extensions;
REVOKE ALL ON SCHEMA extensions FROM PUBLIC;
CREATE EXTENSION btree_gist SCHEMA extensions;
-- Sorgu istatistikleri (ADR-0052): her sorgu kalıbının çağrı sayısı, toplam ve ortalama süresi. Sunucu kütüphaneyi
-- açılışta yükler (shared_preload_libraries: compose, Helm, ReservationPostgres); görünümü yönetici okur:
--   select calls, round(mean_exec_time::numeric, 2) ms, query from extensions.pg_stat_statements order by 2 desc;
CREATE EXTENSION pg_stat_statements SCHEMA extensions;
SQL

for service in "${services[@]}"; do
  # Parolalar ortamdan: INVENTORY_DB_PASSWORD (uygulama), INVENTORY_OWNER_DB_PASSWORD (Flyway), ... Yoksa yerel varsayılan:
  # rolün adı (inventory, inventory_owner).
  app_variable="${service^^}_DB_PASSWORD"
  owner_variable="${service^^}_OWNER_DB_PASSWORD"
  # psql değişkenleri (:"ad" tanımlayıcı, :'değer' metin olarak) güvenli tırnaklanır; parola SQL'e elle eklenmez.
  psql_admin \
    -v schema="$service" \
    -v app="$service" \
    -v owner="${service}_owner" \
    -v app_password="${!app_variable:-$service}" \
    -v owner_password="${!owner_variable:-${service}_owner}" \
    -v db="$POSTGRES_DB" <<'SQL'
CREATE ROLE :"owner" LOGIN PASSWORD :'owner_password';
CREATE ROLE :"app" LOGIN PASSWORD :'app_password';
GRANT CONNECT ON DATABASE :"db" TO :"owner", :"app";

CREATE SCHEMA :"schema" AUTHORIZATION :"owner";
-- USAGE: şemadaki nesneleri adıyla bulabilir. CREATE verilmez: uygulama tablo açamaz.
GRANT USAGE ON SCHEMA :"schema" TO :"app";
-- Eklentinin operatör sınıflarını tablo açarken sahibi kullanır. Uygulamaya gerekmez: INSERT kısıtı yetki denetimsiz
-- işletir.
GRANT USAGE ON SCHEMA extensions TO :"owner";

-- Sahibin İLERİDE açacağı her tablo ve sequence için uygulamaya verilecek yetkiler. Flyway her migration'dan sonra
-- GRANT yazmak zorunda kalmaz; unutulan bir GRANT uygulamayı üretimde kırmaz.
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA :"schema"
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO :"app";
ALTER DEFAULT PRIVILEGES FOR ROLE :"owner" IN SCHEMA :"schema"
  GRANT USAGE, SELECT ON SEQUENCES TO :"app";

ALTER ROLE :"owner" SET search_path = :"schema";
ALTER ROLE :"app" SET search_path = :"schema";
SQL
done

# Şema kayıt servisi (ADR-0072): Apicurio Registry tablolarını kendisi açar ve göçlerini kendisi yapar (DDL); servislerin
# sahip/uygulama ayrımı burada yok, tek rol şemanın sahibi. Başka şemalara erişimi yok. Var olan bir veritabanına
# (veri klasörü dolu, betik çalışmaz) elle: arch/steps/step-08.2.md "Kendin dene".
psql_admin \
  -v schema=registry \
  -v role=registry \
  -v password="${REGISTRY_DB_PASSWORD:-registry}" \
  -v db="$POSTGRES_DB" <<'SQL'
CREATE ROLE :"role" LOGIN PASSWORD :'password';
GRANT CONNECT ON DATABASE :"db" TO :"role";
CREATE SCHEMA :"schema" AUTHORIZATION :"role";
ALTER ROLE :"role" SET search_path = :"schema";
SQL
