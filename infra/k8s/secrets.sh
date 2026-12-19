#!/usr/bin/env bash
# Yerel ve CI cluster'ının sırları (ADR-0050). Chart'lar Secret yaratmaz, yalnızca adlarını bilir; burada compose'un
# yerel varsayılanlarıyla (infra/compose.yaml) yaratılır. Değiştirmek için ortam değişkeni (INVENTORY_DB_PASSWORD, ...)
# ya da infra/.env (compose'la aynı dosya, git'e girmez). Üretimde Secret'ları Terraform yaratır (step-05.13).
#
#   infra/k8s/secrets.sh            reservation namespace'inde; var olan Secret güncellenir
#
# Servisin Secret'ı (<servis>-secrets) /run/secrets'a dosya olarak bağlanır: anahtar ayarın adı (ADR-0045).
set -euo pipefail

NAMESPACE="${NAMESPACE:-reservation}"
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"

# infra/.env varsa (compose'un okuduğu dosya) aynı değerler kullanılır.
if [[ -f "$ROOT/infra/.env" ]]; then
  set -a
  # shellcheck disable=SC1091
  source "$ROOT/infra/.env"
  set +a
fi

# apply <ad> <anahtar=değer>...: Secret'ı yaratır ya da günceller (kubectl apply, değer günlüğe yazılmaz).
apply() {
  local name="$1"
  shift
  local args=()
  for pair in "$@"; do
    args+=(--from-literal="$pair")
  done
  kubectl create secret generic "$name" -n "$NAMESPACE" "${args[@]}" --dry-run=client -o yaml \
    | kubectl apply -f - >/dev/null
  echo "  secret/$name"
}

services=(inventory booking payment notification)

# Altyapı (infra/helm/reservation-infra): PostgreSQL'in yöneticisi ve servis rolleri, Redis kullanıcıları, Keycloak.
postgres=(POSTGRES_PASSWORD="${POSTGRES_PASSWORD:-postgres}")
redis=(REDIS_ADMIN_PASSWORD="${REDIS_ADMIN_PASSWORD:-admin}")
for service in "${services[@]}"; do
  upper="${service^^}"
  db="${upper}_DB_PASSWORD"
  owner="${upper}_OWNER_DB_PASSWORD"
  cache="${upper}_REDIS_PASSWORD"
  postgres+=("$db=${!db:-$service}" "$owner=${!owner:-${service}_owner}")
  redis+=("$cache=${!cache:-$service}")
done
apply postgres-secrets "${postgres[@]}"
apply redis-secrets "${redis[@]}"
apply keycloak-secrets \
  KC_DB_PASSWORD="${KEYCLOAK_DB_PASSWORD:-keycloak}" \
  KC_BOOTSTRAP_ADMIN_PASSWORD="${KEYCLOAK_ADMIN_PASSWORD:-admin}"

# Servisler: veritabanı (uygulama ve Flyway), Redis ve servis istemcisinin gizli anahtarı.
for service in "${services[@]}"; do
  upper="${service^^}"
  db="${upper}_DB_PASSWORD"
  owner="${upper}_OWNER_DB_PASSWORD"
  cache="${upper}_REDIS_PASSWORD"
  client="${upper}_CLIENT_SECRET"
  apply "$service-service-secrets" \
    spring.datasource.password="${!db:-$service}" \
    spring.flyway.password="${!owner:-${service}_owner}" \
    spring.data.redis.password="${!cache:-$service}" \
    spring.security.oauth2.client.registration.reservation-service.client-secret="${!client:-$service-service}"
done
apply api-gateway-secrets \
  spring.security.oauth2.client.registration.reservation-service.client-secret="${API_GATEWAY_CLIENT_SECRET:-api-gateway}"
