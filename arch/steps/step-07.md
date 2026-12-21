# step-07: Dayanıklılık: yeniden deneme ve devre kesici, platformun istemci adaptöründe

**Konu:** Bağımlı servis geçici olarak yanıt veremediğinde çağıran onu bir kez daha dener; sürekli düşüyorsa devre açılır
ve çağrı denenmeden 503 döner. **ADR:** [ADR-0069](../adr/0069-dayaniklilik-yeniden-deneme-devre-kesici.md). **Issue:**
#9. **Önceki:** [step-06.12](step-06.12.md) (rollout'ta kapanış: yeniden denemenin örttüğü an). **Sonraki:** step-07.1
(Redis devre kesicisi), step-08.1 (Jackson 3).

## Bu adımda ne yaptık?

Önce tarama: platformda hata çevirisi vardı (ADR-0053: `TranslatingExchangeAdapter`, `RemoteProblemHandler`), yeniden
deneme ve devre kesici yoktu; `ApiCallException` hep 502'ydi; katalogda retry/resilience kütüphanesi yoktu; sözleşme
testleri WireMock'u stub runner üzerinden kullanıyordu. Spring Framework 7.1'in jar'ında `org.springframework.core.retry`
ve `org.springframework.resilience.annotation` var, devre kesici yok.

Kararlar (dört soru, önerilenler; sonra kullanıcı yeniden deneme kapsamını "bütün REST çağrıları" yaptı; ADR-0069):

* **Yeniden deneme Spring Framework 7 `RetryTemplate`**, devre kesici **Resilience4j çekirdeği** (`resilience4j-circuitbreaker`
  2.4.0; Spring Cloud Circuit Breaker değil: Micrometer'ı geri getirirdi). İkisi `ResilientExchangeAdapter`'da,
  `TranslatingExchangeAdapter`'ın üstünde; `ReservationServiceClientAutoConfiguration` her HTTP Interface grubuna sarar.
* **Yeniden denenen:** ulaşılamama (`PLT-API-0001`) ve 503; her çağrı, yöntem ayrımı yok (servisler arası her uç nokta
  idempotent: ADR-0042, ADR-0047, iade ve sağlayıcı yazma). Bütçe: 2 yeniden deneme, 100 ms → 200 ms bekleme, en kötü
  ≈ 9,3 s (`reservation.client.retry.*`).
* **Devre kesici** karşı servis başına: pencere 10, en az 5 çağrı, %50, 10 s açık, yarı açıkta 2 deneme
  (`reservation.client.circuit-breaker.*`). Açıkken `ApiCallException` **`PLT-API-0004`**, 503, **`Retry-After`**.
* **Redis devre kesicisi** ayrı: step-07.1. Gateway proxy'si dışarıda (step-12).
* **Hata enjeksiyonu WireMock 3.13.3** (`wiremock-jetty12`; 4.x beta).

Kod:

```
platform-starter/.../client/ResilientExchangeAdapter.java          yeniden deneme → devre kesici → çeviri; CallNotPermitted → PLT-API-0004
platform-starter/.../client/ServiceClientResilience.java           RetryPolicy, CircuitBreakerRegistry, RetryListener, log, OTel sayaçları
platform-starter/.../client/ServiceClientResilienceProperties.java reservation.client.retry.*, reservation.client.circuit-breaker.*
platform-starter/.../client/ReservationServiceClientAutoConfiguration.java  adaptör zinciri, ServiceClientResilience bean'i
platform-starter/.../error/ApiCallException.java                   retryAfter(), isUnavailable()
platform-starter/.../error/web/ReservationExceptionHandler.java    503 + Retry-After
platform-starter/.../error/PlatformErrorCodes.java, platform-messages   PLT-API-0004 (TR, EN)
infra/gradle/libs.versions.toml                                    resilience4j, wiremock
```

Testler: `ResilientExchangeAdapterTest` (ağsız, sahte adaptör: kararlar), `ServiceClientResilienceIT` (WireMock: 503,
kopan bağlantı, okuma süresini aşan gecikme, bozuk gövde; devrenin açılması, yarı açık deneme, kapanma),
`ReservationExceptionHandlerTest` ve `ProblemDetailIT` (503, `Retry-After`), beş servisin `ServiceCallIT`'i (yavaş servis
üç kez çağrılır, çağıran bütçenin içinde tek hata görür), booking'in `BookingApiIT`/`BookingPaymentIT`'i (zaman aşımına
uğrayan ödeme platformca yeniden denenir, para bir kez alınır).

