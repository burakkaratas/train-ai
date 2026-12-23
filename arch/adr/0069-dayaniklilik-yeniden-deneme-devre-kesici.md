---
status: "accepted"
date: 2026-12-21
decision-makers: [proje ekibi]
---

# Dayanıklılık: servisler arası her çağrı ulaşılamama ve 503'te Spring Framework 7 `RetryTemplate` ile yeniden denenir, karşı servis başına bir Resilience4j devre kesici açıkken çağrı denenmeden 503 `PLT-API-0004` ve `Retry-After` döner; ikisi platformun HTTP Interface adaptöründe

## Bağlam ve Problem

Servisler birbirini HTTP Interface ile çağırır (ADR-0041): token, zaman aşımları (bağlanma 1 s, okuma 2 s) ve hata
çevirisi platformdan gelir. Çeviri (ADR-0053) hatayı çağrının çıktığı yerde açık tipe çevirir: ulaşılamama
`PLT-API-0001` (bağlantı reddi, zaman aşımı, kopan bağlantı), karşı servisin hata yanıtı `PLT-API-0002` (kodu
`RemoteError`'da), okunamayan yanıt `PLT-API-0003`. ADR-0053 "ulaşılamama geçicidir, biraz sonra yeniden denenir" dedi
ama yeniden denemeyi step-07'ye bıraktı: bugün bir pod rollout'ta kapanırken (ADR-0068), ısınırken (ADR-0051) ya da
makine yüklüyken (ADR-0049'un smoke bulgusu: payment parayı aldı, booking 502 döndü) tek bir zaman aşımı kullanıcıya
502 olarak gider; müşteri `Idempotency-Key` ile kendisi yeniden dener. Karşı servis bütünüyle düştüğünde ise her istek
bağlanma süresini bekler: bağlantı havuzu ve sanal thread'ler yokluğu bilinen bir servisi beklemekle dolar, kullanıcı
2–3 saniye sonra yine 502 alır. Hata tablosu (ADR-0016) bunu önceden yazmıştı: `ApiCallException` 502, "503 step-07'de".

Issue #9'un kapsamı: Spring Framework 7'nin yeni dayanıklılık parçaları (`@Retryable`, `@ConcurrencyLimit`,
`RetryTemplate`) ile Resilience4j karşılaştırması; hangi hataların yeniden deneneceği (4xx asla); devre açıkken 503;
zaman aşımı bütçesi; WireMock ile hata enjeksiyonu ve devre kesicinin üç durumunun testi.

## Karar Etkenleri

* Yeniden deneme yanlış hatayı denemesin: 4xx ve okunamayan yanıt karşı servisin kararı ya da sözleşme hatasıdır.
* Yeniden deneme yan etkiyi iki kez yapmasın: zaman aşımına uğrayan istek karşı tarafta tamamlanmış olabilir.
* Bütçe belli olsun: gateway'in proxy süresi (10 s, ADR-0049) zincirin tamamını kapsamalı.
* Düşen servis beklenmesin: devre açıkken çağrı anında reddedilsin, kullanıcı ne zaman döneceğini bilsin.
* Tek yerde: beş servis ve gateway'de aynı davranış, servis kodunda anotasyon ya da sarmalayıcı olmasın (ADR-0053'ün
  dekoratör yolu).
* Micrometer yok (ADR-0061): metrikler OpenTelemetry SDK'ya gitsin.
* Öğretici: Spring Framework 7'nin kendi parçası varsa o kullanılsın, dış kütüphane yalnızca eksik parça için.

## Değerlendirilen Seçenekler

1. Kütüphane: **Spring Framework 7 retry + Resilience4j çekirdek devre kesici** / Spring Cloud Circuit Breaker
   (`spring-cloud-starter-circuitbreaker-resilience4j`) / yalnızca Resilience4j (retry de onun) / kendi devre kesicimiz
2. Yer: **platformun HTTP Interface adaptöründe (dekoratör)** / HTTP Interface yöntemlerinde `@Retryable` / servislerin
   kendi çağrılarında
