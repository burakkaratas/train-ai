# step-12: Gateway: hız sınırı, devre kesici, rota süreleri ve proxy arkasındaki adres

**Konu:** api-gateway şimdiye kadar yalnızca yönlendiriyor ve token'ı doğruluyordu. Bu adımda her API isteği çağıran
başına sayılıyor (aşan 429 alır), servisin devresinden geçiyor (servis düşünce istek beklemeden 503 alır), süreler
önündeki Envoy'da rota başına ayarlanıyor ve servisler gateway'in arkasında istemcinin gördüğü adresi biliyor.
**ADR:** [ADR-0077](../adr/0077-gateway-hiz-siniri-devre-kesici-sureler.md). **Issue:** #14. **Önceki:**
[step-11](step-11.md) (orkestrasyon saga). **Sonraki:** step-13.

## Bu adımda ne yaptık?

Önce tarama. Önceki adımlar bu adıma şunları bırakmıştı:

* Gateway'in Redis'i (ADR-0029) ve hız sınırı (ADR-0069'un "eşzamanlılık sınırı").
* Proxy'nin devre kesicisi (ADR-0069: "gateway'in proxy'si sarılmaz, step-12").
* `Location`'ın iç adresi (ADR-0013 "Bilinen sorun", ADR-0074).
* Gateway'de grup düzeyindeki `read-timeout`'un etkisizliği (ADR-0041).
* `excess_rate_limit_exceeded` güvenlik olayı (ADR-0060).
* WebMVC ile WebFlux karşılaştırması (`libs.versions.toml`).

Önceden hazır olanlar: platformun Redis şablonu (ACL kullanıcısı, önek, devre; ADR-0029, ADR-0070), devre kesicinin
ayarları ve metrikleri (ADR-0069), hata modeli ve `Retry-After` (ADR-0016), proxy'nin hata çevirisi
(`TranslatingProxyExchange`, ADR-0053) ve Envoy'un HTTPRoute şablonu (step-06.12).

Yeni:

* **Spring Cloud 2026.0.1** (Gateway 5.1.1; CVE-2026-59461 düzeltildi). Yükseltme Boot'u 4.2.1'e çekti, bütün kilit
  dosyaları yeniden yazıldı (`./gradlew lockAll --write-locks`).
* **Hız sınırı** (`platform.ratelimit`): `RateLimiter`, Redis 8.8'in `INCREX`'iyle sabit pencere. Gateway'in rota
  filtresi `RateLimit=api`. Aşan 429 `PLT-BUS-0006` + `Retry-After`; Redis yoksa istek geçer.
* **429** platformun hata modelinde: `BusinessException.tooManyRequests`, `Reason.TOO_MANY_REQUESTS`; `Retry-After`
  artık `ReservationException`'ın alanı (503 ve 429 aynı yoldan).
* **Devre kesici** rota filtresi `CircuitBreaker=<servis>`: platformun yeni `ReservationCircuit` sarmalayıcısı, ayarlar
  servisler arası çağrılarınkiyle aynı; 5xx ve ulaşılamama hata sayılır.
* **Rota süreleri** Envoy'un HTTPRoute'unda (`route.timeout`, `route.timeouts`): belge rotası 5 s, geri kalan 12 s.
  `check-charts.sh` Envoy'un varsayılan süresinin gateway'in 10 saniyesinden uzun olduğunu denetler.
* **`X-Forwarded-*`:** gateway `trusted-proxies` ile yalnızca iç ağdan gelen başlıkları taşır, servisler
  `server.request.header.forwarded.strategy=web-server` ile yalnızca iç ağdan güvenir.
* **Grup süresi:** platformun `GroupRequestFactoryConfigurer`'ı Spring Cloud Gateway'in ezdiği grup fabrikasını
  yeniden kurar; `AbstractServiceCallIT` grup değerini (1 s) sınar.
* Gateway'in Redis kullanıcısı (`~gateway:*`): `infra/redis/start.sh`, compose, kind'ın sırları.

```text
istemci ──► Envoy (HTTPRoute: /v3/api-docs 5 s, geri kalan 12 s; X-Forwarded-Proto, X-Forwarded-For)
              │
              ▼
           api-gateway ── JWT ── RateLimit=api ──► Redis: INCREX gateway:rate:api:user:<sub>:<pencere>
              │                     │ dolu: 429 PLT-BUS-0006, Retry-After
              │                     ▼
              │               CircuitBreaker=<servis> ── açık: 503 PLT-API-0004, Retry-After
              │                     ▼
              └──────────────► proxy (okuma 10 s; X-Forwarded-* yazılır) ──► servis (RemoteIpValve)
```

## Öğrenilecekler

### Sabit pencere ve tek komut

Sınırın üç yaygın biçimi var: sabit pencere (dakikanın sayacı), kayan pencere (son 60 saniye) ve token kovası (sabit
hızla dolan kova). Sabit pencere en basiti: anahtar pencerenin numarasını taşır, süresi pencerenin bitişi. Bedeli
sınırdaki patlama: pencerenin son saniyesinde ve sonrakinin ilk saniyesinde sınırın iki katı geçebilir.

Sayacın klasik yazımı `INCR` + `EXPIRE` + karşılaştırma, üçü atomik olsun diye Lua'da. Redis 8.8'in `INCREX`'i üçünü
tek komutta yapar:

```text
INCREX gateway:rate:api:user:42:29412345 BYINT 1 UBOUND 600 PXAT 1764691260000 ENX
```

`UBOUND` aşılacaksa artırmaz ve `[değer, 0]` döner; `ENX` süreyi yalnızca ilk artışta koyar. Spring Data Redis bilinmeyen
komutun dizi yanıtını okuyamadığı için komut yine bir Lua betiğinin içinden çağrılıyor, ama betikte karar yok.

### Fail-open ve fail-closed

Sınır bir koruma. Redis düştüğünde iki seçenek var: istekleri geçirmek (kesinti boyunca sınır yok) ya da reddetmek
(Redis'in kesintisi bütün API'nin kesintisi). Burada geçiriliyor. Kesinti metrikte
(`reservation_rate_limit_decisions_total{rate_limit_outcome="unavailable"}`) ve Redis'in devresinin logunda görünür. Devre
açılınca istekler Redis'in komut süresini de beklemez.

### Devre kesici nerede?

Servisler arası çağrının devresi çağıranın istemcisinde (ADR-0069). Gateway'in proxy'si de bir istemci: aynı devre,
rota filtresi olarak. Spring Cloud CircuitBreaker'ın hazır filtresi çağrıyı ayrı bir thread'de ve 1 saniyelik bir
süreyle koşturuyor; MDC ve iz bağlamı kaybolur. Platformun devresi aynı thread'de kalır.

Hangi yanıt hata sayılır? Ulaşılamama ve 5xx evet; 4xx hayır, çünkü istemcinin hatası servisin sağlığını göstermez.
Proxy'de yeniden deneme yok: kullanıcının yazma isteğini gateway'de tekrarlamak, onu iki kez işlemek olabilir.

### `X-Forwarded-*` ve güven

Servis bir istemcinin değil, gateway'in bağlantısını görür. `Location`'ı doğru üretmek için istemcinin şemasını,
host'unu ve portunu başlıklardan okur. Bu başlıkları herkes yazabilir: dışarıdan gelen `X-Forwarded-Host: evil.example`
servisin ürettiği bağlantıları değiştirir. Kural: başlığa yalnızca bilinen proxy'den (iç ağ) gelince güven. Gateway'de
`trusted-proxies`, serviste Tomcat'in `RemoteIpValve`'i (`internalProxies`).

Gateway'in kendi `RemoteIpValve`'i isteği yapan adresi `X-Forwarded-For`'daki istemciyle değiştirir. İstemci dış
ağdaysa bu adres güvenilmez, gateway gelen başlıkları siler ve yeniden yazar. İstemci de iç ağdaysa (kind'da Docker
köprüsü, cluster içinden bir çağıran) başlıklar kalır. Spring Cloud Gateway'in varsayılanı onlara ekler: servis
`X-Forwarded-Proto: https,https` görürdü. Bu yüzden proto, host ve port eklenmez, yazılır (`*-append: false`).

### WebMVC ile WebFlux

WebFlux sürümünde rota başına süre ve Redis'li hız sınırı hazır. Ama platformun bütün parçaları (hata işleyici,
güvenlik zinciri, erişim logu, MDC) Servlet için; gateway'i WebFlux'a taşımak her birinin reaktif ikizini yazmak demek.
Sanal thread'lerle bloklayan proxy'nin thread maliyeti yok. Karşılaştırma tablosu ADR-0077'de.