## Öğrenilecekler

### Yeniden deneme bir karar, dekoratör bir yer

Yeniden denemenin doğru olduğu tek bilgi hatanın türüdür: "ulaşılamadı" ve "503" geçicidir, "404" ve "bozuk JSON"
değildir. ADR-0053 hatayı çıktığı yerde açık tipe çevirdiği için karar bir `switch` kadar kısa (`isTransient`). Karar
servis kodunda değil, HTTP Interface'in adaptöründe: beş servis ve gateway aynı davranışı tek sınıftan alır; bir servis
`application.yaml`'ında yalnızca sayıları değiştirir.

### Retry dışta, devre kesici içte

Her deneme devreden ayrı geçer: düşen üç deneme devreye üç düşüş yazar, devre daha erken açılır. Tersi (devre dışta)
olsaydı üç deneme tek çağrı sayılır, açık devre yine de yeniden deneme döngüsüne girerdi. Devre açıkken ilk deneme bile
reddedilir ve `PLT-API-0004` yeniden denenmez: beklemenin süresini devre söyler (`Retry-After`), istemci değil.

### Devre neyi ölçer

Devre servisin yokluğunu ölçer, isteklerin doğruluğunu değil: 4xx "servis ayakta ve karar veriyor"dur, başarı sayılır.
Aksi halde yanlış istek atan bir çağıran karşı servisin devresini herkes için açardı.

### Bütçe toplanır

Zaman aşımı tek bir sayı değildir: bağlanma + okuma, deneme sayısıyla çarpılır, beklemeler eklenir. Platformun 1 + 2
saniyesi üç denemeyle 9,3 saniye olur; gateway'in 10 saniyelik proxy süresi bunun için vardır (ADR-0049). Zincirli
çağrıda halkaların hepsinin aynı anda tükenmesi beklenmez.

### Java özellikleri

* `RetryTemplate.execute(Retryable)` bitince `RetryException` atar; adaptör `switch` pattern matching ile son hatayı
  tipine göre geri atar (`case RuntimeException`, `case Error`, `case null, default`).
* Resilience4j olayları (`onStateTransition`, `onCallNotPermitted`) OpenTelemetry sayaçlarına doğrudan bağlanır;
  Micrometer köprüsü gerekmez.

## Kendin dene

```bash
# 1. Birim ve WireMock testleri
cd platform-starter && ./gradlew test --tests 'com.reservation.platform.client.*' && ./gradlew integrationTest --tests '*ServiceClientResilienceIT'

# 2. kind'da devreyi aç: inventory'yi kapat, booking'den çağır; önce 502 PLT-API-0001 (üç deneme), sonra 503 PLT-API-0004 ve Retry-After
kubectl scale deploy -n reservation inventory-service --replicas=0
TOKEN=$(curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=ayse -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token)
for i in 1 2 3 4; do curl -s -o /dev/null -w '%{http_code} %{time_total}s retry-after=%header{retry-after}\n' \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -H "Idempotency-Key: k$i" \
  -d '{"kind":"SLOT","holdId":"11111111-1111-4111-8111-000000000001","eventId":"22222222-2222-4222-8222-000000000001"}' \
  http://localhost:8080/api/v1/bookings; done   # tutma yok: inventory açıkken 404, kapalıyken 502 → 503
kubectl logs -n reservation deploy/booking-service | grep -E "yeniden deneniyor|devresi"
kubectl scale deploy -n reservation inventory-service --replicas=2

# 3. Metrikler (LGTM, Prometheus): reservation_client_retries_total, reservation_client_circuit_breaker_transitions_total
```

## Ölçüm

