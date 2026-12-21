#!/usr/bin/env bash
# Kesinti testi (ADR-0050): istekler sürerken kopya silinir ve servisler yeniden başlatılır; tek bir istek bile
# başarısız olmamalı. readiness probe'u, preStop'taki bekleme, graceful shutdown, iki kopya ve PodDisruptionBudget
# birlikte sınanır.
#
#   (cd infra/terraform/kind && terraform apply) && infra/k8s/disruption.sh
#
# İstek: gateway -> inventory-service (GET /api/v1/events, müşteri token'ıyla), saniyede yaklaşık on. Kesintiler:
#   1. gateway'in ve inventory'nin birer kopyası silinir (kubectl delete pod)
#   2. inventory ve gateway sırayla yeniden başlatılır (kubectl rollout restart): her kopya bir kez değişir
#   3. canary (ADR-0068): gateway'e aynı imajla bir canary kopyası (terraform -var canary, ağırlık 0), pod hazır olunca 90/10, ağırlık
#      50/50 ve 100/0 (kubectl patch), sonra canary kaldırılır (terraform apply). CANARY=0 ile atlanır.
# Sonuçta 200 dışındaki her yanıt sayılır ve yazılır; biri bile varsa betik 1 ile çıkar.
set -euo pipefail

NAMESPACE="${NAMESPACE:-reservation}"
GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
TOKEN_URL="${TOKEN_URL:-http://localhost:8180/realms/reservation/protocol/openid-connect/token}"
RESULTS="$(mktemp)"
trap 'rm -f "$RESULTS"; [[ -n "${LOAD_PID:-}" ]] && kill "$LOAD_PID" 2>/dev/null || true' EXIT

TOKEN="$(curl -sS --fail -d grant_type=password -d client_id=reservation-dev-cli -d username=ayse -d password=test \
  "$TOKEN_URL" | jq -er .access_token)"

# Arka planda sürekli istek; her satır: saniye ve durum kodu (bağlantı hatası 000).
load() {
  while true; do
    code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -H "Authorization: Bearer $TOKEN" \
      "$GATEWAY_URL/api/v1/events" || true)"
    echo "$(date +%s) $code" >> "$RESULTS"
    sleep 0.1
  done
}

load &
LOAD_PID=$!
sleep 5

echo "==> Birer kopya silinir"
for deployment in api-gateway inventory-service; do
  # İlk kopyanın adı kubectl'den, borusuz: "| head -1" ilk satırdan sonra boruyu kapatır, iki kopyalı Deployment'ta
  # kubectl ikinci satırı yazarken SIGPIPE alır ve pipefail betiği 141 ile düşürür (CI, 02162a5).
  pod="$(kubectl get pods -n "$NAMESPACE" -l "app.kubernetes.io/name=$deployment" -o jsonpath='{.items[0].metadata.name}')"
  kubectl delete -n "$NAMESPACE" "pod/$pod" --wait=false
done
for deployment in api-gateway inventory-service; do
  kubectl rollout status -n "$NAMESPACE" "deployment/$deployment" --timeout=300s
done
# Silinen kopyanın yerine açılanın hazır olması: rollout status yalnızca Deployment'ın durumunu bekler.
kubectl wait -n "$NAMESPACE" --for=condition=Ready pod -l app.kubernetes.io/part-of=reservation,app.kubernetes.io/component!=infrastructure --timeout=300s >/dev/null

echo "==> Yeniden başlatma (rollout restart)"
for deployment in inventory-service api-gateway; do
  kubectl rollout restart -n "$NAMESPACE" "deployment/$deployment"
  kubectl rollout status -n "$NAMESPACE" "deployment/$deployment" --timeout=300s
done
sleep 5

if [[ "${CANARY:-1}" == "1" ]]; then
  TERRAFORM_DIR="${TERRAFORM_DIR:-$(cd "$(dirname "$0")/../terraform/kind" && pwd)}"
  echo "==> Canary (api-gateway, 90/10)"
  # Önce ağırlık 0 (pod hazır olmadan pay verilirse Envoy 503 döner, ADR-0068), pod hazır olunca 90/10.
  (cd "$TERRAFORM_DIR" && terraform apply -input=false -auto-approve -no-color -var='canary={"api-gateway"={weight=0}}' > /dev/null)
  kubectl rollout status -n "$NAMESPACE" deployment/api-gateway-canary --timeout=300s
  kubectl patch httproute -n "$NAMESPACE" api-gateway --type=json \
    -p='[{"op":"replace","path":"/spec/rules/0/backendRefs/0/weight","value":90},{"op":"replace","path":"/spec/rules/0/backendRefs/1/weight","value":10}]' > /dev/null
  weights="$(kubectl get httproute -n "$NAMESPACE" api-gateway -o jsonpath='{.spec.rules[0].backendRefs[*].weight}')"
  [[ "$weights" == "90 10" ]] || { echo "HATA: HTTPRoute ağırlıkları '$weights', beklenen '90 10'" >&2; exit 1; }
  sleep 10
  echo "==> Canary 50/50, sonra geri dönüş 100/0 (yalnızca rota)"
  kubectl patch httproute -n "$NAMESPACE" api-gateway --type=json \
    -p='[{"op":"replace","path":"/spec/rules/0/backendRefs/0/weight","value":50},{"op":"replace","path":"/spec/rules/0/backendRefs/1/weight","value":50}]'
  sleep 10
  kubectl patch httproute -n "$NAMESPACE" api-gateway --type=json \
    -p='[{"op":"replace","path":"/spec/rules/0/backendRefs/0/weight","value":100},{"op":"replace","path":"/spec/rules/0/backendRefs/1/weight","value":0}]'
  sleep 10
  echo "==> Canary kaldırılıyor"
  (cd "$TERRAFORM_DIR" && terraform apply -input=false -auto-approve -no-color > /dev/null)
  kubectl get deployment -n "$NAMESPACE" api-gateway-canary >/dev/null 2>&1 && { echo "HATA: canary Deployment hâlâ var" >&2; exit 1; }
  sleep 5
fi

kill "$LOAD_PID"
LOAD_PID=""

total="$(wc -l < "$RESULTS")"
failed="$(awk '$2 != "200"' "$RESULTS" | wc -l)"
echo
echo "İstek: $total, başarısız: $failed"
if (( failed > 0 )); then
  echo "Başarısız yanıtlar (saniye, durum):" >&2
  awk '$2 != "200"' "$RESULTS" | sort | uniq -c >&2
  exit 1
fi
(( total > 50 )) || { echo "HATA: çok az istek ($total); yük çalışmadı" >&2; exit 1; }