3. Yeniden deneme kapsamı: **servisler arası her çağrı** / GET + `Idempotency-Key` + işaretli POST / yalnızca GET
4. Devre açıkken: **yeni kod `PLT-API-0004`, 503, `Retry-After`** / 502 kalır
5. Redis devre kesicisi (ADR-0032, ADR-0033): **ayrı alt adım step-07.1** / bu adımda
6. Hata enjeksiyonu: **WireMock 3.13.3 (`wiremock-jetty12`)** / WireMock 4 (beta) / `MockRestServiceServer`

## Karar

**Yeniden deneme Spring Framework 7'nin `RetryTemplate`'i, devre kesici Resilience4j'nin çekirdeği; ikisi platformun
HTTP Interface adaptöründe, her gruba otomatik.** Spring Framework 7.0'da yeniden deneme çekirdeğe geldi
(`org.springframework.core.retry`: `RetryTemplate`, `RetryPolicy`, `RetryListener`; anotasyon tarafı
`@Retryable`/`@ConcurrencyLimit`, `@EnableResilientMethods`) ama devre kesici yok; belge Spring Cloud Circuit Breaker'a
işaret eder. Spring Cloud Circuit Breaker Resilience4j'nin Spring Boot starter'ını, onunla Micrometer'ı getirir
(ADR-0061 kaldırmıştı). Resilience4j 2.4.0'ın (2026-03-14) çekirdek modülü `resilience4j-circuitbreaker` yalnızca
`resilience4j-core` ve SLF4J'ye bağımlıdır: Spring'siz, Micrometer'sız; olaylarını bir yayıncıdan verir, biz onları
OpenTelemetry sayaçlarına bağlarız. Servisler Resilience4j'yi görmez (`implementation`).

