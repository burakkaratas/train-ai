#!/usr/bin/env bash
# Uçtan uca tazelik (ADR-0091): "booking'e yaz, raporda N saniye içinde gör". Açılmış sistemde (compose ya da kind),
# gateway üzerinden:
#
#   docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
#   infra/smoke/freshness.sh
#
# COUNT rezervasyon aynı anda açılır ve ödenir (tutma -> rezervasyon -> ödeme -> CONFIRMED). Onayın anından (raporun
# satırındaki updatedAt: booking'in onay olayının anı, sunucunun saati) sağlayıcının raporunda (GET
# /api/v1/reports/bookings, ADR-0081) rezervasyonun CONFIRMED göründüğü ana (sorgunun yanıtı) kadar iki süre ölçülür.
# Başlangıç sunucudan: istemcinin onayı ne zaman fark ettiğine bağlı değil. Saat aynı makinede (compose, kind); bitiş
# sorgu aralığı ve istemcinin hızı kadar geç ölçülür, ölçü yukarıdan sınırdır.
#
# * Okuma modeli: her sorgu başka bir anahtarla (pencerenin sonu milisaniyeyle kayar), rapor önbelleğini (ADR-0085) atlar.
#   Olayın yolu: outbox -> Kafka -> reporting-service -> ClickHouse (ADR-0082). Hedef STORE_P95_SECONDS.
# * Sağlayıcının ekranı: aynı sorgu tekrar tekrar (sayfayı yenileyen kullanıcı); önbellek dahil, en kötü durumda olayın
#   yolu + 30 s. Hedef SCREEN_P95_SECONDS: okuma modelinin tazelik hedefi 60 s (ADR-0078).
#
# Sağlayıcının sayfası rezervasyondan önce açıktır: ekranın sorgusu ödemeden önce başlar, onaysız (boş) sayfa önbelleğe
# girer; ölçü onaydan rezervasyonu ilk gösteren yenilemeye kadar. İki ölçü için birer ortak sorgucu (rezervasyon başına
# sorgucu okuyucunun kotasını tüketip sistemi yavaşlatır, ölçüyü bozar): saniyede üç sorgu kadar, gateway'in istek
# sınırının (dakikada 600, ADR-0077) altında. Her iki ölçünün p50'si, p95'i ve en kötüsü yazılır (GITHUB_STEP_SUMMARY'ye
# de); p95 hedefi aşarsa, bir rezervasyon TIMEOUT_SECONDS içinde görünmezse ya da bir sorgu düşerse 1 ile çıkar. Sorgu
# aralığı ölçünün çözünürlüğü. Gereken araçlar: bash, curl, jq, GNU date (milisaniye).
set -euo pipefail

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
TOKEN_URL="${TOKEN_URL:-http://localhost:8180/realms/reservation/protocol/openid-connect/token}"
COUNT="${COUNT:-20}"
STORE_P95_SECONDS="${STORE_P95_SECONDS:-10}"
SCREEN_P95_SECONDS="${SCREEN_P95_SECONDS:-60}"
TIMEOUT_SECONDS="${TIMEOUT_SECONDS:-120}"
STORE_POLL_SECONDS="${STORE_POLL_SECONDS:-0.5}"
SCREEN_POLL_SECONDS="${SCREEN_POLL_SECONDS:-1}"

WORK="$(mktemp -d)"
# Çıkışta (hata da) sorgucular ve akışlar durur: arka planda kalıp sonraki ölçümü yüklemesinler. Çıkış kodu korunur
# (iş yokken kill 2 döner).
cleanup() {
  local rc=$? pids
  touch "$WORK/stop"
  pids="$(jobs -p)"
  [[ -n "$pids" ]] && kill $pids 2> /dev/null
  wait 2> /dev/null
  rm -rf "$WORK"
  exit "$rc"
}
trap cleanup EXIT

now_ms() { date +%s%3N; }

token() {
  curl -sS --fail -d grant_type=password -d client_id=reservation-dev-cli -d "username=$1" -d password=test \
    "$TOKEN_URL" | jq -er .access_token
}

