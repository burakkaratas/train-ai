# step-14.14: Uçtan uca tazelik testi ve rapor yük testi

**Konu:** "booking'e yaz, raporda N saniye içinde gör" sorusunun ölçülmüş cevabı. Rezervasyon onaylandıktan sonra
sağlayıcının raporunda kaç saniyede göründüğünü bir betik ölçer: okuma modeli (önbelleksiz) ve sağlayıcının ekranı
(önbellekle) ayrı. Rapor uç noktası yük altında gateway üzerinden Gatling'le sınanır. İkisi de gecelik, eşikli.
**ADR:** [ADR-0091](../adr/0091-uctan-uca-tazelik-ve-rapor-yuk-testi.md). **Issue:** #37. **Önceki:**
[step-14.12](step-14.12.md). **Sonraki:** step-15.

## Bu adımda ne yaptık?

Önce tarama:

* **Var olan:**
  * `ReportCacheSimulation` (ADR-0085): isabet ve ıskalama eşikleriyle, elle ve doğrudan servise koşuluyordu.
  * Smoke rezervasyonun raporda göründüğünü 60 s bekleyerek sınıyor. Süre ölçmüyor.
  * Yazma anındaki gecikme histogramı ve `ReadModelStale` uyarısı (ADR-0087). Önbelleği ve sorguyu görmüyor.
  * Gecelik `load-test.yml` (ADR-0033): yalnızca inventory'nin yarışları, `bootRun` ile.

  Simülasyon değişmeden kullanıldı; gecelik iş genişletildi.
* **Eksik olan:**
  * Onaydan raporda görünmeye geçen sürenin ölçüsü ve eşiği.
  * Rapor yük testinin gateway üzerinden ve CI'da koşusu.
  * Gecede servislerin imajlarıyla açılmış sistem.

```text
freshness.sh ── tut → rezervasyon → öde ──► gateway ──► inventory, booking, payment, saga ──► CONFIRMED (updatedAt = t0)
     │                                                         │ outbox → Kafka
     │                                                         ▼
     ├── okuma modeli: her 0,5 s, anahtar her sorguda başka ──► reporting-service ──► ClickHouse      (p95 ≤ 10 s)
     └── sağlayıcının ekranı: her 1 s, aynı sorgu ─────────────► reporting-service ──► Redis (30 s)   (p95 ≤ 60 s)

Gatling ReportCacheSimulation ──► gateway ──► reporting-service   isabet p95 ≤ 100 ms, ıskalama p95 ≤ 1000 ms, hata yok
```

Yapılanlar:

* `infra/smoke/freshness.sh`:
  * `COUNT` (20) rezervasyon aynı anda açılır ve ödenir.
  * Başlangıç raporun satırındaki `updatedAt`: onay olayının anı, sunucunun saati.
  * İki ortak sorgucu: okuma modeli (pencerenin sonu milisaniyeyle kayar, önbellek atlanır) ve sağlayıcının ekranı
    (sorgu ödemeden önce başlar, aynı anahtar).
  * p50, p95, en kötü değer tabloda, CI'da iş özetinde. p95 hedefin üstündeyse, bir rezervasyon görünmezse ya da bir sorgu
    düşerse 1.
  * Çıkışta arka plandaki sorgucular durdurulur.
* `.github/workflows/load-test.yml`:
  * `image`: ölçülen yolun altı servisinin imajı (matris), artifact bir gün.
  * `read-model`: imajlar yüklenir, sistem compose ile açılır, `freshness.sh`, sonra Gatling gateway üzerinden. Gatling'in
    raporları 14 gün; düşünce compose'un logları da.
  * `read-model`'de gateway'in istek sınırı yükseltilir: tek sağlayıcı saniyede 100 istek atar.
* ADR-0091; ADR-0085 ve ADR-0087'ye güncelleme notu.

API ve göç değişmedi: oasdiff ve göç değişmezliği denetimi boş.

## Öğrenilecekler

### Gatling'in grup eşiği beklemeyi saymaz

İlk fikir tazeliği Gatling'de yazmaktı: "öde, sonra görünene dek sorgula" bir grup, eşiği grubun p95'ine. Bir deneme
simülasyonu 2 s bekleyen bir grubu ölçtü: 54 ms ve 61 ms. "p95 < 1000" iki kez de geçti.
`gatling.charting.useGroupDurationMetric = true` eşiği değiştirmedi. Gatling'in belgesi de söylüyor: grubun eşiği
"cumulated response time", yani isteklerin süresinin toplamı, beklemeler dışarıda. "N saniyede görünür" bir süre; isteğin
süresi değil. Bu yüzden betik.

### Başlangıç sunucudan

İlk sürüm başlangıcı istemcide aldı: ödeme yanıtından sonra onay sorgulanıyor, CONFIRMED görülen an t0. Sonuç iki tepeli
çıktı (0 ve ~27 s). Windows'ta 60 eş zamanlı bash döngüsü curl ve jq açmakta gecikti; t0 geç, ölçü kısa. Raporun satırı
`updatedAt`'i zaten taşıyor (booking'in onay olayının anı). Saat aynı makinede, başlangıç oradan. Ölçünün sonu hâlâ
istemcide, bu yüzden değer yukarıdan sınır.

### Ölçüm sistemi yüklememeli

