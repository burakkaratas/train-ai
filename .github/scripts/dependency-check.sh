#!/usr/bin/env bash
# Bütün projeleri tarar (ADR-0021, #45). NVD dosyası inerken hata olursa en çok üç kez dener: eklenti zaman aşımını
# kendisi yeniden denemiyor, tek bir aksama bir projeyi taranmamış bırakıyordu. Bulunan açık yeniden denenmez.
# Kullanım (depo kökünde): .github/scripts/dependency-check.sh
set -uo pipefail

log=$(mktemp)
trap 'rm -f "$log"' EXIT

for attempt in 1 2 3; do
  # --continue: bir projede açık bulununca diğerleri yine taranır; iş sonunda kırılır.
  ./gradlew --continue dependencyCheckAll 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  if ((status == 0)) || ! grep -q 'UpdateException' "$log"; then
    exit "$status"
  fi
  echo "::warning title=NVD verisi inmedi::Deneme $attempt/3 veri indirirken düştü."
  if ((attempt < 3)); then
    sleep "${RETRY_DELAY:-60}"
  fi
done
exit "$status"
