#!/usr/bin/env bash
# Uygulanmış bir Flyway migration'ı değiştirildi ya da silindi mi (ADR-0023)?
#
#   .github/scripts/migrations-immutable.sh <eski-sürümün-kökü>
#
# Eski sürümdeki (PR'ın hedef dalı) her göç, PR'daki aynı dosyayla bayt bayt karşılaştırılır: servislerin
# <servis>/src/main/resources/db/migration/V*.sql'i ve platform-starter'ın kendi göçleri
# (src/main/resources/com/.../persistence/migration/V*.sql, ADR-0026). Fark varsa ya da dosya silinmişse çıkış kodu 1
# olur. Başka bir klasöre bayt bayt aynı taşınmış dosya silinmiş sayılmaz: Flyway yola bakmaz (step-04.7).
# Platformun göçü bu listede yoktu; step-04.7'de bir yorum satırı değiştirilmişti ve CI görmedi.
# Okuma modelinin ClickHouse göçleri (<servis>/src/main/resources/db/clickhouse/migration/V*.sql, ADR-0080) aynı kalıba
# girer: kendi çalıştırıcımız da uygulanmış göçün özetini denetler, yola bakmaz.
#
# Neden CI'da? Flyway değişikliği yalnızca dosyayı daha önce uygulamış bir veritabanında yakalar (checksum uyuşmaz,
# uygulama açılmaz). Testlerin veritabanı her seferinde boş açılır: değişmiş V1 orada sorunsuz çalışır, hata ancak
# üretimde, açılışta görülür. Düzeltme her zaman yeni bir dosyadır (V2__...).
#
# Tekrarlanabilir migration'lar (R__*.sql) değişebilir: Flyway onları checksum değişince yeniden çalıştırır.
#
# Ortam:
#   GITHUB_STEP_SUMMARY  varsa sorunlu dosyaların listesi buraya Markdown olarak eklenir
set -euo pipefail

base_root="${1:?kullanım: migrations-immutable.sh <eski-sürümün-kökü>}"
summary="${GITHUB_STEP_SUMMARY:-/dev/null}"
problems=()

while IFS= read -r -d '' base_file; do
  file="${base_file#"$base_root"/}"
  if [[ ! -f "$file" ]]; then
    # Klasör ya da paket yeniden adlandırılmış olabilir (step-04.7: event-service -> inventory-service, com/ticketing ->
    # com/reservation). Flyway yola değil sürüme ve içeriğin checksum'ına bakar: aynı adla ve bayt bayt aynıysa taşınmıştır.
    moved=""
    while IFS= read -r -d '' candidate; do
      if cmp -s "$base_file" "$candidate"; then moved="${candidate#./}"; fi
    done < <(find . -path ./"$base_root" -prune -o -path "*/src/main/resources/*" -name "${file##*/}" -type f -print0)
    if [[ -n "$moved" ]]; then
      echo "Taşınmış, içeriği aynı: $file -> $moved"
      continue
    fi
    echo "::error file=$file::Uygulanmış migration silinmiş (ya da taşınıp değiştirilmiş). Geri alın; değişiklik için yeni bir V<n>__ dosyası açın."
    problems+=("$file (silinmiş)")
  elif ! cmp -s "$base_file" "$file"; then
    echo "::error file=$file::Uygulanmış migration değiştirilmiş. Geri alın; değişiklik için yeni bir V<n>__ dosyası açın."
    problems+=("$file (değişmiş)")
  fi
done < <(find "$base_root" -path '*/src/main/resources/*' -path '*migration/*' -name 'V*.sql' -type f -print0 | sort -z)

if ((${#problems[@]} == 0)); then
  echo "Uygulanmış migration'lar değişmemiş."
  exit 0
fi

{
  echo "### Değiştirilmiş migration'lar"
  echo
  # shellcheck disable=SC2016 # ters tırnak Markdown kod biçimi, kabuk ifadesi değil
  printf -- '- `%s`\n' "${problems[@]}"
} >> "$summary"
exit 1
