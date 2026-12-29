#!/usr/bin/env bash
# Chart bağımlılıkları (ADR-0050, ADR-0054): servis chart'ları library chart'a (reservation-lib), umbrella servis
# chart'larına bağlı. İki düzey sırayla ve her seferinde yeniden paketlenir; şablon değişip sürüm aynı kalsa da.
#
#   infra/helm/build-dependencies.sh
#
# terraform apply'dan ve check-charts.sh'tan önce çalışır. Terraform'un içinde olamaz: Helm sağlayıcısı umbrella'nın
# bağımlılıklarını plan anında paketler, Terraform'un apply'da çalıştırdığı her şeyden önce.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"

SERVICES=(api-gateway inventory-service booking-service payment-service notification-service saga-service membership-service reporting-service backoffice-service web-bff)

for service in "${SERVICES[@]}"; do
  helm dependency build "$service/helm" >/dev/null
done
helm dependency build infra/helm/reservation >/dev/null
echo "Chart bağımlılıkları hazır: ${SERVICES[*]}, umbrella"
