#!/usr/bin/env bash
# dependency-check JSON raporlarından iş özeti (ADR-0021): her projede bulunan açıklar, en ağırı üstte.
# Kullanım (depo kökünde): .github/scripts/dependency-check-summary.sh >> "$GITHUB_STEP_SUMMARY"
# Eşik build-logic'te (reservation.dependency-check, failBuildOnCVSS); burada yalnızca gösterilir.
set -euo pipefail

threshold=7.0
projects=(infra/architecture-rules platform-starter api-gateway inventory-service booking-service payment-service notification-service saga-service membership-service reporting-service backoffice-service web-bff infra/load-tests infra/e2e-tests)

echo "### Bilinen açıklar"
echo
echo "Eşik: CVSS ${threshold} ve üstü işi kırar. Bastırılanlar sayılmaz (\`infra/gradle/dependency-check-suppressions.xml\`)."
echo

rows=""
for project in "${projects[@]}"; do
  report="$project/build/reports/dependency-check/dependency-check-report.json"
  if [[ ! -f "$report" ]]; then
    echo "* $project: rapor yok (tarama bu projeye gelmeden kırıldı)."
    continue
  fi
  # Bir açığın puanı: varsa CVSS v4, yoksa v3, yoksa v2. Puansız açık 0 sayılır (yine listelenir).
  found=$(jq -r --arg p "$project" --argjson t "$threshold" '
    .dependencies[]
    | . as $d
    | (.vulnerabilities // [])[]
    | ((.cvssv4.cvssData.baseScore // .cvssv3.baseScore // .cvssv2.score // 0)) as $s
    | [$s, $p, $d.fileName, .name, (.severity // "-"), (if $s >= $t then "evet" else "hayır" end)]
    | @tsv' "$report")
  dependencies=$(jq '.dependencies | length' "$report")
  if [[ -z "$found" ]]; then
    echo "* $project: $dependencies bağımlılık, açık yok."
  else
    echo "* $project: $dependencies bağımlılık, $(wc -l <<<"$found") açık."
    rows+="$found"$'\n'
  fi
done

if [[ -n "$rows" ]]; then
  # Aynı açık çoğu zaman birçok jar'da ve birçok projede çıkar (ortak bağımlılık): açık başına tek satır.
  echo
  echo "| CVSS | Açık | Önem | Kırar mı? | Jar | Projeler |"
  echo "| ---: | --- | --- | --- | --- | --- |"
  awk -F'\t' '
    NF { key = $4
         score[key] = $1; severity[key] = $5; breaks[key] = $6
         if (!((key, $3) in seenJar)) { seenJar[key, $3] = 1; jars[key]++; if (!(key in example)) example[key] = $3 }
         if (!((key, $2) in seenProject)) { seenProject[key, $2] = 1; projects[key] = projects[key] (projects[key] ? ", " : "") $2 } }
    END { for (k in score) {
            more = jars[k] > 1 ? sprintf(" ve %d jar daha", jars[k] - 1) : ""
            printf "%s\t| %s | %s | %s | %s | `%s`%s | %s |\n", score[k], score[k], k, severity[k], breaks[k], example[k], more, projects[k] } }
  ' <<<"$rows" | sort -t $'\t' -k1,1gr | cut -f2-
fi
