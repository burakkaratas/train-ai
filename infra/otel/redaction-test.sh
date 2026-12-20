#!/usr/bin/env bash
# Collector'ın log boru hattı ve maskeleme testi (ADR-0059): CI'da ve yerelde aynı komut.
#
#   infra/otel/redaction-test.sh
#
# Örnek Docker satırları (redaction-test/sample.jsonl) gerçek yapılandırmanın logs boru hattından geçer: bir katman
# (redaction-test/overlay.yaml) yalnızca okunan dosyayı ve exporter'ı değiştirir; operatörler ve işlemciler collector.yaml'dan.
# Denetlenenler: kart numarası, IBAN, e-posta ve Bearer token çıktıda yok ("****"), password anahtarının değeri maskeli; ECS alanları
# doğru yerde (gövde mesaj, trace ve span id, severity, service.name ve log.type resource'ta), altyapı satırı olduğu gibi.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
IMAGE="$(sed -n 's/^  collectorImage: //p' "$ROOT/infra/helm/reservation-infra/values.yaml")"
[[ -n "$IMAGE" ]] || { echo "HATA: collectorImage bulunamadı" >&2; exit 1; }
# Windows Git Bash: Docker'a Windows yolu verilir (C:/...); /tmp konteynerin sanal makinesinde kalırdı.
mount_path() { if command -v cygpath > /dev/null; then cygpath -m "$1"; else echo "$1"; fi; }

WORK="$(mktemp -d)"
NAME="otel-redaction-test-$$"
trap 'docker rm -f "$NAME" > /dev/null 2>&1 || true; rm -rf "$WORK"' EXIT
mkdir -p "$WORK/out"
OUT="$WORK/out/logs.json"

fail() { echo "HATA: $1" >&2; [[ -f "$OUT" ]] && cat "$OUT" >&2; exit 1; }

# Git Bash'te yol dönüşümü kapalı: bağlama noktaları konteynerin içindeki yollar. compose'daki gibi root (log dosyaları).
MSYS_NO_PATHCONV=1 docker run -d --name "$NAME" --user 0:0 \
  -v "$(mount_path "$ROOT/infra/otel/collector.yaml"):/etc/otelcol/collector.yaml:ro" \
  -v "$(mount_path "$ROOT/infra/otel/redaction-test/overlay.yaml"):/etc/otelcol/overlay.yaml:ro" \
  -v "$(mount_path "$ROOT/infra/otel/redaction-test"):/sample:ro" \
  -v "$(mount_path "$WORK/out"):/out" \
  -e LGTM_ENDPOINT=http://localhost:1 -e DEPLOYMENT_ENVIRONMENT=test \
  "$IMAGE" --config=/etc/otelcol/collector.yaml --config=/etc/otelcol/overlay.yaml > /dev/null

# Dört etiketli satır, toplu gönderim 2 saniye: çıktı dolana dek bekle (en çok 30 saniye).
# Etiketsiz konteynerin satırı (son satır) süzülür: beklenen, attrs taşıyan satır sayısı.
EXPECTED="$(grep -c '"attrs"' "$ROOT/infra/otel/redaction-test/sample.jsonl")"
records() {
  [[ -s "$OUT" ]] || { echo 0; return; }
  jq -s '[.[].resourceLogs[].scopeLogs[].logRecords[]] | length' "$OUT" 2>/dev/null || echo 0
}
for _ in $(seq 1 30); do
  [[ "$(records)" -ge "$EXPECTED" ]] && break
  sleep 1
done
[[ "$(records)" -eq "$EXPECTED" ]] || { docker logs "$NAME" >&2; fail "$EXPECTED satır bekleniyordu, $(records) geldi"; }

# Kayıtlar tek listede, kaynağı yanında: {resource: {...}, record: {...}}.
jq -s '[.[].resourceLogs[] | .resource as $r | .scopeLogs[].logRecords[]
        | {resource: ($r.attributes | map({(.key): .value.stringValue}) | add), record: .}]' "$OUT" > "$WORK/records.json"
check() { # <jq ifadesi> <açıklama>
  [[ "$(jq -r "$1" "$WORK/records.json")" == "true" ]] || fail "$2: $1"
  echo "  ok  $2"
}
TEXT='[.. | strings] | join(" ")'
check "$TEXT | (contains(\"4111 1111 1111 1111\") or contains(\"5555 4444 3333 1111\") or contains(\"TR33 0006 1005\")) | not" \
  "kart numaraları ve IBAN çıktıda yok"
check "$TEXT | (contains(\"ayse@example.com\") or contains(\"eyJhbGciOiJSUzI1NiJ9\")) | not" "e-posta ve Bearer token çıktıda yok"
check "$TEXT | contains(\"****\")" "maske izi (****) var"
check '[.[].record.attributes[]? | select(.key == "password") | .value.stringValue] == ["****"]' "password anahtarının değeri maskeli"
ERR='map(select(.record.severityText == "ERROR")) | first'
check "$ERR | .record.body.stringValue | startswith(\"Request failed with status 500\")" "ERROR satırının gövdesi mesaj"
check "$ERR | .record.traceId == \"4bf92f3577b34da6a3ce929d0e0e4736\" and .record.spanId == \"af77260d48cbb0de\"" \
  "trace.id ve span.id LogRecord'da"
check "$ERR | .resource[\"service.name\"] == \"payment-service\" and .resource[\"log.type\"] == \"application\"" \
  "service.name ve log.type resource'ta"
check "$ERR | .resource[\"deployment.environment.name\"] == \"test\"" "ortam resource'ta"
check "$ERR | [.record.attributes[] | select(.key == \"errorCode\") | .value.stringValue] == [\"PLT-SYS-0001\"]" "errorCode attribute"
check "$ERR | [.record.attributes[].key] | (index(\"@timestamp\") == null and index(\"trace.id\") == null and index(\"service\") == null and index(\"ecs\") == null and index(\"attrs\") == null)" \
  "LogRecord'un kendi alanı olanlar ve Docker zarfı attribute değil"
check 'map(select(.record.severityText == "WARN")) | first | .resource["log.type"] == "security"' "tags security olan satır security"
check 'map(select(.resource["service.name"] == "api-gateway")) | first | .resource["log.type"] == "access" and ([.record.attributes[] | select(.key == "http") | .value.kvlistValue.values[] | select(.key == "route") | .value.stringValue] == ["/api/v1/bookings"])' \
  "tags access olan satır access, http.route attribute"
check 'map(select(.resource["service.name"] == "payment-service" and .record.severityText == "INFO")) | first | .resource["log.type"] == "application" and ([.record.attributes[] | select(.key == "event") | .value.kvlistValue.values[] | select(.key == "action") | .value.stringValue] == ["payment.charge"])' \
  "iş olayı (event.action var, tags yok) application kalır"
check 'map(select(.resource["service.name"] == "postgres")) | first | .resource["log.type"] == "infra" and (.record.body.stringValue | endswith("plan:"))' \
  "altyapı satırı: compose servis adı, infra, satır sonu atılmış"
check 'map(select(.record.body.stringValue | test("without the compose label"))) | length == 0' "etiketsiz konteynerin satırı süzüldü"
echo "Collector log boru hattı ve maskeleme testi geçti ($IMAGE)"
