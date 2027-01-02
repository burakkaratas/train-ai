#!/usr/bin/env bash
# NVD'nin "modified" dosyası en çok kaç günlük olabilir (ADR-0021, #45)? Eskiyse düşer.
# Kullanım: .github/scripts/nvd-feed-age.sh [en çok gün, varsayılan 7]
set -euo pipefail

max_days="${1:-7}"
url=https://nvd.nist.gov/feeds/json/cve/2.0/nvdcve-2.0-modified.meta

meta=$(curl -fsS --retry 5 --retry-all-errors --max-time 30 "$url")
modified=$(tr -d '\r' <<<"$meta" | sed -n 's/^lastModifiedDate://p')
if [[ -z "$modified" ]]; then
  echo "::error title=NVD verisi::lastModifiedDate okunamadı: $url"
  exit 1
fi

age_hours=$((($(date +%s) - $(date -d "$modified" +%s)) / 3600))
echo "NVD dosyası $modified tarihli, $age_hours saatlik (sınır $max_days gün)."
if ((age_hours > max_days * 24)); then
  echo "::error title=NVD verisi eski::Son güncelleme $modified. Tarama yeni açıkları görmüyor olabilir (#45)."
  exit 1
fi
