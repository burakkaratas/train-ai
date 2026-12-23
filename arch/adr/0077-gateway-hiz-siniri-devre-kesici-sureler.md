---
status: "proposed"
date: 2026-12-23
decision-makers: [proje ekibi]
---

# Gateway: Redis `INCREX` ile çağıran başına hız sınırı (fail-open), servis başına devre kesici, rota süreleri Envoy'da, `X-Forwarded-*` yalnızca güvenilir proxy'den; WebMVC kalır

## Bağlam ve Problem

api-gateway step-01.10'dan beri iki rotayı (inventory, booking) ve servislerin OpenAPI belgelerini yönlendiriyor, token'ı
doğruluyor (ADR-0013), proxy'nin okuma süresi 10 saniye (ADR-0049). Önceki adımlar bu adıma şunları bıraktı:

* **Hız sınırı yok** (ADR-0029: gateway'in Redis'i step-12'de; ADR-0069: servis başına eşzamanlılık "hız sınırıyla
  birlikte"). Tek bir istemci ya da yanlış yapılandırılmış bir betik bütün servisleri meşgul edebilir.
* **Devre kesici proxy'de yok** (ADR-0069): servisler arası çağrıların devresi var, gateway'in proxy'sinin yok. Ayakta
  olmayan servise giden her istek bağlantı süresini bekler.
* **Rota başına süre yok** (ADR-0049, ADR-0041): proxy'nin tek bir okuma süresi var; belge rotası ile API aynı süreyi
  bekler.
* **`Location` iç adresi gösteriyor** (ADR-0013 "Bilinen sorun", ADR-0074): servis adresi kendi gördüğü `Host`'tan
  üretir, gateway `X-Forwarded-*` göndermiyor. Bu başlıklara herkesten güvenmek açık (CVE-2025-41235).
* **Gateway'de grup düzeyindeki `read-timeout` etkisiz** (ADR-0041 sorun tablosu): Spring Cloud Gateway'in
  `gatewayRestClientCustomizer`'ı grup ayarını eziyor; test bu yüzden genel değere dayanıyordu.
* **WebMVC mi, WebFlux mu?** (`libs.versions.toml`: "karşılaştırma step-12'de ADR ile").

Issue #14'ün kabul kriteri: hız sınırı testleri (429, `Retry-After`) ve gateway'de grup süresi testi.

## Karar Etkenleri

* Platformun sözleşmeleri gateway'de de geçerli: hata problem+json ve katalog kodu (ADR-0016), 503'te `Retry-After`
  (ADR-0069), Redis'e servis başına ACL kullanıcısı ve önek (ADR-0029), Redis'in devresi (ADR-0070), OpenTelemetry
  metrikleri (ADR-0062), log standardı (ADR-0060).
* İstek gateway'de aynı thread'de kalmalı: MDC, OpenTelemetry bağlamı, `user.id` (ADR-0018, ADR-0061).
* Kopyalar sınırı paylaşmalı: gateway iki ya da daha çok podla çalışır.
* Sınır bir koruma, kesinti sebebi olmamalı: Redis'in yokluğu API'yi durdurmamalı.
* Yeni bileşen kind, compose ve AWS'de işletme yükü (step-10: diskte yer dar).
* Spring Cloud 2026.0.0'ın gateway'inde güvenlik açığı var (CVE-2026-59461, Gateway 5.1.1'de düzeltildi); 2026.0.1
  yükseltmesi Boot'u 4.2.1'e çekiyor, bütün kilit dosyaları yeniden yazılır.

## Değerlendirilen Seçenekler

Hız sınırı:

* Gateway'de kendi filtremiz, platformun Redis şablonuyla, `INCREX` (Redis 8.8) ile sabit pencere (seçilen)
* Spring Cloud Gateway'in Bucket4j filtresi (WebMVC'nin hazır sınırlayıcısı)
* Envoy Gateway'in global hız sınırı (`BackendTrafficPolicy`, ayrı ratelimit servisi)
* Lua ile kayan pencere ya da token kovası (WebFlux'un `RedisRateLimiter`'ının yaptığı)

Redis yoksa:

* Geçir, sayma (fail-open) (seçilen)
* Reddet (fail-closed), 503
* Bellekte, pod başına yedek sayaç

Devre kesici:

* Platformun Resilience4j devresi, gateway filtresi olarak (seçilen)
* Spring Cloud CircuitBreaker (`spring-cloud-starter-circuitbreaker-resilience4j`) ve gateway'in `CircuitBreaker` filtresi
* Envoy'un devre kesicisi ve aykırı değer ayıklaması (outlier detection)

Rota başına süre:

* Envoy HTTPRoute `timeouts.request` (seçilen)
* Gateway'de rota başına istemci (her rota için ayrı `ProxyExchange`)
* Tek süre kalsın

## Karar

### Hız sınırı

`platform-starter`'da `ratelimit` paketi: `RateLimiter.acquire(policy, caller)` bir karar döner (`Allowed(remaining)`,
`Limited(retryAfter)`, `Unavailable`). Gateway'in rota filtresi `RateLimit=api` reddi
`BusinessException.tooManyRequests` ile atar; platformun işleyicisi **429 `PLT-BUS-0006`**, problem+json ve
`Retry-After` (saniye, yukarı yuvarlanır, en az 1) yazar. 429 yeni bir `Reason` (`TOO_MANY_REQUESTS`);
`Retry-After` artık `ReservationException`'ın alanı, 503 (`ApiCallException`) ve 429 aynı yoldan yazar.

