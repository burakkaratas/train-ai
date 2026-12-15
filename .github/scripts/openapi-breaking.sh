#!/usr/bin/env bash
# Servislerin yayınlanmış API sözleşmesinde kırıcı değişiklik var mı (ADR-0015, ADR-0020)?
#
#   .github/scripts/openapi-breaking.sh <eski-sürümün-kökü>
#
# Her <servis>/src/main/openapi/openapi.yaml, eski sürümdeki (PR'ın hedef dalı) aynı dosyayla oasdiff'le karşılaştırılır.
# Kırıcı değişiklik (ERR): alan ya da uç nokta silmek, zorunlu parametre eklemek, kısıtı daraltmak... İstemci bozulur.
# Yeni bir servis (eski sürümde dosya yok) atlanır.
#
# oasdiff, sürümü ve imaj özeti sabitlenmiş Docker imajından çalışır: CI'da ve yerelde aynı ikili. Sözleşme dışarı
# gönderilmez (oasdiff'in GitHub action'ı varsayılan olarak oasdiff.com'a yükler; burada action kullanılmıyor).
#
# Ortam:
#   ALLOW_BREAKING=true  kırıcı değişiklikler listelenir ama çıkış kodu 0 olur (PR'da "breaking-change" etiketi)
#   GITHUB_STEP_SUMMARY  varsa kırıcı değişikliği olan her servisin listesi buraya Markdown olarak eklenir
set -euo pipefail

base_root="${1:?kullanım: openapi-breaking.sh <eski-sürümün-kökü>}"
oasdiff_image="tufin/oasdiff:v1.45.0@sha256:735f2507ec8d680b28d4d156b1d6597165b7100bbad077c01e3c2bc8f39c4831"
summary="${GITHUB_STEP_SUMMARY:-/dev/null}"
broken=()

# Depo kökü /work'e bağlanır; yollar göreli verilir ki GitHub hata işaretlerini doğru dosyaya koysun.
# Windows'taki Git Bash'te Docker'a /c/... değil C:/... verilmeli (pwd -W); Linux'ta pwd -W yoktur.
workdir="$(pwd -W 2>/dev/null || pwd)"

oasdiff() {
  MSYS_NO_PATHCONV=1 docker run --rm -v "$workdir:/work" -w /work "$oasdiff_image" "$@"
}

for contract in */src/main/openapi/openapi.yaml; do
  service="${contract%%/*}"
  base="$base_root/$contract"
  if [[ ! -f "$base" ]]; then
    echo "$service: eski sürümde sözleşme yok, yeni servis; atlandı."
    continue
  fi

  if oasdiff breaking "$base" "$contract" --format githubactions --fail-on ERR; then
    echo "$service: kırıcı değişiklik yok."
  else
    broken+=("$service")
    {
      echo "### Kırıcı değişiklik: $service"
      # oasdiff'in kendi başlığı ("# API Changelog ...") özetin başlık düzenini bozar.
      oasdiff breaking "$base" "$contract" --format markdown | sed '/^# API Changelog/d'
    } >>"$summary"
  fi
done

if ((${#broken[@]} == 0)); then
  exit 0
fi

echo "Kırıcı değişiklik: ${broken[*]}"
if [[ "${ALLOW_BREAKING:-false}" == "true" ]]; then
  echo "PR'da 'breaking-change' etiketi var: bilinçli kabul edildi, denetim geçti."
  exit 0
fi
echo "İstemciler bozulur. Yeni API sürümü açın (/api/v2, ADR-0011) ya da bilinçliyse PR'a 'breaking-change' etiketi ekleyin."
exit 1