İkinci sürümde her rezervasyonun kendi sorgucusu vardı: 20 × saniyede 4 önbelleksiz sorgu. `reporting_ro`'nun kotası
(dakikada 1200, ADR-0079) doldu, sistem yavaşladı: okuma modeli 17–43 s, önbellekli ekrandan yavaş. İki ortak sorgucu
(saniyede üç sorgu) aynı bilgiyi verir.

### Önbellek ekranın gecikmesinin çoğu

Okuma modeli p95 ~4 s. Sağlayıcının ekranı ~30 s: önbelleğin süresi. Ekranın sorgusu ödemeden önce başlamalı. Sonra
başlarsa önbellekte eski sayfa yoktur, ölçü 0 çıkar (ilk sürümde öyle oldu).

### Arka plan işleri çıkışta kalır

Düşen bir koşunun sorgucuları arkada kaldı ve bir sonraki ölçümü 16,6 s'ye çıkardı. Çıkışta (`trap ... EXIT`) işler
durdurulur. Tuzak: `trap`'in son komutu betiğin çıkış kodunu değiştirebilir. İş kalmamışken `kill $(jobs -p)` 2 döndü
(kır ve gör 7); kod `trap`'in başında saklanır ve onunla çıkılır.

## Kendin dene

```bash
# Sistem (her serviste ./gradlew bootBuildImage). Gatling için gateway'in istek sınırı yükseltilir.
export RESERVATION_RATELIMIT_POLICIES_API_LIMIT=1000000
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait

# Tazelik (varsayılan 20 rezervasyon, hedefler 10 s ve 60 s)
infra/smoke/freshness.sh
COUNT=5 STORE_P95_SECONDS=1 infra/smoke/freshness.sh; echo $?   # sıkı hedef: 1

# Rapor yükü, gateway üzerinden
(cd infra/load-tests && ./gradlew gatlingRun --simulation com.reservation.loadtest.reporting.ReportCacheSimulation \
  -Ploadtest.baseUrl=http://localhost:8080)

# Gecelik işi elle
gh workflow run load-test.yml
```

## Kır ve gör

Her deney bir şeyi bozdu, betiği ya da simülasyonu koştu, geri aldı. Yerel compose, bu adımın imajları.

1. **Önbellek 120 s** (`REPORTING_CACHE_TTL=120s`, `TIMEOUT_SECONDS=180`). Ekranın p95'i 119,4 s; betik düştü. Okuma
   modeli etkilenmedi (4,2 s): iki ölçü ayrı oldukları için hangisinin gerilediği görünüyor.
2. **reporting-service 15 s duraklatıldı** (`docker pause`, koşu sırasında). Rapor API'si 502 (`PLT-API-0001`); betik düştü:
   "okuma modelinin sorgucusu düştü".
3. **Kafka 15 s duraklatıldı** (koşunun 6. saniyesinde). Betik geçti: okuma modeli 3,5 s, ekran 28,6 s. Akışlar
   duraklatmadan önce bitmişti; onay da Kafka ve saga'dan geçtiği için başlangıç (sunucunun onay anı) onaydan önceki
   gecikmeyi saymaz. Bulgu: ölçü yalnızca okuma modelinin yolu, tasarlandığı gibi.
4. **Redis durduruldu** (Gatling sırasında). 3351 istekten 2701'i düştü: önce `QUOTA_EXCEEDED` ile 500 (124; önbellek
   olmayınca bütün istekler ClickHouse'a gidip kotayı doldurdu), sonra devre kesicinin 503'ü. Gatling 1 ile çıktı.
5. **Başka sağlayıcının token'ı** (raporu zeynep okudu). `COUNT=5`, `TIMEOUT_SECONDS=20`: "10 ölçü 20 saniyede
   görünmedi"; betik düştü. Kapsam (ADR-0084) uçtan uca da geçerli.
6. **Gateway'in varsayılan sınırı** (600). 601 istek geçti, 2750'si 429; Gatling 1 ile çıktı. Gecelik işte sınırın
   yükseltilmesi bu yüzden.
7. **Hedef ölçünün altında** (`COUNT=5 STORE_P95_SECONDS=1`). Okuma modeli p95 1,3 s; "p95 hedefi aşıldı", çıkış 1.
   İlk denemede çıkış kodu 2'ydi: `trap`'teki `kill $(jobs -p)` iş kalmamışken argümansız çalışıp 2 dönüyor ve betiğin
   kodunun yerine geçiyordu. Başarılı bir koşu da 0 dışında çıkabilirdi. `trap` artık kodu saklayıp onunla çıkıyor;
   hedefli ve hedefsiz koşu 1 ve 0.

Taban: değişikliksiz `freshness.sh` geçti: okuma modeli p95 3,8 s ve 3,9 s, ekran 29,5 s ve 29,8 s; `trap` düzeltmesinden
sonra 4,2 s ve 29,1 s, çıkış 0.
`ReportCacheSimulation` geçti (3351 istek, 0 hata, isabet p95 16 ms, ıskalama p95 40 ms). `actionlint` temiz. Gecelik iş
CI'da elle tetiklendi ve geçti: okuma modeli p95 0,9 s, ekran 24,0 s; Gatling 0 hata, isabet p95 14 ms, ıskalama 59 ms. Sonuç
6 kırdı, 1 bulgu (3).
