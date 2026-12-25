# step-16: Uçtan uca testler ve tam sistem yük testi

**Konu:** Sistemin tamamı birlikte, kullanıcının yolundan sınanıyor. Üç ayırma türü (slot, adet, aralık) için mutlu yol
ve iptal senaryoları, imajlarla açılmış sistemde, gateway üzerinden. Üç tür aynı anda tek bir Gatling simülasyonunda
yükleniyor. CI'a smoke'un yanında bir e2e aşaması ekleniyor. **ADR:**
[ADR-0093](../adr/0093-uctan-uca-testler-ve-tam-sistem-yuk-testi.md). **Issue:** #15. **Önceki:**
[step-14.14](step-14.14.md). **Sonraki:** step-15 (üyelik, #47), step-17 (ön yüz).

Yol haritasında bu satır `step-13` diye duruyordu. Issue'nun adı `step-16`; satır `step-16` bölümüne taşındı.

## Bu adımda ne yaptık?

Önce tarama:

* **Var olan:**
  * Smoke (ADR-0049): imajlarla açılmış sistemde tek akış. Adet türünde rezervasyon, ret, ödeme; iz, log, metrik,
    rapor ve pano katman katman. CI'da compose'da ve kind'da.
  * Gatling: tutma yarışları (`SameSlotHoldSimulation`, `SameRangeHoldSimulation`, `SameQuantityHoldSimulation`), adet
    türünün akışı (`BookingFlowSimulation`, bağlantı havuzunun ölçüsü), rapor (`ReportCacheSimulation`), sürüm geçişi
    (`SteadyTrafficSimulation`). Gecelik `load-test.yml`.
  * İptalin parçaları servislerde: tutmanın bırakılması (inventory), saga'nın telafisi (`SagaFlowIT`), etkinliğin
    iptali (inventory).

  Smoke ve var olan simülasyonlar değişmedi.
* **Eksik olan:**
  * Slot ve aralık türlerinin uçtan uca akışı.
  * İptal yollarının uçtan uca hali.
  * Üç türün aynı anda yükü.
  * CI'da E2E aşaması.

```text
infra/e2e-tests (JUnit)                          infra/load-tests (Gatling)
BookingJourneyE2eTest × {SLOT, QUANTITY, RANGE}  AllocationFlowSimulation: slot ┐
  mutlu yol, vazgeçen, düşen tutma, etkinlik iptali                     adet ├─ aynı anda, tür başına N/s
        │                                                             aralık ┘
        ▼                                                                │
     gateway ──► inventory, booking, payment, saga ──► Kafka, outbox ──► notification (Mailpit), reporting
        ▲
   Keycloak (token)
```

Yeni ve değişen parçalar:

* **`infra/e2e-tests`:** yeni bağımsız Gradle build'i. Convention plugin `reservation.e2e-test` (build-logic):
  Spotless, Checkstyle, Error Prone ve NullAway, kilit, dependency-check. JVM test süiti `e2eTest`; `check` yalnızca
  derler.
  * `Gateway`: JDK `HttpClient`, `Accept-Language: tr`, parola akışıyla token.
  * `Response`: hata mesajında istek, durum ve gövde.
  * `Allocation`: sealed arayüz, üç record. Sağlayıcının kaynağını ve etkinliğini hazırlar, tutar, bırakır, birimin
    halini okur.
  * `Mailpit`: rezervasyonun e-postalarının konuları.
  * `BookingJourneyE2eTest`: dört senaryo, her biri `@EnumSource` ile üç türde.
* **`AllocationFlowSimulation`:** üç senaryo aynı anda. Slot kullanıcıları 4000 slotluk sahnenin kuyruğundan alır,
  aralık kullanıcıları on odaya sırayla dağılır: çakışma ve ret yok. Eşikler: hata yok, her istek p95 2 s, ödeme ve
  onaya kadarki sorgular p95 3 s. Ölçümden önce 60 s ısınma (`loadtest.warmUpSeconds`): aynı akış saniyede bir
  kullanıcıyla, istekler sessiz, raporda ve eşiklerde yok.
* **CI:** `build (e2e-tests)` ve `e2e` (imajlar, compose, `./gradlew e2eTest`, JUnit raporu artifact'te; smoke'la
  paralel). Gecelik `load-test.yml`'a `full-system`; imaj matrisine notification-service.
* **Build'in kayıtları:** kökteki composite build, `infra/gradle/lock-all.sh` (on üç kilit), Dependabot'un dizinleri,
  `dependency-graph.yml`. Katalogda JUnit, AssertJ, Awaitility, Jackson (sürümler Spring Boot BOM'undan).
* **Takip:** #78. Etkinlik iptali onaylı rezervasyonlara ulaşmıyor, müşterinin iptal ucu yok, aralık kaynağını kapatan
  uç yok.

## Öğrenilecekler

### Hedef ayardan, test sistemi açmaz

Testler sistemi kendileri açmıyor (Testcontainers `ComposeContainer` da olurdu). Hedef `-Pe2e.baseUrl` ile veriliyor.
Aynı testler compose'a, kind'a ve ileride bir test ortamına koşuyor. Açılışın süresi ve hataları da testin içine
girmiyor. CI zaten imajları yükleyip compose'u açıyor.

### Her test kendi dünyasını açar

Her test sağlayıcı olarak yeni bir kaynak ve etkinlik açıyor. Sıra önemsiz ve paralel koşabilirler. Başka bir testin
tuttuğu slot yüzünden düşmezler. Ortak bir "test verisi" kurulumu yok; olsaydı bir testin bozduğu veri öbürünü
düşürürdü.

### Senaryoyu tür tür değil, tür üstünden yazmak

`Allocation` sealed bir arayüz, `@EnumSource(Kind.class)` her senaryoyu üç türde koşuyor. Türün farkı (gövde, adres,
birimin hali) record'da. Senaryo bir kez yazılıyor. Aralık türünde etkinlik yok: `cancel` `false` dönüyor ve test
`assumeTrue` ile atlanıyor. Raporda "atlandı" görünüyor, sessizce geçmiyor.

### Bekleme süreli, son değer mesajda

Ödeme olaylarla ilerliyor (saga). Test 202'den sonra rezervasyonu Awaitility ile sorguluyor, en çok 30 s. Zaman aşımında
Awaitility son yanıtı yazıyor. `Response`'un `toString`'i istek, durum ve gövde; başlıklar mesajı boğuyordu, çıkarıldı.
Saga kapalıyken mesaj, `PAYING`'de kalan rezervasyonun gövdesi.

### Yerel yük testi dizüstünün ölçüsü

Aynı simülasyon, aynı oran: gözlem yığını açıkken istek p95 ~1 s, kapalıyken 25-35 ms. Fark sistemde değil, VM'in
CPU'sunda. Redis bile CPU bekledi. Yerel sayılar karşılaştırma için; eşiğin ölçüsü gecelik CI koşusu.

### Soğuk sistem ölçülen şey değil

Gecelik CI'da ilk koşu tür başına 5/s'te booking'in havuzunu doldurdu, 2/s'te hata yok ama ödeme ve onayın p95'i
3,7–4,1 s (eşik 3 s). Raporun zaman serisi anlattı: grubun p95'i ilk 15 s'de 11 s, 45. s'ye kadar 2 s'nin üstünde,
60. s'den sonra 250 ms'nin altında. Toplamın p95'i ilk 45 saniyenin esiri. Eşiği gevşetmek yanlış cevap olurdu:
sıcak sistem eşiğin onda birinde. Doğru cevap ölçümden önce ısınma: Gatling'in `silent()` isteği istatistiğe
girmez, `andThen` ölçümü ısınma bitince başlatır. Kalıcı ortamda da sistem trafik almadan önce ısınır (ADR-0051,
ADR-0067); yük testi onu taklit eder.

## Kendin dene

```bash
# Sistem (her serviste ./gradlew bootBuildImage). Yük testi için gateway'in istek sınırı yükseltilir.
export RESERVATION_RATELIMIT_POLICIES_API_LIMIT=1000000
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait

# Uçtan uca testler (12 test, biri atlanır), rapor build/reports/tests/e2eTest/index.html
(cd infra/e2e-tests && ./gradlew e2eTest)

# Tek senaryo, üç türde
(cd infra/e2e-tests && ./gradlew e2eTest --tests 'com.reservation.e2e.BookingJourneyE2eTest.aHoldLostBeforePaymentIsRefunded')

# kind'a karşı (Envoy 8080, Mailpit yok)
(cd infra/e2e-tests && ./gradlew e2eTest -Pe2e.baseUrl=http://localhost:8080 -Pe2e.mailpitUrl=)

# Tam sistem yükü (tür başına 5/s varsayılan; 60 s ısınma, -Ploadtest.warmUpSeconds=0 kapatır)
(cd infra/load-tests && ./gradlew gatlingRun --simulation com.reservation.loadtest.booking.AllocationFlowSimulation \
  -Ploadtest.rate=3)

# Gecelik işi elle
gh workflow run load-test.yml
```

## Kır ve gör

Her deney bir şeyi bozdu, testi koştu, geri aldı. Yerel compose, bu adımın kodu.

1. **saga-service durduruldu**, düşen tutma senaryosu (üç tür). 3/3 düştü. 30 s'de `PAYING`'de kaldı; hata mesajında
   son yanıt: `"status":"PAYING","paymentId":null`. Toplam 100 s. Saga yeniden açılınca bekleyen ödemeler sürdü.
2. **notification-service durduruldu**, mutlu yol (üç tür). 3/3 düştü: "could not find the following elements:
   Rezervasyonunuz alındı, Rezervasyonunuz onaylandı". Rezervasyonun ve inventory'nin denetimleri geçti: hata yalnızca
   bildirimin yolunda.
3. **Aynısı `-Pe2e.mailpitUrl=` ile.** 3/3 geçti. E-posta denetimi atlandı; kind'daki koşunun ayarı.
4. **Yanlış gateway adresi** (`-Pe2e.baseUrl=http://localhost:8099`). 11 s'de düştü: "istek gönderilemedi (sistem açık
   mı? E2eSettings[baseUrl=http://localhost:8099, ...])".
5. **Notification yeni açılmışken** (ilk koşu, kasıtsız). Bir test e-postayı 30 s'de bulamadı. Servis önceki yük
   testlerinin birikmiş binlerce olayını eritiyordu. Yerel bir durum: CI'da compose her seferinde boş açılıyor. İkinci
   koşu yeşil.
6. **Tam sistem yükü, gözlem yığını açık ve kapalı** (tür başına 3/s). Açıkken 8409 istek, 1 hata, istek p95 0,8-1,7 s,
   ödeme ve onay p95 6,5-6,9 s: eşik düştü. LGTM, Collector, ClickHouse ve reporting kapalıyken 5068 istek, 0 hata, p95
   23-35 ms, ödeme ve onay 42-44 ms. ClickHouse ve reporting açık, LGTM ve Collector kapalıyken 22 hata, p95 27-45 ms. Bütün
   hatalar `PrematureCloseException`: bir kullanıcının ilk isteği (yeni bağlantı) 30 s sonra kapandı. Gateway'in erişim
   logunda bu istekler yok: Docker Desktop'ın localhost yönlendirmesi.

Taban: değişikliksiz koşuda `BookingJourneyE2eTest` 12 test, 11 geçti, 1 atlandı, 16 s. `actionlint` temiz. Sonuç 4
kırdı, 2 bulgu (5, 6).

Gecelik `full-system` (4 çekirdekli runner, tür başına 2/s): ısınmasız üç koşu düştü (5/s'te havuz doldu; 2/s'te 110
adet 503, sonra 0 hata ama ödeme ve onay p95 3,7–4,1 s), ısınmalı koşu geçti: 3442 istek, 0 hata, istek p95 36 ms,
ödeme ve onay p95 42–45 ms. Aynı koşuda yarış işi sınırdaki eşikleriyle düştü (`slotu tut` 1649 ms, eşik 1500): #79.
CI (225c651) yeşil: 27 iş, `e2e` ve smoke paralel; ADR-0093 kabul edildi.
