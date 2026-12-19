#!/usr/bin/env bash
# Projenin kalite kapısı (ADR-0055): analizden sonra CI'da çalışır. Açık bir Blocker, High ya da Medium bulgu (eski
# önem dereceleriyle BLOCKER, CRITICAL, MAJOR) varsa çıkış kodu 1 olur ve iş düşer.
#
#   SONAR_TOKEN=<token> infra/sonar/quality-gate.sh                               ana dal: bütün kod
#   SONAR_TOKEN=<token> SONAR_PULL_REQUEST=<numara> infra/sonar/quality-gate.sh   PR: PR'ın kodu
#
# Kapı neden Sonar'da değil? SonarQube Cloud'un ücretsiz planında özel kapı projeye bağlanamıyor (yalnızca salt okunur
# "Sonar way"). Sonar way de çalışmaya devam eder (sonar.qualitygate.wait): bu betik onun üstüne ikinci, daha sıkı kural.
set -euo pipefail

: "${SONAR_TOKEN:?SONAR_TOKEN gerekli}"
HOST=https://sonarcloud.io
ORGANIZATION=burakkaratas
PROJECT=burakkaratas_train-ai
# Kapıyı düşüren etkiler; üç yazılım niteliğinin (güvenlik, güvenilirlik, bakım) hepsinde.
SEVERITIES=BLOCKER,HIGH,MEDIUM

query=(-d "organization=$ORGANIZATION" -d "projects=$PROJECT" -d "impactSeverities=$SEVERITIES"
  -d "issueStatuses=OPEN,CONFIRMED" -d "ps=100")
if [[ -n "${SONAR_PULL_REQUEST:-}" ]]; then
  # PR analizinde Sonar yalnızca PR'ın değiştirdiği kodun bulgularını kaydeder.
  query+=(-d "pullRequest=$SONAR_PULL_REQUEST")
  scope="PR #$SONAR_PULL_REQUEST"
else
  scope="ana dal, bütün kod"
fi

result=$(curl -sS --fail-with-body -u "$SONAR_TOKEN:" -G "$HOST/api/issues/search" "${query[@]}")
total=$(jq -r .total <<<"$result")

report() {
  echo "### SonarQube Cloud: $total bulgu ($scope)"
  echo
  if [[ "$total" -gt 0 ]]; then
    echo "| Etki | Kural | Yer | Bulgu |"
    echo "|---|---|---|---|"
    jq -r '.issues[] | "| \([.impacts[] | "\(.softwareQuality) \(.severity)"] | join(", ")) | `\(.rule)` | `\(.component | sub("^[^:]*:"; "")):\(.line // "-")` | \(.message | gsub("\\|"; "/")) |"' <<<"$result"
    if [[ "$total" -gt 100 ]]; then
      echo
      echo "İlk 100 bulgu gösterildi."
    fi
  else
    echo "Blocker, High ya da Medium bulgu yok."
  fi
  echo
  echo "Pano: $HOST/project/issues?id=$PROJECT&impactSeverities=$SEVERITIES&issueStatuses=OPEN,CONFIRMED${SONAR_PULL_REQUEST:+&pullRequest=$SONAR_PULL_REQUEST}"
}

report
if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then report >>"$GITHUB_STEP_SUMMARY"; fi

if [[ "$total" -gt 0 ]]; then
  echo "::error title=SonarQube Cloud::$total Blocker, High ya da Medium bulgu ($scope)"
  exit 1
fi
