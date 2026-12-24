#!/usr/bin/env bash
# Prometheus yapılandırmasını ve kural dosyalarını imajdaki promtool ile denetler (ADR-0062; kurallar ADR-0063'ü de kapsar),
# Grafana panolarını jq ile (ADR-0090).
# CI'da config işinde.
#   infra/lgtm/validate.sh
set -euo pipefail
# Git Bash (Windows) konteyner yollarını C:/Program Files/Git/... yapar; kapatılır. pwd -W Windows yolunu verir (Docker Desktop).
export MSYS_NO_PATHCONV=1
HERE="$(cd "$(dirname "$0")" && (pwd -W 2>/dev/null || pwd))"
# otel-lgtm 0.44.0'ın Prometheus'u (compose.yaml ve Helm values ile aynı imaj sürümü).
IMAGE="grafana/otel-lgtm:0.44.0"
# Dosyalar imajdaki yollarıyla (prometheus.yaml kural dizinini /otel-lgtm/rules altında arar).
run() { docker run --rm -v "$HERE:/config:ro" --entrypoint /otel-lgtm/prometheus/promtool "$IMAGE" "$@"; }
run check config /config/prometheus.yaml
for rule in "$HERE"/rules/*.yaml; do run check rules "/config/rules/$(basename "$rule")"; done
# Kuralların birim testleri (ADR-0087): sentetik serilerle hangi kuralın ne zaman çaldığı.
for test in "$HERE"/rules-tests/*.test.yaml; do run test rules "/config/rules-tests/$(basename "$test")"; done
echo "Prometheus yapılandırması ve kuralları geçerli ($IMAGE)"

# Panolar (ADR-0090): JSON geçerli, uid'ler tekil, panel kimlikleri pano içinde tekil, panellerin ve sorguların veri
# kaynakları grafana-datasources.yaml'da tanımlı (yanlış uid'li panel Grafana'da "datasource not found" ile boş kalır).
DATASOURCES="$(sed -nE 's/^    uid: *"?([a-z0-9-]+)"?$/\1/p' "$HERE/grafana-datasources.yaml" | sort -u)"
UIDS=()
for dashboard in "$HERE"/grafana/dashboards/*.json; do
  name="$(basename "$dashboard")"
  jq -e . "$dashboard" > /dev/null || { echo "$name: geçersiz JSON" >&2; exit 1; }
  UIDS+=("$(jq -r '.uid' "$dashboard")")
  duplicate_ids="$(jq -r '[.panels[].id] | group_by(.) | map(select(length > 1)[0]) | .[]' "$dashboard")"
  [[ -z "$duplicate_ids" ]] || { echo "$name: tekrarlanan panel kimliği: $duplicate_ids" >&2; exit 1; }
  for uid in $(jq -r '[.panels[] | (.datasource.uid?, (.targets[]?.datasource.uid?))] | map(select(. != null)) | unique | .[]' "$dashboard" | tr -d '\r'); do
    grep -qx "$uid" <<< "$DATASOURCES" || { echo "$name: veri kaynağı tanımsız: $uid (grafana-datasources.yaml)" >&2; exit 1; }
  done
done
duplicate_uids="$(printf '%s\n' "${UIDS[@]}" | tr -d '\r' | sort | uniq -d)"
[[ -z "$duplicate_uids" ]] || { echo "Tekrarlanan pano uid'si: $duplicate_uids" >&2; exit 1; }
echo "Panolar geçerli (${#UIDS[@]} pano; veri kaynakları: $(paste -sd ' ' <<< "$DATASOURCES"))"
