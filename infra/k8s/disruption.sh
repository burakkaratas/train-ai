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