* **Sayaç:** anahtar pencereye bağlı: `gateway:rate:<sınır>:<çağıran>:<pencere no>`, pencere no `şimdi / pencere`. Tek
  komut:
  `INCREX key BYINT 1 UBOUND <sınır> PXAT <pencerenin bitişi> ENX`. Komut sayacı artırır, sınırı aşacaksa artırmaz ve
  `[değer, 0]` döner; süreyi yalnızca ilk artışta koyar. Okuma, karar ve yazma tek atomik komut: kopyalar aynı sayacı
  paylaşır, yarış yok (100 eşzamanlı istekte tam 20 geçti). Reddedilen istek sayılmaz.
* **Lua içinden:** Spring Data Redis bilinmeyen bir komutun dizi yanıtını okuyamıyor (`LettuceConnection.execute`
  bayt dizisi bekliyor); betiğin sonucunu okuyor. Betik platformun şablonundan geçer: ACL kullanıcısı (`~gateway:*`) ve
  Redis'in devresi (ADR-0070) aynı.
* **Çağıran:** token'ın `sub`'ı (`user:`), yoksa `azp`'si (`client:`), token yoksa istemcinin adresi (`ip:`). Sınır
  çağıran başına, rota başına değil: aynı kullanıcının iki servise giden istekleri aynı sayaçta. Adres tek başına
  yetmezdi: kind'da Envoy'un servisi `externalTrafficPolicy: Cluster`, istemcinin adresi düğümde kaybolur (SNAT).
* **Ayar:** `reservation.rate-limit.policies.<ad>.limit` (varsayılan 600) ve `window` (1 dk, en az 1 s). Gateway'de
  `api`: dakikada 600; kind (`values-test.yaml`) 6000, yük testi tek kullanıcıyla geçer. Belge rotaları sınırsız.
* **Redis yoksa istek geçer:** karar `Unavailable`, log WARN (Redis'in devresi açıksa DEBUG: devre kendi açılışını
  loglar). Kesintide ilk istek komut süresini bekler, devre açılınca beklemez (6. istek hızlı, `RateLimiterIT`).
