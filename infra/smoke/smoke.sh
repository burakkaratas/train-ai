#!/usr/bin/env bash
# Smoke test (ADR-0049): imajlarla açılmış sistemde temel akış, gateway üzerinden.
#
#   docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
#   infra/smoke/smoke.sh
#
# Akış: token (Keycloak) -> kaynak ve etkinlik (sağlayıcı) -> adet tutması -> rezervasyon -> reddedilen ödeme ->
# ödeme -> aynı anahtarla tekrar -> satış inventory'de. Her adım durum kodunu ve yanıttaki alanı denetler; ilk
# uyuşmazlıkta isteği, yanıtı yazar ve 1 ile çıkar. Gereken araçlar: bash, curl, jq.
set -euo pipefail

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
TOKEN_URL="${TOKEN_URL:-http://localhost:8180/realms/reservation/protocol/openid-connect/token}"

RESPONSE="$(mktemp)"
HEADERS="$(mktemp)"
trap 'rm -f "$RESPONSE" "$HEADERS"' EXIT

fail() {
  echo "HATA: $1" >&2
  echo "--- yanıt başlıkları" >&2
  cat "$HEADERS" >&2
  echo "--- yanıt" >&2
  cat "$RESPONSE" >&2
  echo >&2
  exit 1
}

# call <yöntem> <yol> <token> <beklenen durum> [gövde] [ek başlık]
# Yanıt $RESPONSE'ta, başlıklar $HEADERS'ta.
call() {
  local method="$1" path="$2" token="$3" expected="$4" body="${5:-}" extra="${6:-}"
  local args=(-sS -o "$RESPONSE" -D "$HEADERS" -w '%{http_code}' -X "$method"
    -H "Authorization: Bearer $token" -H 'Accept: application/json')
  [[ -n "$body" ]] && args+=(-H 'Content-Type: application/json' -d "$body")
  [[ -n "$extra" ]] && args+=(-H "$extra")
  local status
  status="$(curl "${args[@]}" "$GATEWAY_URL$path")"
  [[ "$status" == "$expected" ]] || fail "$method $path: durum $status, beklenen $expected"
}

# expect <jq ifadesi> <beklenen değer> <açıklama>
expect() {
  local actual
  actual="$(jq -r "$1" "$RESPONSE")"
  [[ "$actual" == "$2" ]] || fail "$3: $1 = '$actual', beklenen '$2'"
  echo "  ok  $3"
}

# new_key: Idempotency-Key için rastgele bir UUID (v4). /proc ya da uuidgen her yerde yok (Windows Git Bash);
# /dev/urandom ve od var.
new_key() {
  local h
  h="$(od -An -N16 -tx1 /dev/urandom | tr -d " \n")"
  printf "%s-%s-4%s-%x%s-%s\n" "${h:0:8}" "${h:8:4}" "${h:13:3}" $(( (16#${h:16:1} & 3) | 8 )) "${h:17:3}" "${h:20:12}"
}

token() {
  curl -sS --fail -d grant_type=password -d client_id=reservation-dev-cli -d "username=$1" -d password=test \
    "$TOKEN_URL" | jq -er .access_token
}

echo "Token'lar ($TOKEN_URL)"
PROVIDER="$(token orhan)"
CUSTOMER="$(token ayse)"
echo "  ok  orhan (PROVIDER), ayse (CUSTOMER)"

echo "Kaynak ve etkinlik ($GATEWAY_URL)"
call POST /api/v1/resources "$PROVIDER" 201 '{"name":"Smoke Alanı","sections":[{"code":"SAHA","capacity":10}]}'
RESOURCE_ID="$(jq -er .id "$RESPONSE")"
echo "  ok  kaynak $RESOURCE_ID"

STARTS_AT="$(date -u -d '+30 days' +%Y-%m-%dT%H:00:00Z)"
ENDS_AT="$(date -u -d '+30 days 2 hours' +%Y-%m-%dT%H:00:00Z)"
call POST /api/v1/events "$PROVIDER" 201 \
  "{\"name\":\"Smoke\",\"resourceId\":\"$RESOURCE_ID\",\"startsAt\":\"$STARTS_AT\",\"endsAt\":\"$ENDS_AT\",\"prices\":[{\"section\":\"SAHA\",\"amount\":300,\"currency\":\"TRY\"}]}"
EVENT_ID="$(jq -er .id "$RESPONSE")"
call POST "/api/v1/events/$EVENT_ID/publish" "$PROVIDER" 200
echo "  ok  etkinlik $EVENT_ID yayında"

echo "Tutma ve rezervasyon"
call POST "/api/v1/events/$EVENT_ID/sections/SAHA/holds" "$CUSTOMER" 201 '{"quantity":2}'
HOLD_ID="$(jq -er .id "$RESPONSE")"
echo "  ok  2 adet tutuldu ($HOLD_ID)"

call POST /api/v1/bookings "$CUSTOMER" 201 \
  "{\"kind\":\"QUANTITY\",\"holdId\":\"$HOLD_ID\",\"eventId\":\"$EVENT_ID\",\"section\":\"SAHA\"}"
BOOKING_ID="$(jq -er .id "$RESPONSE")"
expect .status PENDING_PAYMENT "rezervasyon $BOOKING_ID ödeme bekliyor"
expect ".price.amount == 600" true "fiyat inventory'den (2 x 300; sayı olarak: yanıt 600.00)"

echo "Ödeme (booking -> payment -> inventory)"
call POST "/api/v1/bookings/$BOOKING_ID/payment" "$CUSTOMER" 422 '{"paymentMethod":"card-insufficient"}' \
  "Idempotency-Key: $(new_key)"
expect .errorCode BKG-BUS-0005 "yetersiz bakiye reddedildi"

KEY="$(new_key)"
call POST "/api/v1/bookings/$BOOKING_ID/payment" "$CUSTOMER" 200 '{"paymentMethod":"card"}' "Idempotency-Key: $KEY"
expect .status CONFIRMED "ödendi"
PAYMENT_ID="$(jq -er .paymentId "$RESPONSE")"

call POST "/api/v1/bookings/$BOOKING_ID/payment" "$CUSTOMER" 200 '{"paymentMethod":"card"}' "Idempotency-Key: $KEY"
grep -qi '^idempotent-replayed: true' "$HEADERS" || fail "aynı anahtarla tekrar: Idempotent-Replayed başlığı yok"
expect .paymentId "$PAYMENT_ID" "aynı anahtarla tekrar aynı ödemeyi döndü"

call GET "/api/v1/events/$EVENT_ID/sections/SAHA/availability" "$CUSTOMER" 200
expect .available 8 "satış inventory'de (10 yerden 8'i boş)"

echo "Smoke test geçti."
