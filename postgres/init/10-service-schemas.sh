#!/usr/bin/env bash
# Servislerin veritabanı hazırlığı (ADR-0022): tek veritabanı (ticketing), servis başına bir rol ve o role ait bir şema.
#
# PostgreSQL resmi imajı bu klasördeki betikleri yalnızca veri klasörü BOŞKEN, ilk açılışta bir kez çalıştırır
# (/docker-entrypoint-initdb.d). Değiştirdikten sonra yeniden çalışması için: docker compose down -v
#
# Aynı betik testlerde de çalışır (platform-starter testFixtures: TicketingPostgres): test ile yerel ortam aynı rolleri,
# şemaları ve yetkileri kullanır.
#
# Yetki modeli:
#   * Her servis kendi rolüyle bağlanır ve yalnızca kendi şemasının sahibidir: orada tablo açar, okur, yazar.
#   * Başka bir servisin şemasına erişim yetkisi yoktur ("permission denied for schema"). Servisler birbirinin
#     tablolarını okuyamaz; veri API ya da olay (step-08) ile paylaşılır.
#   * public şeması ve veritabanının kendisi kimseye varsayılan olarak açık değildir.
set -euo pipefail

services=(event booking payment notification)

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

for service in "${services[@]}"; do
  # Parola ortamdan: EVENT_DB_PASSWORD, BOOKING_DB_PASSWORD, ... Yoksa yerel varsayılan: servisin adı.
  variable="${service^^}_DB_PASSWORD"
  password="${!variable:-$service}"
  # psql değişkenleri (:"ad" tanımlayıcı, :'değer' metin olarak) güvenli tırnaklanır; parola SQL'e elle eklenmez.
  psql_admin -v role="$service" -v password="$password" -v db="$POSTGRES_DB" <<'SQL'
CREATE ROLE :"role" LOGIN PASSWORD :'password';
GRANT CONNECT ON DATABASE :"db" TO :"role";
CREATE SCHEMA :"role" AUTHORIZATION :"role";
ALTER ROLE :"role" SET search_path = :"role";
SQL
done