kind'da (iki kopya), `kir-07.sh`; tam tablo ADR-0069. inventory-service 0 kopyaya çekilince booking'e gelen sekiz istek:

* **İlk istek 502 `PLT-API-0001`, 0,69 s:** üç deneme; uç nokta olmadığı için bağlantı anında reddedildi, aradaki
  beklemeler 100 + 200 ms. Log: `inventory yeniden deneniyor (1. yeniden deneme): PLT-API-0001`.
* **Beş düşüşten sonra devre açıldı:** `inventory devresi açıldı: son 5 çağrının %100'i düştü, 10000 ms reddedilecek`.
  Sonraki istekler **503 `PLT-API-0004`, `Retry-After: 10`, 34–64 ms**: ağa çıkılmadı. İki booking kopyasının devresi
  ayrı ayrı açıldı (biri %80: ilk 404 başarı sayılmıştı).
* **inventory dönünce:** 11 s sonra ilk istek yarı açık deneme (`half_open durumuna geçti`), başarılı, `closed
  durumuna geçti`; istekler 404 `BKG-BUS-0001` (54–310 ms).
* **Metrikler (LGTM):** kopya başına `reservation_client_retries_total` 3 ve 4, `..._circuit_breaker_rejected_total` 2
  ve 4, `..._transitions_total{state="open"|"half_open"|"closed"}` 1'er.

Testler: `ResilientExchangeAdapterTest` 12, `ServiceClientResilienceIT` 9 (WireMock), `ReservationExceptionHandlerTest`,
`ProblemDetailIT`; beş serviste `ServiceCallIT` 12'şer; booking'de `BookingApiIT` 10, `BookingExpiryIT` 6,
`BookingPaymentIT` 13, `OpenApiContractIT` 3.

CI (b8be373) yeşil: kind işi smoke'u geçti. Önceki üç koşu Sonar kapısında (S1845, S2583), Error Prone'da
(`Slf4jDoNotLogMessageOfExceptionExplicitly`: hatanın mesajı loglanmaz, açık tipin kodu yazılır) ve biçim denetiminde
(Checkstyle `ConstantName`: logger sabiti `LOG`; spotless) düştü.

## Kır ve gör

1. **Deney eski kodla koştu.** İlk koşuda sekiz istek de 502, log yok, metrik yok. Booking'in yeni imajı kind düğümünde
   bozuktu: Docker Desktop'ın WSL VM'i imaj yüklenirken çökmüştü, pod `exec /cnb/process/web: exec format error` ile
   CrashLoop'taydı, `kubectl rollout status` süresini aştı; Service eski ReplicaSet'in podlarına trafik vermeye devam
   etti. Ders: deneyden önce `kubectl get rs` ile eski RS'lerin 0 olduğuna bak; imaj özeti üç düğümde aynı olsa da
   açılmış katman (snapshot) bir düğümde bozuk olabilir. Çözüm: imajı bütün referanslarıyla sil (`crictl rmi`, `ctr
   images rm --sync`), çöken konteyner katmanı tuttuğu için önce podu sil (düğümü cordon et), `kind load` ile yeniden
   yükle, `rollout restart`.
2. **Log sayacı bir fazlaydı.** `RetryListener.beforeRetry`'da `RetryState.getRetryCount()` zaten o denemenin sırasını
   verir; `+ 1` "2. ve 3. yeniden deneme" yazdırıyordu. Birim testi mesajı denetlemiyordu; kind logu gösterdi.
3. **1 s'lik denemeler.** Kapanan inventory podu Service'ten düşmeden önce gelen deneme 1 s bağlanma süresini bekledi
   (istek 2: 2,38 s; istek 5: 1,17 s). Devre açılınca bu bekleme de bitti: en kötü süre yeniden deneme bütçesi değil,
   devrenin açılmasına kadar geçen süredir.
4. **Devre %80 ile açıldı.** Pencere 10, en az 5 çağrı, eşik %50: ilk 404 başarı sayılınca 4/5 düşüş yetti. Devre
   servisin yokluğunu ölçer; 404 "servis ayakta" demektir.
