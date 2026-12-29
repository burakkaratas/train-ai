#!/usr/bin/env bash
# Bütün build'lerin kilit dosyalarını yeniler (ADR-0058): infra/gradle/lock-all.sh
# Katalog ortak; bir sürüm değişikliği on üç kilidi birden değiştirir. Her build kendi dizininde, kendi wrapper'ıyla,
# Dependabot'un yaptığı gibi. Sıra önemli (ölçüldü, Dependabot'un PR'ı #75):
# * Önce build-logic, tek başına: her build onu eklenti build'i olarak derler. Kilidi eskiyse kökteki bir Gradle görevi
#   açılmaz bile (kök build build-logic'i yapılandırırken eski kilit yeni sürümü reddeder).
# * Sonra build'ler tek tek: build-logic'in kilidi değişince her build onu aynı build/ dizininde yeniden derler.
#   Paralel ya da kökün süreciyle birlikte derleme birbirinin dosyasını bozar.
set -euo pipefail
cd "$(dirname "$0")/../.."

builds=(
  api-gateway inventory-service booking-service payment-service notification-service saga-service membership-service reporting-service
  backoffice-service web-bff platform-starter infra/architecture-rules infra/load-tests infra/e2e-tests
)

echo "build-logic"
(cd booking-service && ./gradlew -p ../infra/build-logic dependencies --write-locks -q > /dev/null)
for build in "${builds[@]}"; do
  echo "$build"
  (cd "$build" && ./gradlew dependencies --write-locks -q > /dev/null)
done
