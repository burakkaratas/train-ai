#!/usr/bin/env bash
# Smoke test (ADR-0049): imajlarla açılmış sistemde temel akış, gateway üzerinden.
#
#   docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
#   infra/smoke/smoke.sh
#
# Akış: token (Keycloak) -> kaynak ve etkinlik (sağlayıcı) -> adet tutması -> rezervasyon -> reddedilen ödeme ->
# ödeme -> aynı anahtarla tekrar -> satış inventory'de -> rapor ClickHouse'tan -> e-postalar Mailpit'te -> ödemenin izi
# Tempo'da (ADR-0056).
# Ödeme saga-service'in orkestrasyonuyla (ADR-0074, ADR-0076): istek 202 ve PAYING döner, sonuç rezervasyon sorgulanarak beklenir. Her adım durum kodunu ve
# yanıttaki alanı denetler; ilk uyuşmazlıkta isteği, yanıtı yazar ve 1 ile çıkar. Gereken araçlar: bash, curl, jq.
#
# İz: ödeme isteği bilinen bir traceparent'la gider (örneklenmiş). Gateway izi sürdürür; booking'in ödeme isteği olayı,
# saga-service'in komutları, payment'ın sonucu, inventory'nin satışı ve onay olayıyla notification aynı izin altında span
# yazar (Kafka başlığı, outbox'ta saklanır; ADR-0072, ADR-0075, ADR-0076). Betik izi Tempo'nun API'sinden
# (TEMPO_URL) okur ve beklenen servisleri ve span'leri arar.
# TEMPO_URL boşsa iz denetimi atlanır.
#
# Log: payment'ın sahte sağlayıcı satırı (INFO, event.action=payment.charge) ödeme isteğinin içinde yazılır ve izle aynı trace.id'yi taşır (ADR-0018).
# Betik satırı Loki'nin API'sinden (LOKI_URL) structured metadata süzgeciyle arar ve etiket sayısını denetler (ADR-0059).
# LOKI_URL boşsa log denetimi atlanır (kind: log toplayıcı yok).
# Metrik: Prometheus (PROMETHEUS_URL) her servisin kaynağını görüyor mu (target_info, OTLP ile itilir; ADR-0062), ödeme
# sayacı ve gateway'in istek histogramı var mı, etiket adlarında kimlik yok mu. PROMETHEUS_URL boşsa atlanır. Servis sayısı
# METRIC_SERVICES (on: membership-service, reporting-service, backoffice-service ve web-bff dahil; compose'da ve kind'da, step-14.13, step-14.11, step-17.2).
# Backoffice (ADR-0089): girişsiz istek Keycloak'ın giriş sayfasına varır (BACKOFFICE_URL; compose'da 8087, kind'da Envoy'un
# 8080'i). BACKOFFICE_URL boşsa atlanır.
# web-bff (ADR-0095): girişsiz sayfa Keycloak'a (PKCE, reservation-web-bff), girişsiz /api/me 401 ProblemDetail, yönlendirme yok
# (WEB_URL; compose'da ve kind'da 8088). WEB_URL boşsa atlanır.
# ADMIN panoları (ADR-0090): Grafana'nın API'si (GRAFANA_URL, yerel yönetici GRAFANA_AUTH): yönetim panosu açılıyor, her
# ClickHouse panelinin sorgusu hatasız, akışın rezervasyonu grafana_ro ile okuma modelinde. GRAFANA_URL boşsa atlanır.
set -euo pipefail

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
TEMPO_URL="${TEMPO_URL-http://localhost:3200}"
LOKI_URL="${LOKI_URL-http://localhost:3100}"
PROMETHEUS_URL="${PROMETHEUS_URL-http://localhost:9090}"
PYROSCOPE_URL="${PYROSCOPE_URL-http://localhost:4040}"
METRIC_SERVICES="${METRIC_SERVICES:-10}"
BACKOFFICE_URL="${BACKOFFICE_URL-http://localhost:8087/backoffice}"
WEB_URL="${WEB_URL-http://localhost:8088}"
MAILPIT_URL="${MAILPIT_URL-http://localhost:8025}"
GRAFANA_URL="${GRAFANA_URL-http://localhost:3000}"
GRAFANA_AUTH="${GRAFANA_AUTH:-admin:admin}"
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

# call <yöntem> <yol> <token> <beklenen durum> [gövde] [ek başlık...]
# Yanıt $RESPONSE'ta, başlıklar $HEADERS'ta.
call() {
  local method="$1" path="$2" token="$3" expected="$4" body="${5:-}" extra=("${@:6}")
  local args=(-sS -o "$RESPONSE" -D "$HEADERS" -w '%{http_code}' -X "$method"
    -H "Authorization: Bearer $token" -H 'Accept: application/json')
  [[ -n "$body" ]] && args+=(-H 'Content-Type: application/json' -d "$body")
  local header
  for header in "${extra[@]}"; do
    [[ -n "$header" ]] && args+=(-H "$header")
  done
  local status
  status="$(curl "${args[@]}" "$GATEWAY_URL$path")"
  [[ "$status" == "$expected" ]] || fail "$method $path: durum $status, beklenen $expected"
}

# settled <rezervasyon>: ödemenin sonucu gelene dek (PAYING değil) rezervasyonu sorgular, en çok 30 saniye (ADR-0074).
settled() {
  local status=""
  for _ in $(seq 1 60); do
    call GET "/api/v1/bookings/$1" "$CUSTOMER" 200
    status="$(jq -r .status "$RESPONSE")"
    [[ "$status" != "PAYING" ]] && return 0
    sleep 0.5
  done
  fail "rezervasyon $1 30 saniyede sonuçlanmadı (hâlâ PAYING)"
}