## Kendin dene

```bash
# 1. Birim testleri (sırayla, platform-starter önce)
(cd platform-starter && ./gradlew test)
(cd api-gateway && ./gradlew test)

# 2. Hız sınırı, devre ve başlıklar (Docker: Redis, Keycloak)
(cd platform-starter && ./gradlew integrationTest --tests '*RateLimiterIT' --tests '*ProblemDetailIT')
(cd api-gateway && ./gradlew integrationTest --tests '*RateLimit*' --tests '*ProxyCircuitBreakerIT' \
  --tests '*ProxyHeadersIT' --tests '*ServiceCallIT')

# 3. Elle: compose ile (sınırı düşürerek)
RESERVATION_RATELIMIT_POLICIES_API_LIMIT=5 docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
TOKEN=...   # step-01.14
for i in $(seq 7); do
  curl -s -o /dev/null -w '%{http_code} %header{retry-after}\n' -H "Authorization: Bearer $TOKEN" \
    http://localhost:8080/api/v1/events
done
#   200 ×5, sonra 429 ve Retry-After (pencerenin bitişine kalan saniye)
docker compose -f infra/compose.yaml exec redis redis-cli --user admin --pass admin --scan --pattern 'gateway:rate:*'

# 4. Var olan bir kind cluster'ında gateway'in Redis kullanıcısı: Redis'in başlatma betiği ve sırlar yenilenir
(cd infra/terraform/kind && terraform apply -var secrets_revision=3)   # redis-secrets ve api-gateway-secrets
kubectl -n reservation rollout restart deploy/redis deploy/api-gateway

# 5. Metrikler (Grafana, Prometheus)
#   reservation_rate_limit_decisions_total{rate_limit_policy, rate_limit_outcome}
#   reservation_client_circuit_breaker_transitions_total{service, state}
```

