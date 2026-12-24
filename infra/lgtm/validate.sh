#!/usr/bin/env bash
# Prometheus yapılandırmasını ve kural dosyalarını imajdaki promtool ile denetler (ADR-0062; kurallar ADR-0063'ü de kapsar).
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
