#!/usr/bin/env bash
# Kesintisiz dağıtım ölçümü (ADR-0068): Gatling'in sürekli yükü (SteadyTrafficSimulation, gateway üzerinden) sürerken
# rolling update, canary geçişi ve geri dönüş yapılır; her evrenin süresi ve o evrede düşen istek sayısı yazılır.
#
#   (cd infra/terraform/kind && terraform apply) && infra/k8s/rollout-measure.sh
#
# Evreler:
#   1. rolling   : inventory-service ve api-gateway "rollout restart" (maxUnavailable 0, maxSurge 1; preStop 5 s, graceful)
#   2. canary-on : api-gateway canary Deployment'ı (aynı imaj) terraform -var ile ağırlık 0; pod hazır olunca HTTPRoute 90/10
#   3. canary-50 : HTTPRoute ağırlığı 50/50 (kubectl patch: yalnızca rota değişir)
#   4. rollback  : ağırlık 100/0 (canary trafikten çıkar, pod durur)
#   5. canary-off: terraform apply (canary yok; Deployment ve Service silinir)
# İki yük birlikte: Gatling (toplam KO, p99; rapor build/reports/gatling) ve saniyede on curl (zaman damgalı durum kodu;
# evre başına KO sayımı). "000" bağlantı hatasıdır.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
NAMESPACE="${NAMESPACE:-reservation}"
GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
TOKEN_URL="${TOKEN_URL:-http://localhost:8180/realms/reservation/protocol/openid-connect/token}"
SECONDS_TOTAL="${SECONDS_TOTAL:-600}"
CANARY_SERVICE="${CANARY_SERVICE:-api-gateway}"
OUT="${OUT:-$ROOT/build/rollout-measure}"
TERRAFORM_DIR="${TERRAFORM_DIR:-$ROOT/infra/terraform/kind}"   # durum dosyası buradadır; başka bir kopyadan çalıştırırken ver
mkdir -p "$OUT"
PROBES="$OUT/probes.log"; PHASES="$OUT/phases.log"; : > "$PROBES"; : > "$PHASES"
trap '[[ -n "${PROBE_PID:-}" ]] && kill "$PROBE_PID" 2>/dev/null || true' EXIT

# Keycloak erişim belirteci 5 dk yaşar (realm accessTokenLifespan 300); on dakikalık koşuda prob belirtecini 4 dk'da bir yeniler
# (ilk koşuda beşinci dakikadan sonra her istek 401'di: ölçüm değil, ölçen bozuktu).
fresh_token() { curl -sS --fail -d grant_type=password -d client_id=reservation-dev-cli -d username=ayse -d password=test "$TOKEN_URL" | jq -er .access_token; }
TOKEN="$(fresh_token)"

probe() {
  local issued; issued=$(date +%s)
  while true; do
    if (( $(date +%s) - issued > 240 )); then TOKEN="$(fresh_token)"; issued=$(date +%s); fi
    code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -H "Authorization: Bearer $TOKEN" "$GATEWAY_URL/api/v1/events" || true)"
    echo "$(date +%s) $code" >> "$PROBES"
    sleep 0.1
  done
}
phase() { echo "$(date +%s) $1" >> "$PHASES"; echo "==> $(date +%T) $1"; }
wait_rollout() { kubectl rollout status -n "$NAMESPACE" "deployment/$1" --timeout=600s >/dev/null; }

echo "==> Gatling başlıyor ($SECONDS_TOTAL s, gateway $GATEWAY_URL)"
(cd "$ROOT/infra/load-tests" && ./gradlew -q gatlingRun --simulation com.reservation.loadtest.rollout.SteadyTrafficSimulation \
  -Ploadtest.baseUrl="$GATEWAY_URL" -Ploadtest.tokenUrl="$TOKEN_URL" -Ploadtest.seconds="$SECONDS_TOTAL" > "$OUT/gatling.out" 2>&1; echo "gatling rc=$?" >> "$OUT/gatling.out") &