* **Gözlem:** `reservation.rate_limit.decisions{rate_limit.policy, rate_limit.outcome=allowed|limited|unavailable}`. Güvenlik olayı
  (ADR-0060'ın ertelediği) `excess_rate_limit_exceeded`, WARN, `tags: ["security"]`: çağıran başına pencerede **bir
  satır**. Aynı betik pencerenin süresiyle ikinci bir anahtar koyar (`SET ... NX PXAT`); sınırı zorlayan istemci
  saniyede binlerce satır üretmez. Satırda sınırın adı ve değeri, `user.id` MDC'den; token'sız istemcinin adresi
  yazılmaz.

Sıra: rota filtrelerinde önce sınır, sonra devre (`RateLimit=api, CircuitBreaker=<servis>`): sınırı aşan istek
servisin devresine sayılmaz.

### Devre kesici

`ReservationCircuitBreakers.circuit(...)` platformun yeni sarmalayıcısını (`ReservationCircuit`) döner: Resilience4j
`implementation` bağımlılığı, servisler onun türlerini görmez. Gateway'in filtresi `CircuitBreaker=<servis>` servis
başına bir devre kullanır, ayarlar servisler arası çağrılarınkiyle aynı (`reservation.service-client.resilience`,
ADR-0069). Devre aynı thread'de çalışır.

* **Hata sayılan:** ulaşılamama (`PLT-API-0001`, `TranslatingProxyExchange`) ve servisin 5xx'i (Resilience4j
  `recordResult`). 4xx sayılmaz: istemcinin hatası servisin sağlığını göstermez.
* **Açık devre:** 503 `PLT-API-0004`, `Retry-After` devrenin açık kalma süresi; istek servise gitmez.
* **Yeniden deneme yok:** kullanıcı isteğini gateway'de yeniden denemek yazma isteklerini tekrarlar; istemci
  `Retry-After`'a göre dener (ADR-0069).
* Metrikler ve loglar servisler arası devrelerinkiyle aynı: `reservation.client.circuit_breaker.transitions{service,state}`,
  `...rejected{service}`.

### Rota süreleri Envoy'da

Spring Cloud Gateway'in WebMVC sürümünde rota başına süre yok (issue #3854, #3378): proxy'nin tek bir istemcisi var.
Süre önündeki Envoy'un HTTPRoute'unda: `reservation-lib`'in şablonu `route.timeouts` listesinden yol başına kural
(`PathPrefix` + `timeouts.request`), sonra varsayılan kural (`route.timeout`) üretir. Gateway'de belge rotası 5 s,
geri kalan 12 s. Varsayılan süre gateway'in okuma süresinden (10 s) uzun olmalı: yoksa yavaş serviste istemci
gateway'in problem+json 504'ü yerine Envoy'un düz metin 504'ünü görür. `infra/k8s/check-charts.sh` bunu her ortamın
render edilmiş manifestinde denetler.

### Grup süresi

Boot'un `PropertiesRestClientHttpServiceGroupConfigurer`'ı grubun istek fabrikasını kurar, Spring Cloud Gateway'in
`gatewayRestClientCustomizer`'ı (issue #3626) sonradan bütün `RestClient.Builder`'lara genel fabrikayı koyar. Platformun
`GroupRequestFactoryConfigurer`'ı (sıra 1, customizer'lardan sonra) grubun fabrikasını grubun kendi ayarıyla yeniden
kurar. `AbstractServiceCallIT` artık grup süresini (1 s) sınar: gateway dahil her serviste geçer.

### `X-Forwarded-*`

* **Servisler:** platform `server.request.header.forwarded.strategy=web-server` verir (Boot 4.2'nin adı;
  `server.forward-headers-strategy` eskidi). Tomcat'in `RemoteIpValve`'i başlıklara yalnızca iç ağdan (10/8, 172.16/12,
  192.168/16, 127/8, ::1) gelen istekte güvenir; adres, şema ve host servlet isteğine yazılır, `Location` ve
  `ServletUriComponentsBuilder` istemcinin gördüğü adresi üretir.