## Kır ve gör

1. **`@Shortcut` kalkarsa.** `GatewayFilterFunctions.rateLimit`'in `@Shortcut`'ı silindi. `RateLimitIT`'in üç testi
   düştü: uygulama açılmadı, "Unable to find operation interface HandlerFilterFunction for rateLimit". YAML'daki
   `RateLimit=api` kısayolu argümanı metodun parametresine bu işaretle bağlıyor. Hata derlemede değil, açılışta.
2. **Grup fabrikası yeniden kurulmazsa.** `GroupRequestFactoryConfigurer` hiçbir şey yapmadı. Gateway'in
   `ServiceCallIT`'inde iki test düştü: yavaş servis ve takılan gövde 6,37 s'de döndü (sınır 4 s). Spring Cloud
   Gateway grubun fabrikasını kendi ayarıyla ezince grubun 1 saniyelik `read-timeout`'u kayboluyor, her deneme
   platformun genel 2 saniyesini bekliyor (üç deneme).
3. **`trusted-proxies` kalkarsa.** Anahtar `ignored-proxies` oldu (bağlanmayan bir ad). `ProxyHeadersIT`'in dört
   testi düştü: servis hiçbir `X-Forwarded-*` görmedi, proxy'siz istekte bile. CVE-2025-41235'ten beri ayar yokken
   gateway bu başlıkların hepsini siler. Servis `Location`'ı gateway'in iç adresinden kurardı.
4. **Proto eklenirse.** `proto-append: false` `true` oldu. İlk koşuda hiçbir test düşmedi: testlerin hepsinde
   istemci dış ağdaydı, gateway gelen başlığı zaten siliyordu. Yeni test `aClientInsideTheNetworkGetsSingleValues`
   istemciyi iç ağa koyuyor (`X-Forwarded-For: 172.18.0.1`). Deney yeniden koşunca düştü: servis
   `X-Forwarded-Proto: https,https` gördü. kind'da curl'ün isteği Docker köprüsünden gelir, bu durum orada gerçek.
5. **`UBOUND` kalkarsa.** `INCREX`'in üst sınırı kalktı. Platform `RateLimiterIT`'inde altı test düştü: sınırın
   ötesindeki istek `Allowed[remaining=-1]` oldu, 100 eşzamanlı istekte 20 yerine 100 geçti, reddedilen istekler de
   sayıldı (sayaç 3 yerine 5). Sınır komutun kendisinde; betikte `if` olsaydı aynı şey yarışla da olurdu.
6. **Servis başlıklara güvenmezse.** Platformun `forwarded.strategy`'si `web-server` yerine `none` oldu. booking'in
   `ForwardedHeadersIT`'i düştü: `Location` `https://shop.example/...` yerine `http://localhost:<port>/...`, istemci
   adresi `203.0.113.7` yerine `127.0.0.1`. Başlıksız istek testi geçti.
7. **5xx devreye sayılmazsa.** `ProxyCircuitBreakers`'ın sunucu hatası koşulu hep `false` döndü. `ProxyCircuitBreakerIT`
   iki testte düştü: 500'ler devreyi açmadı (503 yerine 500), servis dönünce kapanma testi de açık devreyi göremedi.
   Ulaşılamayan servisin testi geçti: o koşul ayrı.
8. **Güvenlik satırı her redde yazılırsa.** İlk red koşulu `if (true)` oldu. `RateLimitIT`'in ilk testi düştü: iki
   reddi iki `excess_rate_limit_exceeded` satırı izledi (beklenen bir). Saldırı anında her istek bir WARN satırı
   olurdu; log hattı isteği taşıyamadığında asıl sinyal boğulur.