GATLING_PID=$!
probe & PROBE_PID=$!
sleep 30   # Gatling'in hazırlığı ve ilk ölçüm penceresi

phase "rolling başladı"
kubectl rollout restart -n "$NAMESPACE" deployment/inventory-service; wait_rollout inventory-service
kubectl rollout restart -n "$NAMESPACE" deployment/api-gateway; wait_rollout api-gateway
phase "rolling bitti"
sleep 20

phase "canary-on başladı (terraform, ağırlık 0)"
# İki adım (ADR-0068'in ölçümü): canary Deployment'ı önce ağırlık 0 ile gelir; pod hazır olmadan ağırlık verilirse Envoy
# o payı uç noktası olmayan Service'e yollar ve 503 döner (ilk koşuda 80 probdan 1'i).
(cd "$TERRAFORM_DIR" && terraform apply -input=false -auto-approve -no-color -var="canary={\"$CANARY_SERVICE\"={weight=0}}" > "$OUT/tf-canary-on.out" 2>&1)
wait_rollout "$CANARY_SERVICE-canary"
phase "canary-on: pod hazır, ağırlık 90/10"
kubectl patch httproute -n "$NAMESPACE" "$CANARY_SERVICE" --type=json \
  -p='[{"op":"replace","path":"/spec/rules/0/backendRefs/0/weight","value":90},{"op":"replace","path":"/spec/rules/0/backendRefs/1/weight","value":10}]'
sleep 30

phase "canary-50"
kubectl patch httproute -n "$NAMESPACE" "$CANARY_SERVICE" --type=json \
  -p='[{"op":"replace","path":"/spec/rules/0/backendRefs/0/weight","value":50},{"op":"replace","path":"/spec/rules/0/backendRefs/1/weight","value":50}]'
sleep 30

phase "rollback (100/0)"
kubectl patch httproute -n "$NAMESPACE" "$CANARY_SERVICE" --type=json \
  -p='[{"op":"replace","path":"/spec/rules/0/backendRefs/0/weight","value":100},{"op":"replace","path":"/spec/rules/0/backendRefs/1/weight","value":0}]'
sleep 30

phase "canary-off başladı (terraform)"
(cd "$TERRAFORM_DIR" && terraform apply -input=false -auto-approve -no-color > "$OUT/tf-canary-off.out" 2>&1)
phase "canary-off bitti"

echo "==> Gatling'in bitmesi bekleniyor"
wait "$GATLING_PID" || true
kill "$PROBE_PID"; PROBE_PID=""

echo; echo "Evre                                 | süre s | curl istek | curl KO"
awk -v probes="$PROBES" '
  BEGIN { while ((getline line < probes) > 0) { split(line, f, " "); ts[++n] = f[1]; code[n] = f[2] } }
  { t[NR] = $1; $1 = ""; name[NR] = substr($0, 2) }
  END {
    for (i = 1; i <= NR; i++) {
      end = (i < NR) ? t[i + 1] : t[i] + 1; total = 0; ko = 0
      for (j = 1; j <= n; j++) if (ts[j] >= t[i] && ts[j] < end) { total++; if (code[j] != "200") ko++ }
      printf "%-36s | %6d | %10d | %7d\n", name[i], end - t[i], total, ko
    }
  }' "$PHASES"
echo; echo "curl toplam: $(wc -l < "$PROBES") istek, KO: $(awk '$2 != "200"' "$PROBES" | wc -l) (kodlar: $(awk '$2 != "200" {print $2}' "$PROBES" | sort | uniq -c | tr '\n' ' '))"
echo "Gatling: $(grep -E "gatling rc=|KO=|request count|Global Information" "$OUT/gatling.out" | head -3 | tr '\n' ' ')"
grep -A4 "Global Information" "$OUT/gatling.out" | head -12 || true
echo "Rapor: $OUT ve infra/load-tests/build/reports/gatling"