* **Gateway:** Spring Cloud Gateway'in `trusted-proxies`'i aynı iç ağlar. Ayar yokken gateway gelen `X-Forwarded-*`'ı
  atar (CVE-2025-41235'in düzeltmesi). İstemci dış ağdaysa RemoteIpValve'dan sonra isteği yapan adres güvenilmez,
  gateway gelen başlıkları siler ve bu isteğin adresinden yeniden yazar. İstemci iç ağdaysa (kind'da Docker köprüsü)
  başlıklar kalır; proto, host ve port bu yüzden eklenmez, yazılır (`append: false`), yoksa servis `https,https`
  görürdü. RFC 7239 `Forwarded` başlığı kapalı: iki başlık takımı çelişebilirdi.
* Envoy `X-Forwarded-Proto`'yu ve `X-Forwarded-For`'u yazar (`use_remote_address`), `X-Forwarded-Host`'u ve
  `X-Forwarded-Port`'u yazmaz; host istemcinin `Host`'u olarak gelir. Proto varken port yoksa Tomcat ve Spring
  şemanın varsayılan portunu sayar, `Host`'taki port düşer (`ProxyHeadersIT`). Standart portta (https 443) doğru;
  kind'da istemci `localhost:8080`'e gelir, `Location` `http://localhost/...` olurdu. kind'ın Envoy'u portu kendisi
  yazar (`reservation-kind-gateway`'de `ClientTrafficPolicy`, `earlyRequestHeaders.set X-Forwarded-Port: 8080`;
  istemcinin değeri ezilir). AWS'de ALB `X-Forwarded-Port`'u kendisi yazar.

### WebMVC kalır

| | WebMVC (seçilen) | WebFlux |
| --- | --- | --- |
| Platform | aynı starter: hata işleyici, güvenlik zinciri, erişim logu, MDC, `ScopedValue`, metrikler | her filtre ve işleyicinin reaktif ikizi gerekir |
| Thread | istek başına sanal thread (ADR-0065), bağlam thread'de | Reactor; MDC ve OpenTelemetry bağlamı Context Propagation ile taşınır |
| Test | `RestTestClient`, servislerle aynı yardımcılar | `WebTestClient`, ayrı yardımcılar |
| Hazır özellikler | Bucket4j sınırlayıcısı, rota başına süre yok, devre Spring Cloud CircuitBreaker'la | `RedisRateLimiter`, rota başına süre (`metadata.response-timeout`), olgun filtre takımı |
| Eksiklerin karşılığı | sınır, devre ve grup süresi platformda ve gateway'de (yaklaşık 580 satır, yorumlarla), süre Envoy'da | - |

WebFlux'un hazır özellikleri gateway'in eksiklerini kapatıyor, ama gateway'in platformla paylaştığı her şeyi ikiye
bölüyor. Sanal thread'lerle bloklayan proxy'nin thread maliyeti yok: bekleyen istek bir platform thread'i tutmaz.

### Sonuçlar

* İyi, çünkü sınır ve devre platformun sözleşmeleriyle çalışıyor: problem+json, katalog kodu, `Retry-After`, ACL'li
  Redis, devre, metrik ve log adları servislerle aynı.
* İyi, çünkü sınırın kararı tek atomik Redis komutu: kopyalar paylaşır, eşzamanlı istekte sınır aşılmaz, gecikmeye bir
  Redis gidiş dönüşü eklenir.
* İyi, çünkü `Location` ve istemci adresi artık doğru, başlıklara yalnızca iç ağdan güveniliyor.
* İyi, çünkü grup süresi gateway'de de geçiyor; servislerin testleri grup değerine dayanıyor.
* Kötü, çünkü sabit pencere sınırdaki patlamaya izin verir: pencerenin sonunda ve sonrakinin başında sınırın iki katı
  istek geçebilir. Dakikalık sınır için kabul edilebilir; daha sıkı sınır gerekirse token kovası.
* Kötü, çünkü Redis kapalıyken sınır yok: kesinti boyunca istemci sınırsızdır. Kesinti metrikte (`rate_limit.outcome=unavailable`)
  ve Redis'in devresinin logunda görünür.
* Kötü, çünkü `INCREX` Redis 8.8 ister: AWS'de ElastiCache/MemoryDB'nin Redis sürümü bunu sunmuyorsa (Valkey'de komut
  yok) aynı karar Lua'da `INCR` + `PEXPIREAT` + sınır denetimiyle yazılır.
* Kötü, çünkü rota süresi iki yerde: rota Spring Cloud Gateway'in YAML'ında, süresi Helm değerlerinde. Denetim betiği
  ikisinin tutarlılığını yalnızca varsayılan kural için sınar.
* Kötü, çünkü Spring Cloud 2026.0.1 Boot'u 4.2.1'e çekti: bütün kilit dosyaları yeniden yazıldı, sürüm yükseltmesi
  adımın içinde.

### Doğrulama

* Birim: platform `RateLimitPolicyTest` 2, `ReservationCircuitTest` 4, `ReservationExceptionHandlerTest` 14 (429 ve
  `Retry-After`'ın yuvarlanması), `ServerDefaultsEnvironmentPostProcessorTest` 4; gateway `GatewayFilterFunctionsTest`
  5 (çağıranın kimliği).
* Entegrasyon:
  * platform `RateLimiterIT` 9 (gerçek Redis, gateway'in ACL kullanıcısı): pencere ve `Retry-After`, reddedilen istek
    sayılmaz, anahtarın süresi pencerenin bitişi, çağıran ve sınır ayrı, kopyalar paylaşır, 100 eşzamanlı istekte 20,
    Redis yokken geçer ve devre açılınca beklemez, metrik, bilinmeyen sınır. `ProblemDetailIT` (429 satırı ve
    `Retry-After`).
  * gateway `RateLimitIT` 3 (429, servise gitmez, güvenlik satırı bir kez; çağıran başına; belge rotası sınırsız),
    `RateLimitWithoutRedisIT`, `ProxyCircuitBreakerIT` 4 (5xx açar, 4xx açmaz, ulaşılamayan servis yalnızca kendi
    devresini açar, servis dönünce kapanır), `ProxyHeadersIT` 5 (Envoy tarzı başlıkta varsayılan port, iç ağdaki
    istemcide tek değer), `ServiceCallIT` 12 (grup süresi 1 s).
  * Her serviste `ForwardedHeadersIT` 2 (istemcinin adresi ve `Location`; proxy'siz istek olduğu gibi) ve
    `ServiceCallIT`'in grup süresi.
* Chart: `check-charts.sh` her ortamda Envoy 12 s > gateway 10 s.
* Kır ve gör (step-12): sekiz deneyin sekizi bir testi düşürdü. `proto-append: true` ilk koşuda yakalanmadı (bütün
  testlerde istemci dış ağdaydı); iç ağdaki istemcinin testi eklendi, ikinci koşuda `https,https` ile düştü.

## Seçeneklerin Artı ve Eksileri

### Kendi filtremiz, `INCREX` (seçilen)

* İyi, çünkü yanıt platformun: 429 problem+json, `Retry-After`, katalog kodu.
* İyi, çünkü bağlantı platformun şablonu: ACL kullanıcısı, önek, Redis'in devresi, metrikler.
* İyi, çünkü tek komut: atomik, betikte dallanma yok.
* Kötü, çünkü yeni bir komut: Redis 8.8 ve sonrası, Valkey'de yok.

### Bucket4j filtresi

* İyi, çünkü Spring Cloud Gateway WebMVC'nin hazır filtresi, token kovası.
* Kötü, çünkü reddi `Retry-After`'sız ve gövdesiz 429; Redis hatasında istek 500.
* Kötü, çünkü kendi Lettuce bağlantısını ister: ACL kullanıcısı, devre ve metrikler platformdan gelmez. Bucket4j'nin
  Lettuce modülü eski bir Lettuce'a (6.1.8) karşı derlenmiş.

### Envoy Gateway'in global sınırı

* İyi, çünkü sınır gateway'e ulaşmadan uygulanır.
* Kötü, çünkü ayrı bir ratelimit servisi ve onun Redis bağlantısı (ACL kullanıcısı alanı yok); compose'da karşılığı yok.
* Kötü, çünkü yanıt `Retry-After`'sız, gövde Envoy'un; token'ın `sub`'ını anahtar yapmak JWT filtresini Envoy'a taşır.

### Kayan pencere ya da token kovası (Lua)

* İyi, çünkü pencere sınırındaki iki katlık patlama yok.
* Kötü, çünkü betik birkaç komut ve hesap; `Retry-After` hesabı da betikte. Dakikalık koruma için gereksiz.

### Fail-open (seçilen)

* İyi, çünkü Redis'in kesintisi API'yi durdurmaz; sınır bir koruma, işin parçası değil.
* Kötü, çünkü kesintide sınır yok.

### Fail-closed

* İyi, çünkü sınır her zaman geçerli.
* Kötü, çünkü Redis'in her kesintisi bütün API'nin kesintisi olur.

### Bellekte yedek sayaç

* İyi, çünkü kesintide de kaba bir sınır kalır.
* Kötü, çünkü pod başına: kopya sayısıyla çarpılan, öngörülemeyen bir sınır; ikinci bir kod yolu.

### Platformun devresi (seçilen)

* İyi, çünkü aynı thread: MDC, iz ve `user.id` kalır.
* İyi, çünkü ayarlar, metrikler ve loglar servisler arası devrelerle aynı; tek yerde yapılandırılır.
* Kötü, çünkü sarmalayıcı ve filtre bizim kodumuz (yaklaşık 120 satır ve testleri).

### Spring Cloud CircuitBreaker

* İyi, çünkü gateway'in hazır `CircuitBreaker` filtresi, yedek URI desteği.
* Kötü, çünkü çağrı ayrı bir executor thread'inde ve 1 saniyelik `TimeLimiter`'la koşar: MDC ve OpenTelemetry bağlamı
  kaybolur, varsayılan süre proxy'nin 10 saniyesini keser.
* Kötü, çünkü ayarlar ikinci bir yerde (`resilience4j.*`), devreler platformunkilerden ayrı.

### Envoy'un devre kesicisi

* İyi, çünkü gateway'den önce, bağlantı düzeyinde.
* Kötü, çünkü gateway'in servislere çağrısını görmez (Envoy yalnızca gateway'in önünde); yanıt düz metin.

### Envoy HTTPRoute süresi (seçilen)

* İyi, çünkü Gateway API'nin standart alanı (`timeouts.request`), kod yok.
* Kötü, çünkü süre rota tanımından ayrı; gateway'in okuma süresiyle tutarlılık betikle denetlenir.

### Gateway'de rota başına istemci

* İyi, çünkü süre rotanın yanında.
* Kötü, çünkü Spring Cloud Gateway'in proxy'si tek `ProxyExchange`; rota başına istemci, gateway'in iç sınıflarını
  çatallamak demek.

## Ek Bilgiler

* Redis `INCREX`: <https://redis.io/docs/latest/commands/increx/>.
* Spring Cloud Gateway WebMVC: rota başına süre <https://github.com/spring-cloud/spring-cloud-gateway/issues/3854>,
  <https://github.com/spring-cloud/spring-cloud-gateway/issues/3378>; grup ayarını ezen customizer
  <https://github.com/spring-cloud/spring-cloud-gateway/issues/3626>; Bucket4j <https://github.com/bucket4j/bucket4j>.
* `trusted-proxies`: <https://spring.io/security/cve-2025-41235>; 2026.0.1'in düzeltmesi
  <https://spring.io/security/cve-2026-59461>.
* Envoy Gateway global sınır: <https://gateway.envoyproxy.io/docs/tasks/traffic/global-rate-limit/>; Gateway API
  HTTPRoute süreleri: <https://gateway-api.sigs.k8s.io/api-types/httproute/#timeouts-optional>.
* OWASP Logging Vocabulary (`excess_rate_limit_exceeded`):
  <https://cheatsheetseries.owasp.org/cheatsheets/Logging_Vocabulary_Cheat_Sheet.html>.
* İlgili: ADR-0013 (gateway ve `Location`), ADR-0016 (hata modeli), ADR-0029 (Redis ACL), ADR-0041 (grup süresi),
  ADR-0049 (proxy süresi), ADR-0060 (güvenlik olayları), ADR-0069 (devre kesici), ADR-0070 (Redis'in devresi).
  Issue #14. Yeniden değerlendirme: AWS'de Redis sürümü (`INCREX`), rota başına farklı sınırlar, Envoy'un
  `X-Forwarded-Host`'u.
