#!/usr/bin/env bash
# Chart'ların kalitesi (ADR-0050): bağımlılıklar, helm lint --strict, her ortamın render edilmiş manifestleri ve
# Kubernetes şemasına karşı doğrulama (kubeconform). Çıktı build/k8s/env-<ortam>/ altında; CI Trivy'yi bu klasörde çalıştırır.
#
#   infra/k8s/check-charts.sh
#
# Render hatası (eksik zorunlu değer, şablon hatası) betiği düşürür. Trivy'nin depo taramasında render edilemeyen
# chart yalnızca bir uyarıyla atlanır; burada atlanmaz.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"

KUBERNETES_VERSION=1.36.4
# kubeconform imajından: yerelde ve CI'da aynı sürüm. Windows'ta Go'nun DNS istemcisi bağdaştırıcıların bütün DNS
# sunucularını dener; biri erişilemezse (burada Wi-Fi'ın ikinci sunucusu) şema indirilemiyordu. Docker'ın DNS'i host'unkini kullanır.
KUBECONFORM_IMAGE=ghcr.io/yannh/kubeconform:v0.8.0@sha256:faffaf43f95aa6425306e1ab8d6fcad72acb9049158f38e574c085ea1ec0f64e
SERVICES=(api-gateway inventory-service booking-service payment-service notification-service saga-service membership-service reporting-service backoffice-service web-bff)
OUT=build/k8s
SCHEMA_CACHE=build/kubeconform-cache
INFRA_FILES=(
  --set-file postgres.initScript=infra/postgres/init/10-service-schemas.sh
  --set-file redis.startScript=infra/redis/start.sh
  --set-file keycloak.realm=infra/keycloak/reservation-realm.json
  --set-file otel.collectorConfig=infra/otel/collector.yaml
  --set-file otel.lokiConfig=infra/lgtm/loki-config.yaml
  # ADR-0062, ADR-0063: Prometheus yapılandırması ve kuralları, Grafana veri kaynakları (Chart.yaml'daki kurulum komutuyla aynı liste).
  --set-file otel.prometheusConfig=infra/lgtm/prometheus.yaml
  --set-file otel.prometheusRules=infra/lgtm/rules/reservation.yaml
  --set-file otel.grafanaDatasources=infra/lgtm/grafana-datasources.yaml
  # ADR-0090: pano sağlayıcısı ve panolar (compose'un bağladığı dosyalar); panolar aşağıda, dosya başına bir --set-file.
  --set-file otel.grafanaDashboardProvider=infra/lgtm/grafana/provisioning/dashboards/reservation.yaml
  # ADR-0086: ClickHouse'un kullanıcıları ve sunucu ayarı (compose ve testlerle aynı dosyalar).
  --set-file clickhouse.users=infra/clickhouse/users.xml
  --set-file clickhouse.config=infra/clickhouse/config.xml
)
for dashboard in infra/lgtm/grafana/dashboards/*.json; do
  # Anahtardaki nokta Helm'de yol ayırıcı: \. ile kaçırılır (ConfigMap'in anahtarı dosyanın adı).
  INFRA_FILES+=(--set-file "otel.grafanaDashboards.$(basename "$dashboard" .json)\.json=$dashboard")
done

echo "==> Bağımlılıklar"
infra/helm/build-dependencies.sh

echo "==> helm lint --strict"
helm lint --strict infra/helm/reservation-lib
helm lint --strict infra/helm/reservation-infra "${INFRA_FILES[@]}"
helm lint --strict infra/helm/reservation-kind-gateway
for environment in dev test prod; do
  helm lint --strict infra/helm/reservation -f "infra/helm/reservation/values-$environment.yaml"
done
# Servis chart'ı tek başına da kurulabilmeli: umbrella'nın global değerleriyle.
for service in "${SERVICES[@]}"; do
  helm lint --strict "$service/helm" -f infra/helm/reservation/values.yaml -f infra/helm/reservation/values-test.yaml
done

echo "==> Render ($OUT)"
rm -rf "$OUT"
# Ortam klasörü "env-" ile başlar: Trivy kök dosya sistemindeki gibi "dev" adlı klasörü (/dev) sessizce atlar.
for environment in dev test prod; do
  helm template reservation infra/helm/reservation -n reservation --kube-version "$KUBERNETES_VERSION" \
    -f "infra/helm/reservation/values-$environment.yaml" --set global.image.tag=check \
    --output-dir "$OUT/env-$environment" >/dev/null
done
helm template reservation-infra infra/helm/reservation-infra -n reservation --kube-version "$KUBERNETES_VERSION" \
  "${INFRA_FILES[@]}" --output-dir "$OUT/infra" >/dev/null
# kind'ın Gateway'i (EnvoyProxy, GatewayClass, Gateway); şemaları CRD kataloğundan.
helm template reservation-kind-gateway infra/helm/reservation-kind-gateway -n reservation \
  --kube-version "$KUBERNETES_VERSION" --output-dir "$OUT/infra" >/dev/null

echo "==> Bağlantı bütçesi (ADR-0073)"
# Σ_servis (kopya + maxSurge) × havuz + kayıt servisi + superuser_reserved_connections (3) + yedek (bakım, pg_stat: 10)
# ≤ global.datasource.maxConnections. Girdiler render edilmiş manifestlerden: Deployment'ın replicas ve maxSurge'ü
# (canary açıksa onun Deployment'ı da aynı dosyada), ConfigMap'in SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE'ı (yoksa
# platformun varsayılanı 10), kayıt servisinin APICURIO_DATASOURCE_JDBC_MAX_SIZE'ı. Veritabanı olmayan servis (gateway) sayılmaz.
RESERVED=3
SPARE=10
PLATFORM_POOL=10
registry_pool=$(awk '/APICURIO_DATASOURCE_JDBC_MAX_SIZE/ {getline; gsub(/"/, "", $2); print $2}' "$OUT/infra/reservation-infra/templates/registry.yaml")
infra_max=$(grep -oE 'max_connections=[0-9]+' "$OUT/infra/reservation-infra/templates/postgres.yaml" | cut -d= -f2)
for environment in dev test prod; do
  values="infra/helm/reservation/values-$environment.yaml"
  max=$(awk '/^ *maxConnections:/ {gsub(/"/, "", $2); print $2}' "$values")
  [[ -n "$max" ]] || { echo "$values: global.datasource.maxConnections yok"; exit 1; }
  total=$((RESERVED + SPARE + registry_pool))
  detail=""
  for file in "$OUT/env-$environment"/reservation/charts/*/templates/*.yaml; do
    read -r slots pool < <(awk -v pool="$PLATFORM_POOL" '
      function flush() { if (kind == "Deployment") slots += replicas + surge; kind = ""; replicas = 0; surge = 0 }
      /^---/ { flush(); next }
      /^kind: / { kind = $2 }
      /^  replicas: / { replicas = $2 }
      /maxSurge: / { surge = $2 }
      /SPRING_DATASOURCE_URL:/ { db = 1 }
      /SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE:/ { gsub(/"/, "", $2); pool = $2 }
      END { flush(); if (db) print slots, pool; else print 0, 0 }' "$file")
    if (( slots > 0 )); then
      total=$((total + slots * pool))
      detail+=" $(basename "$(dirname "$(dirname "$file")")")=${slots}×${pool}"
    fi
  done
  echo "  $environment:${detail} + kayıt $registry_pool + ayrılmış $RESERVED + yedek $SPARE = $total / $max"
  if (( total > max )); then
    echo "  $environment: bağlantı bütçesi aşıldı ($total > $max); havuzu ya da kopyayı küçült, maxConnections'ı büyüt"; exit 1
  fi
  if [[ "$environment" != prod && "$max" != "$infra_max" ]]; then
    echo "  $environment: global.datasource.maxConnections ($max) ile reservation-infra'nın max_connections'ı ($infra_max) farklı"; exit 1
  fi
done

echo "==> Gateway süreleri (ADR-0077)"
# Envoy'un gateway rotasındaki varsayılan süresi (eşleşmesiz son kural) gateway'in arka servis read-timeout'undan uzun
# olmalı: yoksa yavaş serviste istemci gateway'in problem+json 504'ü yerine Envoy'un düz metin 504'ünü görür. Yol başına
# kısa kurallar (/v3/api-docs) bilerek daha kısadır ve denetlenmez.
to_ms() { case "$1" in *ms) echo "${1%ms}" ;; *s) echo $(( ${1%s} * 1000 )) ;; *) echo "süre okunamadı: $1" >&2; exit 1 ;; esac; }
gateway_read=$(awk '/read-timeout:/ {print $2; exit}' api-gateway/src/main/resources/application.yaml)
[[ -n "$gateway_read" ]] || { echo "api-gateway application.yaml: read-timeout yok"; exit 1; }
for environment in dev test prod; do
  route=$(awk '/^kind: HTTPRoute/ {r = 1} r && /^    - timeouts:/ {getline; print $2; exit}' \
    "$OUT/env-$environment/reservation/charts/api-gateway/templates/service.yaml")
  [[ -n "$route" ]] || { echo "  $environment: api-gateway HTTPRoute'unda varsayılan süre yok"; exit 1; }
  echo "  $environment: Envoy $route > gateway read-timeout $gateway_read"
  if (( $(to_ms "$route") <= $(to_ms "$gateway_read") )); then
    echo "  $environment: route.timeout ($route) gateway'in read-timeout'undan ($gateway_read) uzun olmalı"; exit 1
  fi
done

echo "==> Keycloak Admin API adresi (ADR-0108)"
# notification-service alıcıyı buradan okur, membership-service hesabı buradan siler. Adres ortamın kendi Keycloak'ı olmalı
# (prod'da cluster dışında): yanlış adres servisi düşürmez, her bildirimi DLT'ye yollar ve hesap hiç silinmez.
for target in {dev,test,prod}/{notification,membership}-service; do
  environment=${target%%/*}
  manifest="$OUT/env-$environment/reservation/charts/${target#*/}/templates/service.yaml"
  internal=$(awk '/RESERVATION_KEYCLOAK_INTERNALURI:/ {gsub(/"/, "", $2); print $2; exit}' "$manifest")
  admin=$(awk '/SPRING_HTTP_SERVICECLIENT_KEYCLOAK_BASE_URL:/ {gsub(/"/, "", $2); print $2; exit}' "$manifest")
  echo "  $target: ${admin:-yok}"
  if [[ -z "$admin" || "$admin" != "${internal/\/realms\//\/admin\/realms\/}" ]]; then
    echo "  $target: Admin API adresi realm'in adresinden ($internal) türemiyor"; exit 1
  fi
done

echo "==> kubeconform (Kubernetes $KUBERNETES_VERSION)"
# Gateway API ve Envoy Gateway kaynaklarının şemaları CRD kataloğundan. İndirilen şemalar önbellekte kalır.
mkdir -p "$SCHEMA_CACHE"
host_path() { if command -v cygpath >/dev/null; then cygpath -m "$ROOT/$1"; else echo "$ROOT/$1"; fi; }
MSYS_NO_PATHCONV=1 docker run --rm --user "$(id -u):$(id -g)" \
  -v "$(host_path "$OUT"):/manifests:ro" -v "$(host_path "$SCHEMA_CACHE"):/cache" \
  "$KUBECONFORM_IMAGE" -cache /cache -strict -summary -kubernetes-version "$KUBERNETES_VERSION" \
  -schema-location default \
  -schema-location 'https://raw.githubusercontent.com/datreeio/CRDs-catalog/main/{{.Group}}/{{.ResourceKind}}_{{.ResourceAPIVersion}}.json' \
  /manifests
