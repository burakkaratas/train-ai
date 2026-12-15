#!/usr/bin/env bash
# Bir projenin JaCoCo kapsamını Markdown olarak yazar (ADR-0019, ADR-0020).
#
#   .github/scripts/coverage-summary.sh event-service >> "$GITHUB_STEP_SUMMARY"
#
# JaCoCo'nun XML raporu tek satırdır. Projenin toplamı, son </package>'dan sonraki <counter> öğeleridir; paket yoksa
# (ölçülecek sınıf yok) toplam da yoktur. Ek araç gerekmez: Windows'taki Git Bash'te ve Ubuntu runner'da aynı çalışır.
set -euo pipefail

project="${1:?kullanım: coverage-summary.sh <proje>}"
report="$project/build/reports/jacoco/test/jacocoTestReport.xml"

echo "### Kapsam: $project"
echo

if [[ ! -f "$report" ]]; then
  echo "Rapor yok: projenin kendi testi yok ya da build testlerden önce kırıldı."
  exit 0
fi

# Son paketten sonrası; paket yoksa raporun tamamı.
totals="$(sed 's/<\/package>/\n/g' "$report" | tail -n 1)"

ratio() {
  local pattern="<counter type=\"$1\" missed=\"([0-9]+)\" covered=\"([0-9]+)\"/>"
  if [[ ! "$totals" =~ $pattern ]]; then
    echo "-"
    return
  fi
  awk -v m="${BASH_REMATCH[1]}" -v c="${BASH_REMATCH[2]}" \
    'BEGIN { printf "%%%.1f (%d/%d)", 100 * c / (m + c), c, m + c }'
}

line="$(ratio LINE)"
branch="$(ratio BRANCH)"

if [[ "$line" == "-" ]]; then
  echo "Ölçülecek sınıf yok (yalnızca \`Application.main\`)."
  exit 0
fi

echo "| Sayaç | Kapsam | Alt eşik |"
echo "|---|---|---|"
echo "| Satır | $line | %80 |"
echo "| Dal | $branch | %70 |"