# api <yöntem> <yol> <token> <beklenen durum> [gövde] [ek başlık]: yanıtın gövdesi stdout'a; başka durumda stderr'e yazıp 1.
api() {
  local method="$1" path="$2" token="$3" expected="$4" body="${5:-}" header="${6:-}" out status
  out="$(mktemp -p "$WORK")"
  local args=(-sS -o "$out" -w '%{http_code}' -X "$method" -H "Authorization: Bearer $token" -H 'Accept: application/json')
  [[ -n "$body" ]] && args+=(-H 'Content-Type: application/json' -d "$body")
  [[ -n "$header" ]] && args+=(-H "$header")
  status="$(curl "${args[@]}" "$GATEWAY_URL$path")"
  if [[ "$status" != "$expected" ]]; then
    echo "$method $path: durum $status, beklenen $expected: $(head -c 300 "$out")" >&2
    return 1
  fi
  cat "$out"
}

new_key() {
  local h
  h="$(od -An -N16 -tx1 /dev/urandom | tr -d " \n")"
  printf "%s-%s-4%s-%x%s-%s\n" "${h:0:8}" "${h:8:4}" "${h:13:3}" $(( (16#${h:16:1} & 3) | 8 )) "${h:17:3}" "${h:20:12}"
}

# poll <ad> <sabit son ya da boş> <aralık>: koşunun penceresini (RUN_FROM'dan) $WORK/stop görünene dek sorgular; ilk kez
# CONFIRMED görülen her rezervasyon için "<kimlik> <onaydan görülene ms>" satırını $WORK/<ad>.seen'e ekler. Son boşsa her
# sorguda kayar (önbelleksiz). Tek sorgucu: ölçüm okuyucunun kotasını (dakikada 1200 sorgu, ADR-0079) tüketmez.
poll() {
  local name="$1" fixed_to="$2" every="$3" to now id updated
  : > "$WORK/$name.seen"
  until [[ -e "$WORK/stop" ]]; do
    to="${fixed_to:-$(date -u -d '+1 hour' +%Y-%m-%dT%H:%M:%S.%3NZ)}"
    api GET "/api/v1/reports/bookings?from=$RUN_FROM&to=$to&status=CONFIRMED&size=500" "$PROVIDER" 200 \
      > "$WORK/$name.page" || { echo "$name: raporun sorgusu düştü" >&2; return 1; }
    now="$(now_ms)"
    while read -r id updated; do
      grep -q "^$id " "$WORK/$name.seen" && continue
      echo "$id $(( now - $(date -d "$updated" +%s%3N) ))" >> "$WORK/$name.seen"
    done < <(jq -r '.items[] | "\(.bookingId) \(.updatedAt)"' "$WORK/$name.page")
    sleep "$every"
  done
}

# flow: bir rezervasyonu açar ve öder; kimliğini $WORK/bookings'e ekler.
flow() {
  local hold booking
  hold="$(api POST "/api/v1/events/$EVENT_ID/sections/SAHA/holds" "$CUSTOMER" 201 '{"quantity":1}' | jq -er .id)"
  booking="$(api POST /api/v1/bookings "$CUSTOMER" 201 \
    "{\"kind\":\"QUANTITY\",\"holdId\":\"$hold\",\"eventId\":\"$EVENT_ID\",\"section\":\"SAHA\"}" | jq -er .id)"
  api POST "/api/v1/bookings/$booking/payment" "$CUSTOMER" 202 '{"paymentMethod":"card"}' \
    "Idempotency-Key: $(new_key)" > /dev/null
  echo "$booking" >> "$WORK/bookings"
}

# percentile <yüzde> <dosya>: en yakın sıra yöntemi (sıralı listede ceil(p/100 * n). eleman).
percentile() {
  local n rank
  n="$(wc -l < "$2")"
  rank=$(( ($1 * n + 99) / 100 ))
  sort -n "$2" | sed -n "${rank}p"
}

echo "Token'lar ($TOKEN_URL)"
PROVIDER="$(token orhan)"
CUSTOMER="$(token ayse)"

echo "Kaynak ve etkinlik ($GATEWAY_URL)"
RESOURCE_ID="$(api POST /api/v1/resources "$PROVIDER" 201 \
  "{\"name\":\"Tazelik Alanı\",\"sections\":[{\"code\":\"SAHA\",\"capacity\":$(( COUNT * 2 ))}]}" | jq -er .id)"
STARTS_AT="$(date -u -d '+30 days' +%Y-%m-%dT%H:00:00Z)"
ENDS_AT="$(date -u -d '+30 days 2 hours' +%Y-%m-%dT%H:00:00Z)"
EVENT_ID="$(api POST /api/v1/events "$PROVIDER" 201 \
  "{\"name\":\"Tazelik\",\"resourceId\":\"$RESOURCE_ID\",\"startsAt\":\"$STARTS_AT\",\"endsAt\":\"$ENDS_AT\",\"prices\":[{\"section\":\"SAHA\",\"amount\":100,\"currency\":\"TRY\"}]}" \
  | jq -er .id)"
api POST "/api/v1/events/$EVENT_ID/publish" "$PROVIDER" 200 > /dev/null

# Koşunun penceresi: sağlayıcının ekranı bu pencereyi gösterir (sonu sabit, önbelleğin anahtarı koşu boyunca aynı).
RUN_FROM="$(date -u -d '-5 seconds' +%Y-%m-%dT%H:%M:%SZ)"
SCREEN_TO="$(date -u -d '+1 hour' +%Y-%m-%dT%H:%M:%SZ)"

echo "$COUNT rezervasyon aynı anda; okuma modeli ve sağlayıcının ekranı ayrı ayrı sorgulanır"
poll store "" "$STORE_POLL_SECONDS" &
store_pid=$!
poll screen "$SCREEN_TO" "$SCREEN_POLL_SECONDS" &
screen_pid=$!
pids=()
for _ in $(seq 1 "$COUNT"); do
  flow &
  pids+=($!)
  sleep 0.1
done
failed=0
for pid in "${pids[@]}"; do wait "$pid" || failed=$((failed + 1)); done
(( failed == 0 )) || { touch "$WORK/stop"; echo "HATA: $failed rezervasyonun akışı düştü (yukarıda)" >&2; exit 1; }

# Her rezervasyon iki sorgucuda da görünene dek (en çok TIMEOUT_SECONDS).
deadline=$(( $(date +%s) + TIMEOUT_SECONDS ))
seen_all() { [[ "$(grep -cFf "$WORK/bookings" "$WORK/$1.seen" || true)" -ge "$COUNT" ]]; }
until { seen_all store && seen_all screen; } || (( $(date +%s) >= deadline )); do sleep 1; done
touch "$WORK/stop"
wait "$store_pid" || { echo "HATA: okuma modelinin sorgucusu düştü" >&2; exit 1; }
wait "$screen_pid" || { echo "HATA: ekranın sorgucusu düştü" >&2; exit 1; }

# Yalnızca bu koşunun rezervasyonları; görünmeyen sayılır.
timeouts=0
: > "$WORK/store"; : > "$WORK/screen"
while read -r booking; do
  for name in store screen; do
    ms="$(awk -v id="$booking" '$1 == id { print $2; exit }' "$WORK/$name.seen")"
    if [[ -z "$ms" ]]; then timeouts=$((timeouts + 1)); else echo $(( ms < 0 ? 0 : ms )) >> "$WORK/$name"; fi
  done
done < "$WORK/bookings"

seconds() { awk -v ms="$1" 'BEGIN { printf "%.1f s", ms / 1000 }'; }

# report <ad> <dosya> <hedef, s>: tablonun satırı; p95 hedefin üstündeyse 1.
report() {
  local name="$1" file="$2" target="$3" p50 p95 max
  if [[ ! -s "$file" ]]; then
    echo "| $name | 0 | - | - | - | $target s |"
    return 1
  fi
  p50="$(percentile 50 "$file")"; p95="$(percentile 95 "$file")"; max="$(sort -n "$file" | tail -1)"
  echo "| $name | $(wc -l < "$file") | $(seconds "$p50") | $(seconds "$p95") | $(seconds "$max") | $target s |"
  (( p95 <= target * 1000 ))
}

{
  echo "| Ölçü | Rezervasyon | p50 | p95 | En kötü | Hedef (p95) |"
  echo "|---|---|---|---|---|---|"
} > "$WORK/summary"
ok=true
report "Okuma modeli (önbelleksiz)" "$WORK/store" "$STORE_P95_SECONDS" >> "$WORK/summary" || ok=false
report "Sağlayıcının ekranı (önbellekle)" "$WORK/screen" "$SCREEN_P95_SECONDS" >> "$WORK/summary" || ok=false
cat "$WORK/summary"
[[ -n "${GITHUB_STEP_SUMMARY:-}" ]] && { echo "### Uçtan uca tazelik"; cat "$WORK/summary"; } >> "$GITHUB_STEP_SUMMARY"

(( timeouts == 0 )) || { echo "HATA: $timeouts ölçü $TIMEOUT_SECONDS saniyede görünmedi" >&2; exit 1; }
$ok || { echo "HATA: p95 hedefi aşıldı" >&2; exit 1; }
echo "Tazelik hedefleri tutuldu."
