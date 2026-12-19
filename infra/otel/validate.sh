#!/usr/bin/env bash
# Collector yapılandırmasının doğrulaması (ADR-0056): CI'da ve yerelde aynı komut.
#
#   infra/otel/validate.sh
#
# Collector'ın "validate" komutu yapılandırmayı açılıştaki gibi okur: bilinmeyen bileşen, hatalı OTTL ifadesi, boru
# hattında olmayan bir işlemci hata verir. Sürüm chart'ın değerinden (infra/helm/reservation-infra/values.yaml);
# compose.yaml'daki sürüm de aynı olmalı, betik ikisini karşılaştırır.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
IMAGE="$(sed -n 's/^  collectorImage: //p' "$ROOT/infra/helm/reservation-infra/values.yaml")"
[[ -n "$IMAGE" ]] || { echo "HATA: collectorImage bulunamadı" >&2; exit 1; }
grep -q "image: $IMAGE\$" "$ROOT/infra/compose.yaml" \
  || { echo "HATA: compose.yaml'daki Collector sürümü chart'ınkiyle ($IMAGE) aynı değil" >&2; exit 1; }

# Git Bash'te yol dönüşümü kapalı: bağlama noktası konteynerin içindeki yol.
MSYS_NO_PATHCONV=1 docker run --rm \
  -v "$ROOT/infra/otel:/etc/otelcol:ro" \
  -e LGTM_ENDPOINT=http://lgtm:4318 \
  "$IMAGE" validate --config=/etc/otelcol/collector.yaml
echo "Collector yapılandırması geçerli ($IMAGE)"