Zincir, `ReservationServiceClientAutoConfiguration` her HTTP Interface grubu için dıştan içe:
**`ResilientExchangeAdapter` (yeniden deneme → devre kesici) → `TranslatingExchangeAdapter` (ADR-0053) → Spring'in
adaptörü.** Dayanıklılık yalnızca açık tipleri görür (`ApiCallException`); her deneme devreden ayrı geçer ve ayrı
sayılır (Resilience4j'nin önerdiği sıra: retry dışta); devre açıkken ilk deneme bile reddedilir ve yeniden denenmez.
Bunun bir sonucu yarı açıkta görünür: deneme çağrısı düşerse devre yeniden açılır ve aynı çağrının sıradaki denemesi ağa
çıkmadan reddedilir; çağıran o anda ulaşılamama değil `PLT-API-0004` alır, yani "sonra gel" yanıtı. **Tek yeniden deneme
katmanı:** çalışma zamanındaki istemci JDK `HttpClient`'tır (Apache HttpClient 5 sınıf yolunda yok); HC5 olsaydı kendi
varsayılan stratejisi 503 ve I/O hatasında bir kez daha dener ve bütçeyi ikiye katlardı. WireMock test sınıf yoluna HC5
getirdiği için dayanıklılık IT'si fabrikayı `spring.http.clients.imperative.factory=jdk` ile sabitler. JDK istemcisi de
**HTTP/1.1'e sabitlenir** (`ClientHttpRequestFactoryBuilderCustomizer`): varsayılanı HTTP/2'dir ve düz HTTP'de her yeni
bağlantının ilk isteğini `Upgrade: h2c` + `HTTP2-Settings` ile yollar; servisler Tomcat'te yalnızca HTTP/1.1 konuşur,
yükseltme hiç gerçekleşmez, başlıklar boşa gider. (IT'de "denenmeyen 404'e iki istek" bulgusu önce buna yorulmuştu; JDK
istemci günlüğü asıl nedeni gösterdi: soğuk WireMock ilk isteği 300–400 ms'de alıyor, 500 ms okuma süresi doluyor ve
ikinci istek platformun kendi yeniden denemesi. Test WireMock'u ısıtır.) JDK'nın kendi tek yinelemesi kalır: boşta
beklerken karşı tarafın kapattığı bağlantıda idempotent istek bir kez yenilenir; yeniden deneme değil, havuz bakımı.

**Neyi yeniden deneriz:** ulaşılamama (`PLT-API-0001`) ve karşı servisin 503'ü. Başka hiçbir şeyi: 4xx ve diğer 5xx karşı
servisin kararıdır, `PLT-API-0003` sözleşme hatasıdır, `PLT-API-0004` devrenin kendisidir. **Her çağrı denenir,
yöntem ayrımı yok.** Önce "GET, `Idempotency-Key` taşıyan çağrılar ve açıkça işaretlenen POST'lar" düşünüldü; karar
bütün REST çağrılarına genişletildi, çünkü servisler arası her uç nokta zaten idempotent tasarlanmıştır: satış onayı
(ADR-0042: tekrarlanan onay güvenli), ödeme (ADR-0047: `Idempotency-Key`), iade (payment `REFUNDED` ödemeyi aynen
döner), sağlayıcı yazma (ADR-0057: yalnızca boş olana yazar). Bu bir **kural**dır ve bu ADR'nin indeks satırında
durur: servisler arası yeni bir uç nokta idempotent değilse önce o düzeltilir, yeniden deneme kapatılmaz. İşaret
anotasyonu yok: platform çağrının yöntemine ve başlığına bakmaz.

**Bütçe:** `reservation.client.retry.*` varsayılanları `maxRetries=2`, `delay=100ms`, `multiplier=2`, `maxDelay=1s`,
`jitter=50ms` (kopyalar aynı anda yeniden denemesin). Her deneme bağlanma + okuma süresi kadar sürebilir (1 + 2 s,
ADR-0041): en kötü 3 × 3 s + 0,1 + 0,2 s ≈ **9,3 s**; gateway'in 10 saniyelik proxy süresinin içinde, ama zincirli
çağrıda (booking → payment → inventory) iki halka birden tükenmez: ulaşılamayan bir servisin arkasındaki servis de
ulaşılamaz değildir. Spring'in `RetryTemplate.execute`'u bitince `RetryException` atar; adaptör son hatayı olduğu gibi
çağırana verir, çağıran yeniden denemeyi görmez.

**Devre kesici** karşı servis (HTTP Interface grubu) başına: sayı tabanlı pencere 10, en az 5 çağrı, eşik %50,
açık kalma 10 s, yarı açıkta 2 deneme çağrısı (`reservation.client.circuit-breaker.*`). Düşüş sayılan: ulaşılamama ve
5xx; 4xx ve okunamayan yanıt başarı sayılır: devre servisin yokluğunu ölçer, isteklerin doğruluğunu değil. Açıkken
Resilience4j'nin `CallNotPermittedException`'ı **`ApiCallException` `PLT-API-0004`** olur, `retryAfter()` devrenin açık
kalma süresidir; hata işleyicisi (ADR-0016) onu **503** ve **`Retry-After`** (saniye, RFC 9110 §10.2.3) ile yazar. Öbür
API hataları 502 kalır. Kod `PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE`, mesaj TR/EN katalogda.

**Log ve metrik:** her yeniden deneme INFO ("inventory yeniden deneniyor (1. yeniden deneme): …"), devrenin açılması
WARN (düşüş oranı ve bekleme süresiyle), kapanması INFO. OpenTelemetry (ADR-0062): `reservation.client.retries{service}`,
`reservation.client.circuit_breaker.transitions{service,state}`, `reservation.client.circuit_breaker.rejected{service}`.

**Dışarıda bırakılanlar:** gateway'in proxy'si (`TranslatingProxyExchange`) sarılmaz: rota başına süre ve devre kesici
step-12'nin konusu, proxy'nin arkasında zincir var ve kullanıcı isteğini gateway'de yeniden denemek zinciri üç kez
yürütür. `@ConcurrencyLimit` kullanılmadı: sanal thread'lerde (ADR-0065) istek başına thread var, veritabanına çıkışı
Hikari havuzu (ADR-0064) sınırlar, servis başına eşzamanlılık sınırı step-12'nin hız sınırıyla birlikte düşünülür.
Redis'in devre kesicisi (ADR-0032/0033: Redis kapalıyken komut süresini beklememek) **step-07.1**: aynı Resilience4j
çekirdeği Lettuce çağrısına uygulanır, ayrı issue.

### Ölçüm

kind'da (step-06.12'nin düzeni: iki kopya, ZGC, AOT cache'li imajlar), `kir-07.sh`: inventory-service 0 kopyaya çekildi,
gateway üzerinden booking'e sekiz rezervasyon isteği (rastgele tutma kimliği; inventory açıkken 404 `BKG-BUS-0001`,
0,49 s). Booking'in iki kopyası var, her kopyanın kendi devresi:

| İstek | Yanıt | Süre | Ne oldu |
|---|---|---|---|
| 1 | 502 `PLT-API-0001` | 0,69 s | üç deneme (uç nokta yok, bağlantı anında reddedildi; 100 + 200 ms bekleme) |
| 2 | 503 `PLT-API-0004`, `Retry-After: 10` | 2,38 s | ilk denemeler düştü (biri kapanan podun 1 s bağlanma süresini bekledi), devre denemelerin arasında açıldı, sonraki deneme denenmeden reddedildi |
| 3 | 502 `PLT-API-0001` | 0,41 s | öbür kopya, üç deneme |
| 5 | 503 `PLT-API-0004` | 1,17 s | bir deneme 1 s bağlanma süresini bekledi, devre açıldı, sonraki red |
| 4, 6, 7, 8 | 503 `PLT-API-0004`, `Retry-After: 10` | 34–64 ms | iki kopyanın da devresi açık: ağa çıkılmadı |

Loglar: `inventory yeniden deneniyor (n. yeniden deneme): PLT-API-0001` yedi kez; `inventory devresi açıldı: son 5
çağrının %100'i düştü, 10000 ms reddedilecek` (öbür kopyada %80: ilk 404 başarı sayılmıştı). inventory 2 kopyaya
dönüp 11 s beklendikten sonra dört istek 404 (54–310 ms); log `inventory devresi half_open durumuna geçti`, `closed
durumuna geçti`. Prometheus (LGTM), kopya başına: `reservation_client_retries_total{service="inventory"}` 3 ve 4,
`reservation_client_circuit_breaker_rejected_total` 2 ve 4, `reservation_client_circuit_breaker_transitions_total`
`open` 1'er, `half_open` 1, `closed` 1.

Bulgu: log "2. yeniden deneme", "3. yeniden deneme" diyordu; `RetryState.getRetryCount()` `beforeRetry`'da zaten
artmış geliyor, `+ 1` kaldırıldı. Deneyin ilk koşusu eski kodla koşmuştu (sekiz 502, log ve metrik yok): booking'in yeni
imajı kind düğümünde bozuktu, eski ReplicaSet trafik almaya devam ediyordu (step-07 "Kır ve gör").

### Sonuçlar

* Servis kodu değişmedi: beş serviste yeniden deneme ve devre kesici platformdan geldi; booking'in `Idempotency-Key`'li
  ödeme çağrısı artık tek müşteri isteğinde tamamlanır (`BookingPaymentIT`).
* `ApiCallException` 502 ya da 503 (`isUnavailable()`); hata tablosundaki "503 step-07'de" notu kapandı.
* Testlerde süre beklentileri değişti: yavaş servis artık üç kez çağrılır, çağıran bütçenin içinde tek hata görür
  (`AbstractServiceCallIT`: `RETRY_BUDGET`).

### Doğrulama

* Birim (`platform-starter`): `ResilientExchangeAdapterTest` (12: yeniden denenen ve denenmeyen hatalar, bütçe, son hatanın
  olduğu gibi atılması, devrenin açılması ve `PLT-API-0004`, beş exchange şeklinin aynı korumadan geçmesi),
  `ReservationExceptionHandlerTest` (503 + `Retry-After`).
* WireMock ile gerçek ağda (`ServiceClientResilienceIT`, 9): 503 ve kopan bağlantı yeniden denenir, okuma süresini aşan
  yanıt beklenmez ve denenir, POST da denenir, 404 ve bozuk gövde denenmez, bütçe tükenince son hata, devre açılır ve ağa
  çıkmadan reddeder, yarı açıkta deneme çağrısı düşerse yeniden açılır / başarılıysa kapanır. İstemci fabrikası JDK ve
  HTTP/1.1, WireMock'ta düz HTTP/2 kapalı, ısınma isteği (yukarıda).
* `ProblemDetailIT`: açık devre 503, `Retry-After: 7`, kod `PLT-API-0004`.
* Beş serviste `ServiceCallIT` (`AbstractServiceCallIT`, 12'şer): yavaş servis ve takılan gövde üç kez çağrılır, çağıran
  bütçenin içinde tek hata görür (`RETRY_BUDGET`), devre testler arasında sıfırlanır.
* Booking: `BookingPaymentIT` zaman aşımına uğrayan ödeme platform tarafından yeniden denenir, ikinci tahsilat yok
  (`Idempotency-Key` aynı); `BookingApiIT` yavaş inventory bütçe içinde.
* kind deneyi (`infra/k8s`, step-07 "Kır ve gör"): inventory kapalıyken booking çağrıları önce 502 `PLT-API-0001`, devre
  açılınca 503 `PLT-API-0004` + `Retry-After`; metrikler LGTM'de.
* CI (b8be373) yeşil: build (platform, beş servis, mimari kurallar, load-tests), imajlar, config, terraform, kind
  (smoke), sonar. Önceki üç koşu düşmüştü: Sonar kapısı (S1845 alan/sabit adı, S2583 hep yanlış koşul), Error Prone
  (`Slf4jDoNotLogMessageOfExceptionExplicitly`), Checkstyle `ConstantName` ve spotless; düzeltme commit'leriyle geçti.

## Seçeneklerin Artı ve Eksileri

### Spring Framework 7 retry + Resilience4j çekirdek (seçilen)

* İyi, çünkü yeniden deneme çerçevenin kendi parçasıdır (ek bağımlılık yok, Boot'un `RetryPolicySettings`'i de aynı
  tipi üretir); devre kesici için yalnızca eksik parça alınır, Spring'siz ve Micrometer'sız.
* İyi, çünkü ikisi de programatik: adaptörde tek yerde, servis kodunda anotasyon yok.
* Kötü, çünkü iki kütüphanenin iki olay modeli var (`RetryListener`, Resilience4j `EventPublisher`); metrik köprüsü elle.

### Spring Cloud Circuit Breaker

* İyi, çünkü retry ve devre kesici tek yapılandırma; Spring Cloud Gateway'in filtresiyle aynı aile.
* Kötü, çünkü Resilience4j'nin Boot starter'ı ve Micrometer köprüsü gelir (ADR-0061'e aykırı); soyutlama katmanı
  öğreticiye bir ad daha ekler.

### Yalnızca Resilience4j

* İyi, çünkü tek kütüphane, tek olay modeli, `Retry` ve `CircuitBreaker` dekoratörleri hazır zincirlenir.
* Kötü, çünkü Spring Framework 7'nin kendi retry'ı dururken aynı işi dış kütüphaneye yaptırmak öğreticinin amacına
  ters; roadmap satırı da `@Retryable`'ı adıyla anıyordu.

### HTTP Interface yöntemlerinde `@Retryable`

* İyi, çünkü deklaratif ve görünür: hangi çağrının denendiği arayüzde yazar.
* Kötü, çünkü her serviste her yöntem işaretlenir, politika dağılır; `@EnableResilientMethods` proxy'si HTTP Interface
  proxy'sinin üstüne ikinci bir proxy koyar; GET'ler için de anotasyon gerekir. Adaptör bir kez yazılır, her gruba gelir.

### Yalnızca GET / işaretli POST

* İyi, çünkü idempotent olmayan bir uç nokta yanlışlıkla iki kez çağrılamaz.
* Kötü, çünkü bugün böyle bir uç nokta yok ve kural zaten var (ADR-0042, ADR-0047); işaret anotasyonu her yeni yöntemde
  bir karar daha ister, unutulursa denenmez. Kullanıcı kararı: bütün REST çağrıları.

### 502 kalsın

* İyi, çünkü kod yok, tablo değişmez.
* Kötü, çünkü istemci "servis yok, bekle" ile "servis hata verdi" arasını ayıramaz; `Retry-After` taşınamaz.

### WireMock 3.13.3 `wiremock-jetty12` (seçilen) / WireMock 4 / `MockRestServiceServer`

* 3.13.3 kararlı hat; Jetty 12 yapısı Spring Boot 4'ün Jetty'siyle aynı ana sürüm; sözleşme testinin stub runner'ı
  (stubborn, ADR-0048) aynı artefaktı getiriyordu, sürüm bilinir. 4.0.0-beta.47 henüz beta, modüller ayrıldı
  (`wiremock-core`, `wiremock-jetty`, `wiremock-junit5`); kararlı olunca geçilir. `MockRestServiceServer` ağ
  kullanmaz: bağlantı kopması ve okuma süresi aşımı gibi hatalar enjekte edilemez.

## Ek Bilgiler

* Spring Framework 7 resilience: <https://docs.spring.io/spring-framework/reference/core/resilience.html>
* Resilience4j 2.4.0 (Spring Boot 4 desteği, JDK 17 hedefi): <https://github.com/resilience4j/resilience4j/releases>;
  çekirdek modülün bağımlılıkları Maven Central POM'undan doğrulandı (yalnızca `resilience4j-core`, `slf4j-api`).
* WireMock sürümleri ve JUnit 5 eklentisi: <https://wiremock.org/docs/download-and-installation/>,
  <https://wiremock.org/docs/junit-jupiter/>
* `Retry-After`: RFC 9110 §10.2.3 <https://www.rfc-editor.org/rfc/rfc9110#section-10.2.3>
* Issue #9; ilgili ADR'ler: 0016 (hata tablosu), 0041 (istemci), 0042 ve 0047 (idempotent uç noktalar), 0053
  (çeviri), 0061/0062 (metrikler), 0068 (rollout'ta kapanış).

**Güncelleme (2026-12-21, [ADR-0070](0070-redis-devre-kesici.md)):** step-07.1 devre kesici kaydını, logunu ve OTel
sayaçlarını `ServiceClientResilience`'tan `platform.resilience.ReservationCircuitBreakers`'a taşıdı; `Breaker` ayar kaydı
`CircuitBreakerSettings` oldu (HTTP ve Redis ortak). Yeniden deneme politikası ve HTTP'ye özgü yüklemler
(`isTransient`, `isDownstreamFailure`) burada kaldı. Kind ölçümü "n. yeniden deneme" logunun bir fazla saydığını
gösterdi (`RetryState.getRetryCount()` `beforeRetry`'da zaten artmış), düzeltildi.

**Güncelleme (2026-12-23, [ADR-0077](0077-gateway-hiz-siniri-devre-kesici-sureler.md)):** gateway'in proxy'si de servis başına devre kullanıyor (`CircuitBreaker=<servis>`
rota filtresi, aynı ayarlar ve metrikler); servisin 5xx'i de hata sayılır (`recordResult`). Proxy'de yeniden deneme
yok. Platformun yeni `ReservationCircuit` sarmalayıcısı Resilience4j türlerini servislerden gizler.

**Güncelleme (2026-12-23, [ADR-0085](0085-rapor-onbellegi-ve-sorgu-sinirlari.md)):** okuma modelinin sorguları da ortak kayıtta bir devreden geçer (`clickhouse`,
`ClickHouseReads`): ulaşılamama ve süre düşüş, sorgunun kendi hatası değil; kapalıyken ulaşılamama `PLT-API-0001`,
açıkken `PLT-API-0004` ve `Retry-After`. Not: testlerin `RestTestClient`'ı da platformun yeniden denemesini taşır,
503'ü `Retry-After` kadar bekleyip yeniden dener; servisin ilk yanıtını ölçen test ham istemci kullanır.
