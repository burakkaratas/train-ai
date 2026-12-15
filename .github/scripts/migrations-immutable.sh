#!/usr/bin/env bash
# Uygulanmış bir Flyway migration'ı değiştirildi ya da silindi mi (ADR-0023)?
#
#   .github/scripts/migrations-immutable.sh <eski-sürümün-kökü>
#
# Eski sürümdeki (PR'ın hedef dalı) her <servis>/src/main/resources/db/migration/V*.sql, PR'daki aynı dosyayla bayt bayt
# karşılaştırılır. Fark varsa ya da dosya silinmişse çıkış kodu 1 olur.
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
    echo "::error file=$file::Uygulanmış migration silinmiş. Geri alın; değişiklik için yeni bir V<n>__ dosyası açın."
    problems+=("$file (silinmiş)")
  elif ! cmp -s "$base_file" "$file"; then
    echo "::error file=$file::Uygulanmış migration değiştirilmiş. Geri alın; değişiklik için yeni bir V<n>__ dosyası açın."
    problems+=("$file (değişmiş)")
  fi
done < <(find "$base_root" -path '*/src/main/resources/db/migration/*' -name 'V*.sql' -type f -print0 | sort -z)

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
