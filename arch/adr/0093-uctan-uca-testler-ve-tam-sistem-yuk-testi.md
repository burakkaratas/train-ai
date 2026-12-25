---
status: "proposed"
date: 2026-12-25
decision-makers: [proje ekibi]
---

# Uçtan uca testler ve tam sistem yük testi: çalışan sisteme gateway üzerinden JUnit testleri (ayrı build), üç ayırma türü tek Gatling simülasyonunda, CI'da smoke'un yanında e2e aşaması

## Bağlam ve Problem

Sistem bugün parça parça sınanıyor. Her servisin entegrasyon testleri kendi sınırında, başka servisler sahte
(WireMock, sözleşme stub'ları). Smoke (ADR-0049) imajlarla açılmış sistemde tek bir akışı yürür: adet türünde
rezervasyon, reddedilen kart, ödeme. Her katmanı denetler: iz, log, metrik, rapor, pano. Gatling simülasyonları ya tek
bir tutma yolunu yükler (`SameSlotHoldSimulation` ve ötekiler) ya da tek türün akışını (`BookingFlowSimulation`, adet).

Eksik olanlar:

* Slot ve aralık türleri hiçbir uçtan uca akışta yok. İptal yolları da yok: müşterinin vazgeçmesi, ödemeden önce düşen
  tutmanın iadesi (saga'nın telafisi, ADR-0076), etkinliğin iptali. Bu yollar servis testlerinde parça parça sınanıyor,
  birlikte hiç.
* Üç tür aynı anda yüklenmiyor. Oysa aynı inventory'yi, booking'i, saga'yı, Kafka'yı ve outbox'ı paylaşıyorlar.
* CI'da smoke var, E2E aşaması yok.

Dört soru var:

1. E2E testleri hangi araçla yazılır, nerede durur?
2. Hangi senaryolar?
3. Tam sistem yükü nasıl kurulur?
4. CI'da nerede koşar?

## Karar Etkenleri

* Kullanıcının yolu: gateway, Keycloak'ın token'ı, gerçek imajlar (ADR-0049). Servis sınıfları görülmez, yalnızca
  HTTP ve JSON.
* Aynı testler compose'a da kind'a da koşabilmeli. Hedef ayardan gelir, test sistemi kendisi açmaz.
* Hata okunur olmalı: isteği ve yanıtı yazmalı, JUnit raporu vermeli.
* Var olan araçlar: JUnit, AssertJ, Awaitility, Jackson (servislerde aynı sürümlerle), Gatling (ADR-0033).
* PR'ı yavaşlatmamalı: smoke'la paralel koşmalı, yük testi gecelik kalmalı.

## Değerlendirilen Seçenekler

* JUnit testleri ayrı bir Gradle build'inde (`infra/e2e-tests`), çalışan sisteme (seçilen).
* Smoke'u büyütmek (bash, curl, jq).
* Test sistemi kendisi açar (Testcontainers `ComposeContainer`).
* REST Assured ya da Karate.
* Playwright (tarayıcıdan).

## Karar

Seçilen: JUnit testleri ayrı bir build'de. Soru kullanıcıya sorulmadı, önerilen seçildi (2026-12-25).

### Araç ve yer (`infra/e2e-tests`)

Yeni bağımsız Gradle build'i (ADR-0005). Convention plugin `reservation.e2e-test`: Spotless, Checkstyle, Error Prone
ve NullAway, kilitleme, dependency-check. Testler `src/e2eTest/java`'da, JVM test süiti `e2eTest`. `check` yalnızca
derler (sistem yokken koşamaz). Koşu: `./gradlew e2eTest`, hedef `-Pe2e.baseUrl`, `-Pe2e.tokenUrl` ve
`-Pe2e.mailpitUrl` ile. Varsayılanlar compose'un adresleri; `e2e.mailpitUrl` boşsa e-posta denetimi atlanır (kind'da
Mailpit yok).

Kod Spring'siz: JDK'nın `HttpClient`'ı ve Jackson 3'ün `JsonNode`'u, AssertJ, Awaitility; sürümler Spring Boot
BOM'undan. Parçalar şöyle:

* `Gateway`: istek, token (parola akışı, `reservation-dev-cli`).
* `Response`: hata mesajında istek, durum ve gövde.
* `Allocation`: türün yüzü. Sealed arayüz, üç record: `Slot`, `Quantity`, `Range`. Her biri sağlayıcının kaynağını
  (ve etkinliğini) hazırlar, tutar, bırakır, birimin inventory'deki halini okur.
* `Mailpit`: bildirimin konuları.

Her test kendi kaynağını açar: testler birbirinin yerine dokunmaz, sıra önemsiz.

### Senaryolar (`BookingJourneyE2eTest`, her biri üç türde)

| Senaryo | Beklenen |
|---|---|
| Mutlu yol: tut, rezervasyon, `card-declined`, sonra `card` | `PENDING_PAYMENT` + `CARD_DECLINED`, sonra `CONFIRMED`. Fiyat inventory'nin teklifi. Satış inventory'de. Slot ve aralıkta aynı birim 409. 202'nin `Location`'ı gateway'in adresi. E-postalar: alındı, onaylandı. |
| Müşteri vazgeçer: tut, bırak | 204, birim boş, o tutmayla rezervasyon 404 `BKG-BUS-0001` |
| Tutma ödemeden önce düşer: tut, rezervasyon, bırak, öde | Para alınır, satış reddedilir, iade (telafi): `FAILED`, ödemesiyle; birim boş. E-postalar: alındı, tamamlanamadı (iade). |
| Etkinlik iptali: tut, rezervasyon, sağlayıcı iptal eder (`If-Match`), öde | `FAILED` (iade), iptal edilmiş etkinlikte yeni tutma 409 `INV-BUS-0009`. Aralık türünde etkinlik yok: atlanır. |

Süre aşımı burada yok: tutma 10 dakika yaşar. `BookingExpiryIT` aynı yolu kısa süreyle sınar (ADR-0092).

Bulgular, takip issue'su #78:

* Etkinlik iptali onaylı rezervasyonlara ulaşmıyor. Yalnızca ödeme bekleyen, ödenince iade ediliyor.
* Müşterinin iptal ucu yok. step-17.4'ün (#71) "iptal ve iade" ekranı bunu bekliyor.
* Aralık türünde kaynağı kapatan bir uç yok. Bildirimin `FAILED.RANGE` metni "kaynak kapandı" diyor.

### Tam sistem yükü (`AllocationFlowSimulation`)

Tek simülasyon, üç senaryo aynı anda: slot, adet, aralık. Açık model, tür başına `loadtest.rate` (varsayılan 5/s):
30 s artış, 120 s sabit. Her kullanıcı tutar, rezervasyonu açar, kartla öder, onayı sorgular. Birimler çakışmasın,
ret olmasın:

* Slot kullanıcıları 20 × 200 slotluk sahnenin kuyruğundan birer slot alır.
* Aralık kullanıcıları on odaya sırayla dağılır, her biri sıradaki saati alır.

Eşikler:

* Hata yok.
* Her istek p95 2 s.
* Ödeme ve onaya kadarki sorguların toplamı p95 3 s. Gatling grubun eşiğinde beklemeyi saymaz (ADR-0091).

`BookingFlowSimulation` kalır: bağlantı havuzunun ölçüsü (ADR-0073), tek tür.

### CI

* `build (e2e-tests)`: her PR'da derleme ve denetim (gradle-build.yml).
* `e2e`: imajlardan sonra, smoke'la paralel ayrı runner. Aynı compose (bütün servisler), `./gradlew e2eTest`, JUnit
  raporu artifact'te. Smoke tek akışı katman katman denetler, E2E türleri ve iptal yollarını; ikisi ayrı düşer.
* kind'da E2E yok: kind işi smoke ve kesinti testini koşar (ADR-0054). Aynı testler elle koşar,
  `-Pe2e.baseUrl=http://localhost:8080 -Pe2e.mailpitUrl=`.
* Gecelik `load-test.yml`'da `full-system` işi: CI'ın imajlarıyla (notification dahil) compose,
  `AllocationFlowSimulation`.

Build'in dokunduğu yerler: kökteki composite build, `infra/gradle/lock-all.sh` (on üç kilit), Dependabot'un dizinleri,
`dependency-graph.yml`, dependency-check (kökteki `dependencyCheckAll`).

### Sonuçlar

* İyi: üç tür ve dört yol birlikte, kullanıcının gördüğü yoldan; yerelde 12 test 16 s.
* İyi: hata okunur. Awaitility son yanıtı yazar, örneğin saga kapalıyken `PAYING`'de kalan rezervasyonun gövdesini.
* İyi: hedef ayardan; aynı testler kind'a karşı da koşar.
* Kötü: bir build daha (wrapper, kilit, Dependabot dizini).
* Kötü: E2E iki tutmanın aynı anda yarışını sınamaz; o yük testlerinin işi (ADR-0033, ADR-0037).
* Kötü: CI'da bir runner daha; compose açılışı (2-3 dk) smoke'la ikinci kez ödenir.

### AWS'de

* E2E aynı testler, hedef ortamın gateway'i (ALB ya da API Gateway) ve Cognito/Keycloak'ın token ucu. Test kullanıcıları
  yalnızca test ortamında. Bildirim denetimi `e2e.mailpitUrl` boş (SES'in sandbox'ı ayrı doğrulanır).
* Tam sistem yükü: Gatling Enterprise ya da ECS/Fargate'te koşan aynı simülasyon. EKS'te kind'ın yerine geçen ortamda,
  gecelik.

### Doğrulama

* `BookingJourneyE2eTest` yerel compose'da (bütün servisler): 12 test, 11 geçti, 1 atlandı (aralıkta etkinlik iptali),
  16 s. İlk koşuda bir test düştü: notification yeni açılmıştı ve önceki yük testinin binlerce olayını eritiyordu
  (yerel birikim, CI'da yok). İkinci koşu yeşil.
* Kır ve gör:

  | Deney | Sonuç |
  |---|---|
  | saga-service kapalı, düşen tutma senaryosu (üç tür) | 3/3 düştü: 30 s'de `PAYING`'de kaldı, son yanıt hata mesajında |
  | notification-service kapalı, mutlu yol (üç tür) | 3/3 düştü: e-postalar yok, rezervasyonun denetimleri geçti |
  | Aynısı `-Pe2e.mailpitUrl=` ile | 3/3 geçti (e-posta denetimi atlandı) |
  | Yanlış gateway adresi (`-Pe2e.baseUrl=http://localhost:8099`) | 11 s'de düştü: "istek gönderilemedi (sistem açık mı? ...)" ve ayarlar |

* `AllocationFlowSimulation`, yerel compose (16 CPU, Docker Desktop VM 15,5 GiB), tür başına 3/s:

  | Sistem | İstek | Hata | İstek p95 | Ödeme ve onay, isteklerin toplamı p95 |
  |---|---|---|---|---|
  | Bütün servisler (LGTM, Collector, ClickHouse, reporting, notification dahil) | 8409 | 1 | 0,8–1,7 s | 6,5–6,9 s |
  | LGTM, Collector, ClickHouse ve reporting kapalı | 5068 | 0 | 23–35 ms | 42–44 ms |
  | ClickHouse ve reporting açık, LGTM ve Collector kapalı | 5037 | 22 | 27–45 ms | 60–73 ms |

  Yerelde darboğaz sistemin kendisi değil, dizüstündeki VM'in CPU'su. Gözlem yığını açıkken Redis bile CPU bekledi
  ("Event loop cycle off-CPU"). Hataların hepsi `PrematureCloseException`: bir kullanıcının ilk isteği (yeni
  bağlantı) 30 s sonra kapandı ve gateway'in erişim logunda böyle bir istek yok. Docker Desktop'ın localhost
  yönlendirmesi, sistemin yolu değil. Tür başına 5/s'lik ilk koşu Redis konteyneri yeniden yaratıldıktan hemen sonra
  başladı (bağlantı reddi, Redis devresi açık): geçersiz, tabloya girmedi. Eşiklerin ölçüsü gecelik CI koşusu (Linux
  runner, Docker Desktop yok).
* `actionlint` (ci.yml, load-test.yml, dependency-graph.yml) temiz.
* OpenAPI değişmedi, göçlere dokunulmadı.

## Seçeneklerin Artı ve Eksileri

### JUnit testleri ayrı bir Gradle build'inde (seçilen)

* İyi: JUnit raporu, parametreli testler (tür başına), AssertJ'in okunur hataları, Awaitility.
* İyi: servislerle aynı kalite kapıları (Error Prone, NullAway, Spotless, kilit).
* Kötü: bir build daha.

### Smoke'u büyütmek (bash, curl, jq)

* İyi: araç yok, zaten çalışıyor.
* Kötü: üç tür × dört yol bash'te okunmaz hale gelir. Parametreli test yok, rapor yok.
* Kötü: smoke'un işi başka: tek akışın her katmanı. İkisi aynı dosyada iki şeyi birden yapar.

### Test sistemi kendisi açar (Testcontainers `ComposeContainer`)

* İyi: tek komut, yerelde sistem gerekmez.
* Kötü: açılış (2-3 dk) ve onun hataları testin içine girer. Aynı testler kind'a karşı koşmaz.
* Kötü: CI imajları zaten yükleyip compose'u açıyor; iki kez açmak.

### REST Assured ya da Karate

* İyi: REST Assured'ın akıcı API'si, Karate'nin Gherkin benzeri dili.
* Kötü: yeni bağımlılık ya da dil. JDK'nın `HttpClient`'ı, Jackson ve AssertJ yetiyor. Karate'de Java'nın tipleri yok
  (sealed `Allocation` gibi).

### Playwright (tarayıcıdan)

* Kötü: ön yüz yok. step-17.6'nın (#73) işi; orada bu testlerin yolu tarayıcıdan tekrar edilir.

## Ek Bilgiler

* [JUnit: JVM Test Suite plugin](https://docs.gradle.org/current/userguide/jvm_test_suite_plugin.html)
* [Java `HttpClient`](https://docs.oracle.com/en/java/javase/25/docs/api/java.net.http/java/net/http/HttpClient.html)
* [Awaitility](https://github.com/awaitility/awaitility/wiki/Usage)
* [Testcontainers: Docker Compose](https://java.testcontainers.org/modules/docker_compose/)
* [Gatling: Assertions](https://docs.gatling.io/concepts/assertions/)
* [Martin Fowler: The Practical Test Pyramid](https://martinfowler.com/articles/practical-test-pyramid.html)
* [ADR-0049](0049-konteyner-imaji-trivy-smoke.md): smoke.
* [ADR-0033](0033-yuk-testi-gatling.md): yük testi, gecelik koşu.
* [ADR-0073](0073-baglanti-ve-istemci-ayarlari.md): `BookingFlowSimulation`.
* [ADR-0076](0076-saga-orkestrasyon.md): saga'nın telafisi.
* [ADR-0091](0091-uctan-uca-tazelik-ve-rapor-yuk-testi.md): Gatling'in grup eşiği.
* [ADR-0092](0092-sure-asimi-tarama-isi.md): süre aşımı.