# fee_settled <üyelik>: ücretin sonucu gelene dek üyeliği sorgular, en çok 30 saniye (ADR-0104).
fee_settled() {
  for _ in $(seq 1 60); do
    call GET "/api/v1/memberships/$1" "$CUSTOMER" 200
    [[ "$(jq -r .paymentInProgress "$RESPONSE")" == "false" ]] && return 0
    sleep 0.5
  done
  fail "üyelik $1 30 saniyede sonuçlanmadı (ödeme hâlâ sürüyor)"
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

# Raporun penceresi (ADR-0081): rezervasyonun açılış anı betiğin başından sonra.
REPORT_FROM="$(date -u -d '-5 minutes' +%Y-%m-%dT%H:%M:%SZ)"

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
# Etkinliğin sağlayıcısı orhan'ın sub'ı: rezervasyon onu teklifle alır (ADR-0057).
PROVIDER_ID="$(jq -er .providerId "$RESPONSE")"
call POST "/api/v1/events/$EVENT_ID/publish" "$PROVIDER" 200
echo "  ok  etkinlik $EVENT_ID yayında"

echo "Üyelik planı (ADR-0103)"
call POST /api/v1/plans "$PROVIDER" 201 \
  '{"name":"Smoke Planı","terms":{"amount":100,"currency":"TRY","periodMonths":1,"discountPercent":10}}'
PLAN_ID="$(jq -er .id "$RESPONSE")"
call POST "/api/v1/plans/$PLAN_ID/versions" "$PROVIDER" 200 '{"amount":120,"currency":"TRY","periodMonths":1,"discountPercent":10}'
expect .current.number 2 "yeni sürüm yayında"
call GET "/api/v1/plans/$PLAN_ID/versions" "$CUSTOMER" 200
expect ".items[1].amount == 100" true "1. sürümün ücreti değişmedi (müşteri okudu)"
call POST "/api/v1/plans/$PLAN_ID/close" "$(token zeynep)" 404
echo "  ok  başka sağlayıcı planı kapatamaz (404)"

# Üye olma ve ücret (ADR-0104): komut membership-payment.commands'ta, sonuç membership-payment.events'te. İptal edilen üyelik
# dönem sonuna kadar açık kalır; aynı ortamda ikinci çalıştırma yeni üyelik açamaz, senaryo atlanır.
echo "Üyelik (membership-payment.commands -> payment -> membership-payment.events)"
call GET "/api/v1/memberships?limit=100" "$CUSTOMER" 200
OPEN="$(jq -r --arg p "$PROVIDER_ID" \
  '[.items[] | select(.providerId == $p and (.status | IN("PENDING_PAYMENT", "ACTIVE", "PAST_DUE"))) | .id] | first // ""' "$RESPONSE")"
if [[ -n "$OPEN" ]]; then
  echo "  --  atlandı: ayse'nin orhan'da önceki çalıştırmadan açık üyeliği var ($OPEN)"
else
  JOIN="{\"planId\":\"$PLAN_ID\",\"planVersion\":2,\"paymentMethod\":\"card-insufficient\"}"
  KEY="$(new_key)"
  call POST /api/v1/memberships "$CUSTOMER" 202 "$JOIN" "Idempotency-Key: $KEY"
  MEMBERSHIP_ID="$(jq -er .id "$RESPONSE")"
  call POST /api/v1/memberships "$CUSTOMER" 202 "$JOIN" "Idempotency-Key: $KEY"
  expect .id "$MEMBERSHIP_ID" "aynı anahtarla tekrar aynı üyelik"
  fee_settled "$MEMBERSHIP_ID"
  expect .status PENDING_PAYMENT "reddedilen ücret üyeliği açmadı"
  expect .paymentFailure INSUFFICIENT_FUNDS "ret nedeni üyelikte"
  call POST "/api/v1/memberships/$MEMBERSHIP_ID/payment" "$CUSTOMER" 202 '{"paymentMethod":"card"}' \
    "Idempotency-Key: $(new_key)"
  fee_settled "$MEMBERSHIP_ID"
  expect .status ACTIVE "ücret alındı, üyelik başladı"
  call POST /api/v1/memberships "$CUSTOMER" 409 "$JOIN" "Idempotency-Key: $(new_key)"
  expect .errorCode MBR-BUS-0006 "aynı sağlayıcıda ikinci üyelik yok"
  call POST "/api/v1/memberships/$MEMBERSHIP_ID/cancel" "$CUSTOMER" 200
  expect '.status == "ACTIVE" and .cancelRequestedAt != null' true "iptal dönem sonunda geçerli"
fi
# Her çalıştırma bir plan açar: müşterinin listesinde kalmasın.
call POST "/api/v1/plans/$PLAN_ID/close" "$PROVIDER" 200

echo "Tutma ve rezervasyon"
# Üyelik inventory'nin kopyasına membership.events'ten birkaç saniyede gelir (ADR-0105): senaryo koştuysa tutar %10
# indirimli olana dek tutma bırakılıp yinelenir, en çok 30 saniye. Atlandıysa açık üyelik öncekidir, tutar tutmadan alınır.
for _ in $(seq 1 30); do
  call POST "/api/v1/events/$EVENT_ID/sections/SAHA/holds" "$CUSTOMER" 201 '{"quantity":2}'
  HOLD_ID="$(jq -er .id "$RESPONSE")"
  TOTAL="$(jq -er .price.amount "$RESPONSE")"
  [[ -z "${MEMBERSHIP_ID:-}" ]] || jq -e '.price.amount == 540' "$RESPONSE" > /dev/null && break
  call DELETE "/api/v1/events/$EVENT_ID/sections/SAHA/holds/$HOLD_ID" "$CUSTOMER" 204
  sleep 1
done
[[ -z "${MEMBERSHIP_ID:-}" ]] || expect ".price.amount == 540" true "üyenin indirimi tutmada (2 x 300, %10)"
echo "  ok  2 adet tutuldu ($HOLD_ID), $TOTAL TRY"

call POST /api/v1/bookings "$CUSTOMER" 201 \
  "{\"kind\":\"QUANTITY\",\"holdId\":\"$HOLD_ID\",\"eventId\":\"$EVENT_ID\",\"section\":\"SAHA\"}"
BOOKING_ID="$(jq -er .id "$RESPONSE")"
expect .status PENDING_PAYMENT "rezervasyon $BOOKING_ID ödeme bekliyor"
expect ".price.amount == $TOTAL" true "fiyat tutmada sabitlenen tutar ($TOTAL)"
expect .providerId "$PROVIDER_ID" "sağlayıcı tekliften (etkinliğin sağlayıcısı, ADR-0057)"

echo "Ödeme (booking.events -> saga -> payment.commands -> payment.events -> saga -> inventory.commands -> inventory.events -> saga -> booking.commands)"
call POST "/api/v1/bookings/$BOOKING_ID/payment" "$CUSTOMER" 202 '{"paymentMethod":"card-insufficient"}' \
  "Idempotency-Key: $(new_key)"
expect .status PAYING "ödeme istendi (202)"
settled "$BOOKING_ID"
expect .status PENDING_PAYMENT "yetersiz bakiye reddedildi, rezervasyon yeniden ödeme bekliyor"
expect .paymentFailure INSUFFICIENT_FUNDS "ret nedeni rezervasyonda"

KEY="$(new_key)"
# W3C traceparent: 00-<iz, 32 hex>-<ebeveyn span, 16 hex>-01 (örneklenmiş).
TRACE_ID="$(od -An -N16 -tx1 /dev/urandom | tr -d " \n")"
call POST "/api/v1/bookings/$BOOKING_ID/payment" "$CUSTOMER" 202 '{"paymentMethod":"card"}' "Idempotency-Key: $KEY" \
  "traceparent: 00-$TRACE_ID-$(od -An -N8 -tx1 /dev/urandom | tr -d " \n")-01"
expect .status PAYING "ödeme istendi (202)"
grep -qi "^location: .*/api/v1/bookings/$BOOKING_ID" "$HEADERS" || fail "202'de rezervasyonun Location'ı yok"
# ADR-0077: Location istemcinin gördüğü adres (gateway'in ya da Envoy'un), servisin iç adresi değil (X-Forwarded-*).
grep -qi "^location: $GATEWAY_URL/api/v1/bookings/$BOOKING_ID" "$HEADERS" || fail "Location gateway'in adresi değil ($GATEWAY_URL)"

call POST "/api/v1/bookings/$BOOKING_ID/payment" "$CUSTOMER" 202 '{"paymentMethod":"card"}' "Idempotency-Key: $KEY"
grep -qi '^idempotent-replayed: true' "$HEADERS" || fail "aynı anahtarla tekrar: Idempotent-Replayed başlığı yok"
# Tekrar rezervasyonun şimdiki halini döner (ADR-0074): sonuç bu arada geldiyse CONFIRMED.
expect '.status == "PAYING" or .status == "CONFIRMED"' true "aynı anahtarla tekrar yeniden ödeme istemedi"

settled "$BOOKING_ID"
expect .status CONFIRMED "ödendi ve satıldı"
expect '.paymentId != null' true "ödemesiyle"
expect .paymentFailure null "önceki ret nedeni silindi"

call GET "/api/v1/events/$EVENT_ID/sections/SAHA/availability" "$CUSTOMER" 200
expect .available 8 "satış inventory'de (10 yerden 8'i boş)"

# Rapor (ADR-0081, ADR-0082, ADR-0086): booking'in olayları Kafka'dan reporting-service'e, oradan ClickHouse'a; sağlayıcı
# raporu gateway üzerinden okur. Satır onaylı haliyle gelene kadar beklenir: olay ayrı bir yoldan gelir, rapor önbellekte
# 30 saniye kalır (ADR-0085; olaydan önce okunan boş sayfa o kadar daha döner). En çok 60 saniye.
echo "Rapor (reporting-service, ClickHouse)"
report_status=""
for _ in $(seq 1 60); do
  call GET "/api/v1/reports/bookings?from=$REPORT_FROM&to=$(date -u -d '+1 hour' +%Y-%m-%dT%H:%M:%SZ)" "$PROVIDER" 200
  report_status="$(jq -r --arg id "$BOOKING_ID" '[.items[] | select(.bookingId == $id) | .status] | first // ""' "$RESPONSE")"
  [[ "$report_status" == CONFIRMED ]] && break
  sleep 1
done
[[ "$report_status" == CONFIRMED ]] || fail "rezervasyon sağlayıcının raporunda onaylı değil (bulunan: '${report_status}')"
expect "[.items[] | select(.bookingId == \"$BOOKING_ID\")] | first | .price.amount == $TOTAL and .providerId == \"$PROVIDER_ID\"" true \
  "rezervasyon sağlayıcının raporunda: onaylı, $TOTAL, kendi kimliğiyle"

# Kişisel veri (ADR-0108): kullanıcı kendi verisini Keycloak'tan okur; sağlayıcı hesabı silinmez. Silmenin kendisi Playwright'ta
# (account.spec.ts): burada tohum kullanıcı silinirdi.
echo "Hesap (membership-service -> Keycloak)"
call GET /api/v1/account "$CUSTOMER" 200
expect '.email | contains("@")' true "kullanıcının e-postası Keycloak'tan"
call DELETE /api/v1/account "$PROVIDER" 409

# Üyelik raporu (ADR-0107): sağlayıcı üyeyi planında (kim olduğu yazılmadan) ve raporunda görür, başka sağlayıcı görmez.
# Plan geliri ayrı uçta. Senaryo atlandıysa (açık üyelik önceden var) planın üyesi yok, denetim de atlanır.
if [[ -n "${MEMBERSHIP_ID:-}" ]]; then
  echo "Üyelik raporu (membership.events, membership-payment.events -> reporting)"
  call GET "/api/v1/plans/$PLAN_ID/members" "$PROVIDER" 200
  expect '[.items[].id] | join(",")' "$MEMBERSHIP_ID" "üye planın listesinde"
  expect '[.items[] | keys[]] | any(test("customer|mail|name"; "i"))' false "listede üyenin kim olduğu yok"
  call GET "/api/v1/plans/$PLAN_ID/members" "$(token zeynep)" 404
  DAYS="from=$(date -u -d '-1 day' +%Y-%m-%d)&to=$(date -u -d '+1 day' +%Y-%m-%d)"
  joined=""
  for _ in $(seq 1 60); do
    call GET "/api/v1/reports/memberships?$DAYS" "$PROVIDER" 200
    joined="$(jq -r --arg id "$PLAN_ID" '[.plans[] | select(.planId == $id) | .members | select(.leaving == 1) | .joined] | first // ""' "$RESPONSE")"
    call GET "/api/v1/reports/membership-revenue?$DAYS" "$PROVIDER" 200
    fees="$(jq -r '[.days[] | select(.currency == "TRY") | .amount] | add // 0 | . >= 120' "$RESPONSE")"
    [[ "$joined" == 1 && "$fees" == true ]] && break
    sleep 1
  done
  [[ "$joined" == 1 ]] || fail "üye sağlayıcının raporunda değil (katılan: '$joined')"
  echo "  ok  üye raporda: katıldı, dönem sonunda ayrılacak"
  [[ "$fees" == true ]] || fail "üyelik ücreti plan gelirinde değil: $(jq -c . "$RESPONSE")"
  echo "  ok  üyelik ücreti plan gelirinde"
fi

# Mutabakat (ADR-0087): yönetici bugünü elle karşılaştırır; reporting booking ve payment'ın günlük toplamlarını servis
# hesabıyla alır, okuma modelininkiyle karşılaştırır. O an yolda olan olay (reddedilen ödemenin sonucu, süre aşımı)
# geçici fark yapabilir: en çok 30 saniye yeniden denenir.
echo "Mutabakat (reporting-service, booking ve payment)"
ADMIN="$(token ada)"
TODAY="$(date -u +%Y-%m-%d)"
matched=""
for _ in $(seq 1 15); do
  call POST "/api/v1/reports/reconciliations?day=$TODAY" "$ADMIN" 200
  matched="$(jq -r '[.sources[] | select(.matches) | .source] | join(",")' "$RESPONSE")"
  [[ "$matched" == "booking,payment" ]] && break
  sleep 2
done
[[ "$matched" == "booking,payment" ]] || fail "okuma modeli bugün sahipleriyle uyuşmuyor: $(jq -c .sources "$RESPONSE")"
echo "  ok  bugünün rezervasyonları ve ödemeleri okuma modelinde sahipleriyle aynı"

# Denetim kaydı (ADR-0088, ADR-0089): yönetici etkinliğin zaman çizelgesini gateway'in yönetici yolundan okur
# (/api/v1/admin/inventory/** inventory'nin /api/v1/admin/**'una). En yenisi önce: sağlayıcının yayınlaması, öncesinde
# oluşturması.
echo "Denetim kaydı (inventory-service, gateway'in yönetici yolu)"
call GET "/api/v1/admin/inventory/audit-events?targetType=event&targetId=$EVENT_ID" "$ADMIN" 200
expect '[.[].action] | join(",")' "event.publish,event.create" "etkinliğin yayınlanması ve oluşturulması, en yenisi önce"
expect '.[0].outcome' "success" "yayınlama başarılı kaydedildi"

# Backoffice (ADR-0089): girişsiz istek önce kendi giriş yoluna, oradan Keycloak'a (PKCE S256) yönlenir; Keycloak'ın
# giriş sayfası açılır (istemci ve dönüş adresi realm'de kayıtlı, yoksa Keycloak 400 döner).
if [[ -n "$BACKOFFICE_URL" ]]; then
  echo "Backoffice ($BACKOFFICE_URL)"
  JAR="$(mktemp)"
  status="$(curl -sS -o /dev/null -D "$HEADERS" -w '%{http_code}' -c "$JAR" "$BACKOFFICE_URL/")"
  login="$(sed -n 's/^[Ll]ocation: *//p' "$HEADERS" | tr -d '\r')"
  # Spring'in yönlendirmesi göreli olabilir (/backoffice/oauth2/...): adresin köküyle tamamlanır.
  [[ "$login" == /* ]] && login="$(sed -E 's#^(https?://[^/]+).*#\1#' <<< "$BACKOFFICE_URL")$login"
  [[ "$status" == "302" && "$login" == *"/backoffice/oauth2/authorization/reservation-user" ]] \
    || fail "GET $BACKOFFICE_URL/: durum $status, yönlendirme '$login' (giriş yolu bekleniyordu)"
  status="$(curl -sS -o /dev/null -D "$HEADERS" -w '%{http_code}' -b "$JAR" -c "$JAR" "$login")"
  authorize="$(sed -n 's/^[Ll]ocation: *//p' "$HEADERS" | tr -d '\r')"
  [[ "$status" == "302" && "$authorize" == *"client_id=reservation-backoffice"* && "$authorize" == *"code_challenge_method=S256"* ]] \
    || fail "giriş yolu: durum $status, yönlendirme '$authorize' (Keycloak, istemci reservation-backoffice, PKCE bekleniyordu)"
  status="$(curl -sS -o "$RESPONSE" -D "$HEADERS" -w '%{http_code}' "$authorize")"
  rm -f "$JAR"
  [[ "$status" == "200" ]] && grep -q 'login-actions/authenticate' "$RESPONSE" \
    || fail "Keycloak'ın giriş sayfası açılmadı: durum $status"
  echo "  ok  girişsiz istek Keycloak'ın giriş sayfasına (PKCE, reservation-backoffice)"
fi

# web-bff (ADR-0095, ADR-0096): sayfa isteği girişe (Keycloak, PKCE, reservation-web-bff) yönlenir; XHR'nin aldığı 401 ise
# yönlendirmesiz ProblemDetail. Çerezde token yok: Set-Cookie yalnızca oturum (HttpOnly) ve XSRF belirteci olabilir.
if [[ -n "$WEB_URL" ]]; then
  echo "web-bff ($WEB_URL)"
  JAR="$(mktemp)"
  status="$(curl -sS -o /dev/null -D "$HEADERS" -w '%{http_code}' -c "$JAR" "$WEB_URL/")"
  login="$(sed -n 's/^[Ll]ocation: *//p' "$HEADERS" | tr -d '\r')"
  [[ "$login" == /* ]] && login="$(sed -E 's#^(https?://[^/]+).*#\1#' <<< "$WEB_URL")$login"
  [[ "$status" == "302" && "$login" == *"/oauth2/authorization/reservation-user" ]] \
    || fail "GET $WEB_URL/: durum $status, yönlendirme '$login' (giriş yolu bekleniyordu)"
  status="$(curl -sS -o /dev/null -D "$HEADERS" -w '%{http_code}' -b "$JAR" -c "$JAR" "$login")"
  authorize="$(sed -n 's/^[Ll]ocation: *//p' "$HEADERS" | tr -d '\r')"
  rm -f "$JAR"
  [[ "$status" == "302" && "$authorize" == *"client_id=reservation-web-bff"* && "$authorize" == *"code_challenge_method=S256"* ]] \
    || fail "giriş yolu: durum $status, yönlendirme '$authorize' (Keycloak, istemci reservation-web-bff, PKCE bekleniyordu)"
  status="$(curl -sS -o "$RESPONSE" -D "$HEADERS" -w '%{http_code}' -H "Accept: application/json" "$WEB_URL/api/me")"
  [[ "$status" == "401" ]] && ! grep -qi '^location:' "$HEADERS" && grep -qi '^content-type: *application/problem+json' "$HEADERS" \
    || fail "GET $WEB_URL/api/me girişsiz: durum $status (401 ProblemDetail, yönlendirmesiz bekleniyordu)"
  # 401'i api-gateway de verir; XSRF-TOKEN çerezini yalnızca web-bff yazar (yanlış yönlendirmeyi yakalar, ADR-0100).
  grep -qi '^set-cookie: *XSRF-TOKEN=' "$HEADERS" \
    || fail "GET $WEB_URL/api/me yanıtı web-bff'ten değil (XSRF-TOKEN çerezi yok): /api başka bir servise yönleniyor"
  ! grep -i '^set-cookie:' "$HEADERS" | grep -qiv 'set-cookie: *\(SESSION\|XSRF-TOKEN\)=' \
    || fail "web-bff tarayıcıya oturum ve XSRF dışında çerez yazıyor: $(grep -i '^set-cookie:' "$HEADERS")"
  echo "  ok  girişsiz sayfa Keycloak'a (PKCE, reservation-web-bff); girişsiz /api/me 401 ProblemDetail, yönlendirme yok"
fi

# Bildirim (ADR-0072): booking olayı Kafka'ya yazar, notification-service okuyup Mailpit'e gönderir. Konu ayse'nin
# dilinde (adresi ve dili notification-service Keycloak'tan okur, ADR-0108). Mailpit'in arama API'si gövdede de arar: rezervasyon numarası yeter.
# Olay ve e-posta istekten sonra, ayrı bir yolda: en çok 30 saniye beklenir. MAILPIT_URL boşsa atlanır.
if [[ -n "$MAILPIT_URL" ]]; then
  echo "Bildirim ($MAILPIT_URL)"
  subjects=""
  for _ in $(seq 1 30); do
    if curl -sSf -o "$RESPONSE" -G --data-urlencode "query=$BOOKING_ID" "$MAILPIT_URL/api/v1/search" 2>/dev/null; then
      subjects="$(jq -r '[.messages[] | select(any(.To[]; .Address == "ayse@reservation.test")) | .Subject] | sort | join(" | ")' "$RESPONSE")"
      [[ "$subjects" == "Rezervasyonunuz alındı | Rezervasyonunuz onaylandı" ]] && break
    fi
    sleep 1
  done
  [[ "$subjects" == "Rezervasyonunuz alındı | Rezervasyonunuz onaylandı" ]] \
    || fail "Mailpit'te rezervasyonun iki e-postası yok (bulunan: '${subjects}')"
  echo "  ok  ayse'ye iki e-posta: alındı ve onaylandı (Türkçe)"
  # Üyelik senaryosu koştuysa hoş geldin e-postası (ADR-0106): membership-notice.events'ten, aynı servisten.
  if [[ -n "${MEMBERSHIP_ID:-}" ]]; then
    subjects=""
    for _ in $(seq 1 30); do
      if curl -sSf -o "$RESPONSE" -G --data-urlencode "query=$MEMBERSHIP_ID" "$MAILPIT_URL/api/v1/search" 2>/dev/null; then
        subjects="$(jq -r '[.messages[] | select(any(.To[]; .Address == "ayse@reservation.test")) | .Subject] | join(" | ")' "$RESPONSE")"
        [[ "$subjects" == "Üyeliğiniz başladı" ]] && break
      fi
      sleep 1
    done
    [[ "$subjects" == "Üyeliğiniz başladı" ]] || fail "Mailpit'te üyeliğin hoş geldin e-postası yok (bulunan: '${subjects}')"
    echo "  ok  ayse'ye üyeliğin hoş geldin e-postası"
  fi
fi

if [[ -n "$TEMPO_URL" ]]; then
  echo "Ödemenin izi ($TEMPO_URL, $TRACE_ID)"
  # Span'ler toplu gönderilir (servis 5 saniye, Collector 2 saniye bekler): iz birkaç saniye sonra tamamlanır ve her
  # servisin paketi ayrı gelir. Dört servis görünür görünmez okumak yetmez: Redis span'i (payment) ya da bir sunucu span'i
  # sonraki pakette olabilir (CI'da ikisi de görüldü). Bu yüzden iz, aşağıdaki denetimlerin hepsi tutana dek yeniden
  # okunur (en çok 60 saniye); süre dolarsa denetimler neyin eksik kaldığını söyler.
  # Tempo'nun yanıtı OTLP JSON'u: servis adı kaynak özniteliğinde, veritabanı span'in özniteliğinde.
  # notification-service de izde (ADR-0072): onay olayı Kafka başlığında traceparent taşır, booking'in "booking.events
  # publish" (PRODUCER) span'i ile notification'ın "booking.events process" (CONSUMER) span'i aynı izin altında.
  EXPECTED_SERVICES="api-gateway booking-service inventory-service notification-service payment-service saga-service"
  EXPECTED_DATABASES="postgresql redis"
  EXPECTED_CONSUMERS="booking.events process,payment.commands process,payment.events process,inventory.commands process,inventory.events process,booking.commands process"
  for _ in $(seq 1 30); do
    if curl -sSf -o "$RESPONSE" -H 'Accept: application/json' "$TEMPO_URL/api/traces/$TRACE_ID" 2>/dev/null; then
      services="$(jq -r '[.. | objects | select(.key? == "service.name") | .value.stringValue] | unique | join(" ")' "$RESPONSE")"
      databases="$(jq -r '[.. | objects | select((.key? // "") | startswith("db.system")) | .value.stringValue] | unique | join(" ")' "$RESPONSE")"
      servers="$(jq -r '[.. | objects | select(.kind? == "SPAN_KIND_SERVER")] | length' "$RESPONSE")"
      consumers="$(jq -r '[.. | objects | select(.kind? == "SPAN_KIND_CONSUMER")] | length' "$RESPONSE")"
      # Zincirin her adımı ayrı beklenir: booking.events'in tüketici span'leri (saga ve notification, birden çok olay)
      # yediyi onay span'i gelmeden geçebiliyor (step-14.6'da bulundu); son adımı beklemek de yetmedi, saga'nın
      # payment.events span'i onaydan sonraki pakette geldi (step-14.7'nin CI'ında). Beklenen her ad izde olmalı.
      steps="$(jq -r --arg names "$EXPECTED_CONSUMERS" '[.. | objects | select(.kind? == "SPAN_KIND_CONSUMER") | .name]
        | unique | . as $seen | [$names | split(",")[] | select(. as $n | $seen | any(. == $n) | not)] | length' "$RESPONSE")"
      [[ "$services" == "$EXPECTED_SERVICES" && "$databases" == "$EXPECTED_DATABASES" && "$servers" -ge 2 && "$consumers" -ge 7 && "$steps" == 0 ]] && break
    fi
    sleep 2
  done
  expect '[.. | objects | select(.key? == "service.name") | .value.stringValue] | unique | join(" ")' \
    "$EXPECTED_SERVICES" "tek iz altı serviste"
  expect '[.. | objects | select((.key? // "") | startswith("db.system")) | .value.stringValue] | index("postgresql") != null' \
    true "PostgreSQL sorguları izde"
  expect '[.. | objects | select((.key? // "") | startswith("db.system")) | .value.stringValue] | index("redis") != null' \
    true "Redis komutları izde"
  # HTTP yalnızca istemciden: gateway ve booking. Servisler arası adımlar Kafka'dan: katılımcılar olay yazar, saga-service
  # olayları okuyup bir sonraki komutu yazar (ADR-0076).
  expect '[.. | objects | select(.kind? == "SPAN_KIND_SERVER")] | length >= 2' true "sunucu span'leri (gateway, booking)"
  expect '[.. | objects | select(.kind? == "SPAN_KIND_PRODUCER" and .name == "booking.events publish")] | length >= 1' \
    true "ödeme isteği Kafka'ya izle yazıldı (booking)"
  expect '[.. | objects | select(.kind? == "SPAN_KIND_CONSUMER" and .name == "booking.events process")] | length >= 2' \
    true "istek ve onay aynı izde işlendi (saga, notification)"
  expect '[.. | objects | select(.kind? == "SPAN_KIND_CONSUMER" and .name == "payment.commands process")] | length >= 1' \
    true "tahsil komutu aynı izde işlendi (payment)"
  expect '[.. | objects | select(.kind? == "SPAN_KIND_CONSUMER" and .name == "payment.events process")] | length >= 1' \
    true "ödemenin sonucu aynı izde işlendi (saga)"
  expect '[.. | objects | select(.kind? == "SPAN_KIND_CONSUMER" and .name == "inventory.commands process")] | length >= 1' \
    true "satış komutu aynı izde işlendi (inventory)"
  expect '[.. | objects | select(.kind? == "SPAN_KIND_CONSUMER" and .name == "inventory.events process")] | length >= 1' \
    true "satış aynı izde işlendi (saga)"
  expect '[.. | objects | select(.kind? == "SPAN_KIND_CONSUMER" and .name == "booking.commands process")] | length >= 1' \
    true "onay komutu aynı izde işlendi (booking)"
  # Ölçüm, denetim değil: servis başına span sayısı.
  spans="$(jq -r '[.. | objects | select(has("resource") and has("scopeSpans"))
    | {service: ([.resource.attributes[]? | select(.key == "service.name") | .value.stringValue] | first),
       count: ([.scopeSpans[].spans[]?] | length)}]
    | group_by(.service) | map("\(.[0].service)=\(map(.count) | add)") | join(" ")' "$RESPONSE" 2>/dev/null || true)"
  echo "  span'ler: ${spans:-?}"
fi

if [[ -n "$LOKI_URL" ]]; then
  echo "Ödemenin logları ($LOKI_URL, $TRACE_ID)"
  # Satır Docker'ın dosyasından Collector'a (200 ms yoklama), toplu olarak (2 s) Loki'ye gider: birkaç saniye. Kabul
  # kriteri 30 saniye. trace_id etiket değil, structured metadata: sorgu akış seçiciden sonra süzer.
  QUERY='{service_name="payment-service", log_type="application"} | trace_id="'"$TRACE_ID"'"'
  for _ in $(seq 1 15); do
    if curl -sSf -o "$RESPONSE" -G --data-urlencode "query=$QUERY" --data-urlencode "since=10m" --data-urlencode "limit=50" \
        "$LOKI_URL/loki/api/v1/query_range" 2>/dev/null; then
      [[ "$(jq -r '[.data.result[].values[]] | length' "$RESPONSE")" -ge 1 ]] && break
    fi
    sleep 2
  done
  expect '[.data.result[].values[]] | length >= 1' true "ödemenin satırı Loki'de (30 saniye içinde)"
  expect '[.data.result[].stream.service_name] | unique | join(" ")' payment-service "satır payment-service akışında"
  expect '[.data.result[].values[][1]] | any(contains("Simulated provider charged"))' true "satır sahte sağlayıcının ödeme olayı"
  # Etiket disiplini (ADR-0059): en çok beş etiket; trace_id, user_id, errorCode etiket değil.
  curl -sSf -o "$RESPONSE" "$LOKI_URL/loki/api/v1/labels" || fail "Loki etiketleri okunamadı"
  expect '.data | length <= 5' true "Loki'de en çok beş etiket ($(jq -r '.data | join(", ")' "$RESPONSE"))"
  expect '.data | index("trace_id") == null and index("user_id") == null and index("errorCode") == null' true "trace_id, user_id, errorCode etiket değil"
fi

if [[ -n "$PROMETHEUS_URL" ]]; then
  echo "Metrikler ($PROMETHEUS_URL)"
  # promq <PromQL> -> anlık sorgunun ilk değeri (yoksa boş). İtme aralığı 15 saniye; sayaçlar bir sonraki itmede görünür:
  # en çok 60 saniye beklenir.
  promq() { curl -sSf -G --data-urlencode "query=$1" "$PROMETHEUS_URL/api/v1/query" 2>/dev/null | jq -r '.data.result[0].value[1] // empty'; }
  services='count(count by (service_name) (target_info{service_namespace="reservation"}))'
  captured='sum(reservation_payments_total{service_name="payment-service", payment_result="captured"}) > 0'
  # Gateway'in vekil ettiği isteğin rotası RouterFunction kalıbıdır (platformun RouterFunctionRouteFilter'ı); yoksa seri {} kalır.
  gateway='sum(http_server_request_duration_seconds_count{service_name="api-gateway", http_route=~"/api/v.*"}) > 0'
  for _ in $(seq 1 30); do
    [[ "$(promq "$services")" == "$METRIC_SERVICES" ]] && [[ -n "$(promq "$captured")" ]] && [[ -n "$(promq "$gateway")" ]] && break
    sleep 2
  done
  [[ "$(promq "$services")" == "$METRIC_SERVICES" ]] \
    || fail "Prometheus $METRIC_SERVICES servisin kaynağını görmüyor: $(promq "$services") servis (target_info)"
  echo "  $METRIC_SERVICES servis de metrik gönderiyor (target_info)"
  [[ -n "$(promq "$captured")" ]] || fail "reservation_payments_total{payment_result=\"captured\"} Prometheus'ta yok ya da sıfır"
  echo "  ödeme sayacı Prometheus'ta"
  [[ -n "$(promq "$gateway")" ]] || fail "gateway'in http_server_request_duration_seconds_count serisi rotayla (http_route=/api/v...) yok"
  echo "  gateway'in istek histogramı rotayla Prometheus'ta"
  # Havuzun bekleme histogramı saniye kovalarında (ADR-0073, HistogramBucketAdvice): SDK'nın varsayılan kovaları (0, 5, 10 ...)
  # milisaniye içindir, bütün beklemeler ilk kovaya düşerdi. En küçük kova 0,5 ms.
  pool='count(db_client_connection_wait_time_seconds_bucket{service_name="booking-service", le="0.0005"}) > 0'
  for _ in $(seq 1 30); do [[ -n "$(promq "$pool")" ]] && break; sleep 2; done
  [[ -n "$(promq "$pool")" ]] || fail "db_client_connection_wait_time_seconds_bucket'ta le=\"0.0005\" kovası yok: havuz histogramı milisaniye kovalarında"
  echo "  havuzun bekleme histogramı saniye kovalarında"
  # Outbox (ADR-0075): yayıncıların (booking, payment, inventory olayları; saga-service komutları, ADR-0076; üyelik senaryosu
  # koştuysa membership-service, ADR-0104) hepsinin
  # kayıtları outbox'tan gönderildi, hiçbiri kenara konmadı (okunamayan yük, reddedilen şema).
  publishers="booking-service|inventory-service|payment-service|saga-service"
  [[ -z "${MEMBERSHIP_ID:-}" ]] || publishers="$publishers|membership-service"
  IFS='|' read -ra names <<< "$publishers"
  outbox="count(sum by (service_name) (reservation_outbox_events_total{outbox_outcome=\"sent\", service_name=~\"$publishers\"}) > 0)"
  for _ in $(seq 1 30); do [[ "$(promq "$outbox")" == "${#names[@]}" ]] && break; sleep 2; done
  [[ "$(promq "$outbox")" == "${#names[@]}" ]] \
    || fail "reservation_outbox_events_total{outbox_outcome=\"sent\"} ${#names[@]} yayıncının hepsinde yok ($publishers): $(promq "$outbox") servis"
  [[ -z "$(promq 'sum(reservation_outbox_events_total{outbox_outcome="failed"}) > 0')" ]] || fail "outbox'ta kenara konan olay var (outbox_outcome=failed)"
  echo "  olaylar ve komutlar outbox'tan gönderildi (${#names[@]} servis), kenara konan yok"
  # Saga (ADR-0076): reddedilen ödeme saga'yı PAYMENT_FAILED'da, ikinci ödeme CONFIRMED'da bitirdi. Hiçbiri iade
  # (failed) ile bitmedi.
  confirmed='sum(reservation_sagas_total{service_name="saga-service", saga_outcome="confirmed"}) > 0'
  declined='sum(reservation_sagas_total{service_name="saga-service", saga_outcome="payment_failed"}) > 0'
  for _ in $(seq 1 30); do [[ -n "$(promq "$confirmed")" && -n "$(promq "$declined")" ]] && break; sleep 2; done
  [[ -n "$(promq "$confirmed")" ]] || fail "reservation_sagas_total{saga_outcome=\"confirmed\"} Prometheus'ta yok ya da sıfır"
  [[ -n "$(promq "$declined")" ]] || fail "reservation_sagas_total{saga_outcome=\"payment_failed\"} Prometheus'ta yok ya da sıfır"
  [[ -z "$(promq 'sum(reservation_sagas_total{saga_outcome="failed"}) > 0')" ]] || fail "iadeyle biten saga var (saga_outcome=failed)"
  echo "  saga'lar: reddedilen ödeme payment_failed, ikincisi confirmed; iade yok"
  # İstek sınırı (ADR-0077): gateway'in istekleri Redis'te sayıldı; Redis'e ulaşılamadığı için geçen istek yok.
  counted='sum(reservation_rate_limit_decisions_total{service_name="api-gateway", rate_limit_outcome="allowed"}) > 0'
  [[ -n "$(promq "$counted")" ]] || fail "reservation_rate_limit_decisions_total{rate_limit_outcome=\"allowed\"} Prometheus'ta yok"
  [[ -z "$(promq 'sum(reservation_rate_limit_decisions_total{rate_limit_outcome="unavailable"}) > 0')" ]] \
    || fail "istek sınırının sayacı okunamadı (rate_limit_outcome=unavailable): gateway Redis'e ulaşamıyor"
  echo "  gateway'in istek sınırı Redis'te sayıyor"
  # Öznitelik disiplini (ADR-0062): kullanıcı ya da kayıt kimliği etiket olamaz. service_instance_id kaynak özniteliğidir
  # (target_info; örnek başına bir değer, pod sayısıyla sınırlı), kimlik değil.
  bad="$(curl -sSf "$PROMETHEUS_URL/api/v1/labels" 2>/dev/null | jq -r '[.data[] | select(. != "service_instance_id") | select(test("(^|[._])(id|uuid)$"; "i") or test("(user|customer|booking|payment|hold)_?id$"; "i"))] | join(", ")')"
  [[ -z "$bad" ]] || fail "Prometheus'ta kimlik etiketi var: $bad"
  echo "  kimlik etiketi yok"
  # Seri disiplini (#64, ADR-0062): istek başına değişen HTTP anahtarları etiket olamaz, booking'in HTTP sunucu serileri
  # yönlendirme × yöntem × durum mertebesinde kalır (rezervasyon kimliği yolda; süzgeç yolu düşürmeseydi her rezervasyon
  # yeni bir seri açardı). Gruplamada sözleşmenin sınırlı anahtarları var: seri sayısı grup sayısına eşitse başka etiket yok.
  # Yalnızca servislerin serileri (service_namespace="reservation"): LGTM'in kendi Collector'ı dışa aktarım sayaçlarına
  # hedefin sabit yolunu url_path olarak yazar (otelcol_exporter_sent_*), istek başına değil.
  bad=""
  for label in url_path url_full url_query user_agent_original network_peer_address client_port; do
    [[ -z "$(promq "count({service_namespace=\"reservation\", $label!=\"\"})")" ]] || bad="$bad $label"
  done
  [[ -z "$bad" ]] || fail "servislerin metriklerinde istek başına değişen etiket var:$bad"
  series='count(http_server_request_duration_seconds_count{service_name="booking-service"})'
  shape='count(count by (job, instance, http_route, http_request_method, http_response_status_code, error_type, server_address, server_port, url_scheme, network_protocol_name, network_protocol_version) (http_server_request_duration_seconds_count{service_name="booking-service"}))'
  all="$(promq "$series")"; grouped="$(promq "$shape")"
  [[ -n "$all" && "$all" == "$grouped" ]] \
    || fail "booking'in HTTP sunucu serileri yönlendirme × yöntem × durumdan fazla: $all seri, $grouped grup"
  echo "  booking'in HTTP sunucu serileri: $all (yönlendirme × yöntem × durum)"
  # Tazelik (ADR-0087): okuma modeline yazılan olayların gecikmesi ölçüldü, reporting grubunun geriliği görünüyor,
  # mutabakat bugünü uyuşan buldu (yukarıdaki elle karşılaştırma).
  delay='sum(reservation_reporting_ingest_delay_seconds_count{reporting_source="booking"}) > 0'
  lag='count(reservation_kafka_consumer_lag{messaging_consumer_group_name="reporting"})'
  for _ in $(seq 1 30); do [[ -n "$(promq "$delay")" && -n "$(promq "$lag")" ]] && break; sleep 2; done
  [[ -n "$(promq "$delay")" ]] \
    || fail "reservation_reporting_ingest_delay_seconds_count{reporting_source=\"booking\"} Prometheus'ta yok"
  [[ -n "$(promq "$lag")" ]] \
    || fail "reservation_kafka_consumer_lag{messaging_consumer_group_name=\"reporting\"} Prometheus'ta yok"
  # Gösterge son karşılaştırmanın sonucu; yukarıdaki döngünün ilk denemeleri (yoldaki olay) 1 yazmış olabilir ve
  # metrik 15 s'de bir gider: son, uyuşan karşılaştırmanın sıfırı gelene kadar beklenir.
  mismatches='max(reservation_reporting_reconciliation_mismatches)'
  for _ in $(seq 1 20); do [[ "$(promq "$mismatches")" == 0 ]] && break; sleep 2; done
  [[ "$(promq "$mismatches")" == 0 ]] \
    || fail "reservation_reporting_reconciliation_mismatches sıfır değil: $(promq "$mismatches")"
  echo "  okuma modelinin gecikmesi ve geriliği ölçülüyor, mutabakatta uyuşmazlık yok"
  # ClickHouse'un sunucusu (ADR-0090): Collector 9363'ü kazıyor, yalnızca süzülen seriler geliyor (uçta ~3700).
  scraped='up{job="clickhouse"} == 1'
  selects='sum(ClickHouseProfileEvents_SelectQuery_total) > 0'
  for _ in $(seq 1 30); do [[ -n "$(promq "$scraped")" && -n "$(promq "$selects")" ]] && break; sleep 2; done
  [[ -n "$(promq "$scraped")" ]] || fail "Collector ClickHouse'un metrik ucunu kazımıyor (up{job=\"clickhouse\"})"
  [[ -n "$(promq "$selects")" ]] || fail "ClickHouseProfileEvents_SelectQuery_total Prometheus'ta yok"
  clickhouse_series="$(promq 'count({job="clickhouse"})')"
  (( clickhouse_series < 100 )) || fail "ClickHouse'tan $clickhouse_series seri geldi; Collector'ın süzgeci (metric_relabel_configs) çalışmıyor"
  echo "  ClickHouse'un sunucu metrikleri: $clickhouse_series seri (süzülmüş)"
  # Servis haritası (ADR-0063): Tempo'nun metrics-generator'ı ödemenin izinden gateway -> booking kenarını üretti mi. Üretim
  # izin Tempo'ya varmasından sonra, seri Prometheus'a remote write ile: en çok 60 saniye beklenir.
  edge='sum(traces_service_graph_request_total{client="api-gateway", server="booking-service"}) > 0'
  for _ in $(seq 1 30); do [[ -n "$(promq "$edge")" ]] && break; sleep 2; done
  [[ -n "$(promq "$edge")" ]] || fail "servis grafiğinde api-gateway -> booking-service kenarı yok (traces_service_graph_request_total)"
  echo "  servis haritasında gateway -> booking kenarı"
fi

# Profiller (ADR-0063): Pyroscope Java SDK'sı ödeme servisinin profilini itti mi (yükleme aralığı 15 saniye). PYROSCOPE_URL boşsa atlanır.
# Pyroscope'un okuma API'si zaman aralığı ister ("missing time range"): Connect uç noktasına son bir saat, milisaniye.
if [[ -n "$PYROSCOPE_URL" ]]; then
  echo "Profiller ($PYROSCOPE_URL)"
  profiled() {
    local now; now=$(date +%s)
    curl -sSf -X POST -H 'Content-Type: application/json' \
      -d "{\"name\":\"service_name\",\"start\":$(( (now - 3600) * 1000 )),\"end\":$(( now * 1000 ))}" \
      "$PYROSCOPE_URL/querier.v1.QuerierService/LabelValues" 2>/dev/null | jq -e --arg s "$1" '.names | index($s)' > /dev/null
  }
  for _ in $(seq 1 30); do profiled payment-service && break; sleep 2; done
  profiled payment-service || fail "Pyroscope'ta payment-service profili yok ($PYROSCOPE_URL/querier.v1.QuerierService/LabelValues)"
  echo "  payment-service profili Pyroscope'ta"
fi

# ADMIN panoları (ADR-0090): pano Grafana'da, panellerin sorguları ClickHouse'un okuma modelinde çalışıyor. Yalnızca 200
# yetmez: grafana_ro satır politikasında anılmazsa sorgu hatasız boş döner (kır ve gör); akışın rezervasyonu aranır.
# Eklenti kurulmadıysa veri kaynağı 404, parola yanlışsa AUTHENTICATION_FAILED.
if [[ -n "$GRAFANA_URL" ]]; then
  echo "ADMIN panoları ($GRAFANA_URL)"
  code="$(curl -sS -o "$RESPONSE" -D "$HEADERS" -w '%{http_code}' -u "$GRAFANA_AUTH" "$GRAFANA_URL/api/dashboards/uid/reservation-yonetim")"
  [[ "$code" == 200 ]] || fail "yönetim panosu Grafana'da yok: $code (beklenen 200)"
  cp "$RESPONSE" "$RESPONSE.dashboard"
  # grafana_ro'nun sorgusu Grafana'nın sorgu API'sinden (panelin yaptığı istek): ilk çerçevenin değerleri $RESPONSE'ta.
  grafana_query() {
    local code
    code="$(curl -sS -o "$RESPONSE" -D "$HEADERS" -w '%{http_code}' -u "$GRAFANA_AUTH" -X POST -H 'Content-Type: application/json' \
      -d "$(jq -n --argjson target "$1" '{queries: [$target + {intervalMs: 60000, maxDataPoints: 100}], from: "now-1d", to: "now"}')" \
      "$GRAFANA_URL/api/ds/query")"
    [[ "$code" == 200 && -z "$(jq -r '.results.A.error // empty' "$RESPONSE")" ]]
  }
  panels=0
  while IFS= read -r panel; do
    title="$(jq -r '.title' <<< "$panel")"
    grafana_query "$(jq -c '.target' <<< "$panel")" || fail "yönetim panosunun \"$title\" paneli ClickHouse'ta çalışmadı"
    panels=$((panels + 1))
  done < <(jq -c '.dashboard.panels[] | select(.datasource.uid == "clickhouse") | {title, target: .targets[0]}' "$RESPONSE.dashboard")
  rm -f "$RESPONSE.dashboard"
  (( panels > 0 )) || fail "yönetim panosunda ClickHouse paneli yok"
  echo "  yönetim panosu açılıyor, $panels ClickHouse paneli hatasız"
  booking="$(jq -nc --arg id "$BOOKING_ID" '{refId: "A", datasource: {type: "grafana-clickhouse-datasource", uid: "clickhouse"},
    editorType: "sql", queryType: "table", format: 1,
    rawSql: "SELECT count() FROM booking_current FINAL WHERE booking_id = toUUID(\u0027\($id)\u0027) AND status = \u0027CONFIRMED\u0027"}')"
  grafana_query "$booking" || fail "rezervasyonun sorgusu Grafana'nın ClickHouse veri kaynağında çalışmadı"
  [[ "$(jq -r '.results.A.frames[0].data.values[0][0]' "$RESPONSE")" == 1 ]] \
    || fail "rezervasyon $BOOKING_ID Grafana'nın ClickHouse veri kaynağında onaylı görünmüyor (grafana_ro)"
  echo "  rezervasyon grafana_ro ile okuma modelinde: onaylı (bütün sağlayıcılar, ADMIN)"
fi

echo "Smoke test geçti."
