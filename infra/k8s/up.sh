#!/usr/bin/env bash
# Yerel ve CI cluster'ı tek komutla (ADR-0050): kind, Envoy Gateway, sırlar, altyapı ve beş servis. Tekrar çalıştırmak
# güvenli: var olan cluster kullanılır, release'ler güncellenir.
#
#   (cd <servis> && ./gradlew bootBuildImage)      her serviste önce imaj: reservation/<servis>:latest
#   infra/k8s/up.sh                                  test ortamı (iki kopya); ENVIRONMENT=dev ile tek kopya
#   infra/smoke/smoke.sh                             gateway üzerinden token -> rezervasyon -> ödeme
#   infra/k8s/down.sh                                cluster'ı sil
#
# Gerekenler: docker, kind, kubectl, helm (sürümler ADR-0050'de). compose'daki Keycloak (8180) ve gateway (8080)
# çalışıyorsa cluster açılmaz: aynı portlar.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"

CLUSTER=reservation
NAMESPACE=reservation
ENVIRONMENT="${ENVIRONMENT:-test}"
ENVOY_GATEWAY_VERSION=v1.10.1
# Envoy Gateway'in kendi imajı ve yönettiği proxy imajı; ikincisi: docker run envoyproxy/gateway:<sürüm> version
ENVOY_IMAGES=("docker.io/envoyproxy/gateway:$ENVOY_GATEWAY_VERSION" docker.io/envoyproxy/envoy:distroless-v1.40.2)
SERVICES=(api-gateway inventory-service booking-service payment-service notification-service)

step() { echo; echo "==> $*"; }

for tool in docker kind kubectl helm; do
  command -v "$tool" >/dev/null || { echo "HATA: $tool bulunamadı" >&2; exit 1; }
done
[[ -f "infra/helm/reservation/values-$ENVIRONMENT.yaml" ]] || { echo "HATA: bilinmeyen ortam: $ENVIRONMENT" >&2; exit 1; }

step "Cluster ($CLUSTER)"
if grep -qx "$CLUSTER" <<<"$(kind get clusters 2>/dev/null)"; then
  echo "  var, kullanılıyor"
else
  for port in 8080 8180; do
    if (exec 3<>"/dev/tcp/127.0.0.1/$port") 2>/dev/null; then
      echo "HATA: localhost:$port kullanımda (compose'daki Keycloak ya da gateway?). Önce durdurun:" >&2
      echo "  docker compose -f infra/compose.yaml -f infra/compose.apps.yaml stop" >&2
      exit 1
    fi
  done
  kind create cluster --config infra/k8s/kind-cluster.yaml --wait 120s
fi
kubectl config use-context "kind-$CLUSTER" >/dev/null
# Pod yalnızca işçi düğümlerine yerleşir; imajlar yalnızca onlara yüklenir.
workers="$(kind get nodes --name "$CLUSTER" | grep worker | paste -sd, -)"
INFRA_FILES=(
  --set-file postgres.initScript=infra/postgres/init/10-service-schemas.sh
  --set-file redis.startScript=infra/redis/start.sh
  --set-file keycloak.realm=infra/keycloak/reservation-realm.json
)

# Dış imajlar host'ta bir kez çekilip düğümlere yüklenir: cluster her açılışta yeniden indirmez, yavaş bir ağda
# Helm'in beklemesi indirmeye takılmaz. Düğümde zaten olan imajı kind atlar.
step "Dış imajlar"
mapfile -t infra_images < <(helm template reservation-infra infra/helm/reservation-infra "${INFRA_FILES[@]}" \
  | sed -nE 's/^ *image: *"?([^" ]+)"?$/\1/p' | sort -u)
for image in "${ENVOY_IMAGES[@]}" "${infra_images[@]}"; do
  docker image inspect "$image" >/dev/null 2>&1 || docker pull -q "$image"
  kind load docker-image "$image" --name "$CLUSTER" --nodes "$workers"
done

step "Envoy Gateway $ENVOY_GATEWAY_VERSION (Gateway API CRD'leri dahil)"
helm upgrade --install eg oci://docker.io/envoyproxy/gateway-helm --version "$ENVOY_GATEWAY_VERSION" \
  -n envoy-gateway-system --create-namespace --wait --timeout 10m
kubectl apply -f infra/k8s/gateway.yaml
kubectl wait --for=condition=Programmed "gateway/reservation" -n "$NAMESPACE" --timeout=180s

step "Sırlar"
infra/k8s/secrets.sh

step "Altyapı: PostgreSQL, Redis, Keycloak"
helm upgrade --install reservation-infra infra/helm/reservation-infra -n "$NAMESPACE" \
  "${INFRA_FILES[@]}" --wait --timeout 10m

# İmajın etiketi kimliğinden: imaj değişince etiket değişir, Helm kopyaları yeniler ("latest" ile yenilemezdi).
step "Servis imajları"
image_tags=()
for service in "${SERVICES[@]}"; do
  id="$(docker image inspect -f '{{.Id}}' "reservation/$service:latest" 2>/dev/null)" \
    || { echo "HATA: reservation/$service:latest yok; önce: (cd $service && ./gradlew bootBuildImage)" >&2; exit 1; }
  tag="local-${id#sha256:}"
  tag="${tag:0:18}"
  docker tag "reservation/$service:latest" "reservation/$service:$tag"
  kind load docker-image "reservation/$service:$tag" --name "$CLUSTER" --nodes "$workers"
  image_tags+=(--set "$service.image.tag=$tag")
done

step "Servisler ($ENVIRONMENT)"
for service in "${SERVICES[@]}"; do
  helm dependency build "$service/helm" >/dev/null
done
helm dependency build infra/helm/reservation >/dev/null
helm upgrade --install reservation infra/helm/reservation -n "$NAMESPACE" \
  -f "infra/helm/reservation/values-$ENVIRONMENT.yaml" "${image_tags[@]}" \
  --wait --timeout 10m

step "Hazır"
kubectl get pods -n "$NAMESPACE" -o wide
echo
echo "Gateway: http://localhost:8080   Keycloak: http://localhost:8180"
echo "Smoke:   infra/smoke/smoke.sh"
