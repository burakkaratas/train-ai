#!/usr/bin/env bash
# SonarQube Cloud projesinin bir kerelik ayarı (ADR-0055). Organizasyonun yöneticisinin token'ıyla çalışır; tekrar
# çalıştırmaya güvenlidir.
#
#   SONAR_TOKEN=<kişisel token> infra/sonar/setup.sh
#
# Otomatik analizi kapatır: analiz CI'da, derlenmiş sınıflarla yapılır; ikisi aynı projede birlikte çalışamaz.
# Kapının kuralı burada değil, CI'da: infra/sonar/quality-gate.sh.
set -euo pipefail

: "${SONAR_TOKEN:?SONAR_TOKEN gerekli}"
PROJECT=burakkaratas_train-ai

echo "==> Otomatik analiz kapatılıyor"
# Yalnızca proje: projectKey ile organizationKey birlikte verilirse API reddeder.
curl -sS --fail-with-body -u "$SONAR_TOKEN:" -X POST https://sonarcloud.io/api/autoscan/activation \
  -d enable=false -d "projectKey=$PROJECT" >/dev/null
echo "    tamam"
