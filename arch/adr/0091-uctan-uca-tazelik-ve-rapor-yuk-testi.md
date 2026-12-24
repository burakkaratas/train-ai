---
status: "proposed"
date: 2026-12-24
decision-makers: [proje ekibi]
---

# Uçtan uca tazelik ve rapor yük testi: onaydan rapora süre bir betikle ölçülür (okuma modeli ve sağlayıcının ekranı ayrı), rapor yükü var olan Gatling simülasyonuyla, ikisi de gecelik

## Bağlam ve Problem

Okuma modelinin tazelik hedefi 60 s (ADR-0078). Bugün iki yerden ölçülüyor, ikisi de parça parça:

* Yazma anındaki gecikme histogramı (ADR-0087). Olayın anından ClickHouse'a yazılmasına kadar geçen süre. Raporun
  önbelleğini (30 s, ADR-0085) ve kullanıcının sorgusunu görmez.
* Smoke, rezervasyonun raporda göründüğünü 60 s bekleyerek sınar. Süre ölçmez ve tek rezervasyonla yetinir.

"Booking'e yaz, raporda N saniye içinde gör" sorusunun cevabı yok. Rapor uç noktasının yük altındaki gecikmesi de
yalnızca elle ölçüldü (`ReportCacheSimulation`, ADR-0085). İkisi de CI'da değil.

Üç soru var:

1. Tazelik nereden nereye ve neyle ölçülür?
2. Önbellek ölçüye girer mi?
3. Hangi koşuda, hangi eşiklerle?

## Karar Etkenleri

* Ölçü kullanıcının gördüğü yoldan geçer: gateway, rapor API'si, token'daki sağlayıcı (ADR-0081, ADR-0084).
* Eşik gerçek bir süreye konur. Bekleme dahil, yalnızca isteklerin toplamı değil.
* Okuma modelinin gecikmesi ile önbelleğin payı ayrı görünür. Biri geriler, öteki değişmezse hangisi olduğu anlaşılır.
* PR'ları yavaşlatmaz; paylaşılan runner'da süre ölçümü gürültülüdür (load-test.yml'ın gerekçesi).
* Var olan araç kullanılır: smoke'un düzeni (bash, curl, jq), Gatling simülasyonu.

## Değerlendirilen Seçenekler

* Tazelik bir betikle (`infra/smoke/freshness.sh`), rapor yükü var olan Gatling simülasyonuyla, ikisi gecelik (seçilen).
* Tazelik de Gatling'de, grubun süresine eşik.
* Tazelik Prometheus'tan: yazma gecikmesinin histogramına CI'da eşik.
* Tazelik her PR'da, smoke'un içinde.

Soru kullanıcıya sorulmadı, önerilen seçildi (2026-12-24).

## Karar

Seçilen seçenek: "Tazelik bir betikle, rapor yükü var olan Gatling simülasyonuyla, ikisi gecelik". Gerekçe: Gatling'in
grup eşiği beklemeleri saymıyor (aşağıda). Betik süreyi doğrudan ölçer. Simülasyon zaten var ve ölçülmüş.

### Tazelik (`infra/smoke/freshness.sh`)

* Açılmış sistemde (compose ya da kind), gateway üzerinden. Smoke'un düzeni: bash, curl, jq, GNU date.
* `COUNT` (20) rezervasyon aynı anda açılır ve ödenir: tutma, rezervasyon, ödeme, CONFIRMED (saga, ADR-0076).
* Başlangıç sunucudan: raporun satırındaki `updatedAt`, yani booking'in onay olayının anı. İstemcinin onayı ne zaman fark
  ettiği ölçüye girmez. Saat aynı makinede (compose, kind).
* Bitiş: rezervasyonun sağlayıcının raporunda (`GET /api/v1/reports/bookings`, ADR-0081) CONFIRMED göründüğü sorgunun
  yanıtı. Sorgu aralığı ölçünün çözünürlüğü; ölçü yukarıdan sınırdır.
* İki ölçü, ikisi için birer ortak sorgucu:
  * **Okuma modeli.** Pencerenin sonu her sorguda milisaniyeyle kayar: anahtar her sorguda başka, rapor önbelleği
    (ADR-0085) atlanır. Yol: outbox, Kafka, reporting-service, ClickHouse (ADR-0082). Aralık 0,5 s, hedef p95 10 s.
  * **Sağlayıcının ekranı.** Aynı sorgu her saniye (sayfayı yenileyen kullanıcı). Sorgu ödemeden önce başlar: onaysız
    sayfa önbelleğe girer. Önbellek dahil en kötü durum, olayın yolu artı 30 s. Hedef p95 60 s, okuma modelinin tazelik
    hedefi (ADR-0078).
* Ortak sorgucu saniyede üç sorgu kadar yük yapar. Gateway'in sınırının (dakikada 600, ADR-0077) ve okuyucunun kotasının
  (dakikada 1200, ADR-0079) altında.
* Çıkış 1:
  * p95 hedefin üstünde;
  * bir rezervasyon `TIMEOUT_SECONDS` (120) içinde görünmedi;
  * bir sorgu ya da akış düştü.
* p50, p95 ve en kötü değer tabloda. CI'da `GITHUB_STEP_SUMMARY`'ye de yazılır.
* Çıkışta (hatada da) arka plandaki sorgucular durdurulur (`trap`), çıkış kodu korunur. Yoksa bir sonraki ölçümü
  yüklerler.

### Rapor yükü

* Var olan `ReportCacheSimulation` (ADR-0085), değişmeden:
  * sağlayıcının token'ıyla aynı rapora saniyede 100 istek (isabet);
  * saniyede 5 farklı anahtar (ıskalama).
* Eşikler simülasyonda: isabet p95 100 ms, ıskalama p95 1000 ms, hata yok.
* Fark: gece gateway üzerinden koşar (`-Ploadtest.baseUrl=http://localhost:8080`). Ölçü kimlik doğrulamayı, gateway'in
  filtrelerini ve servisin yolunu birlikte görür.

### Gecelik iş

* `load-test.yml`'a iki iş eklenir. Var olan `same-slot` işi değişmez.
* `image`:
  * Ölçülen yolun altı servisi için `bootBuildImage` (matris, paralel).
  * İmaj artifact olarak, bir gün.
  * CI'ın imajları kullanılmaz: artifact'leri bir gün yaşar ve gece başka bir commit'te koşulabilir.
* `read-model`:
  * İmajları yükler.
  * Sistemi `compose.yaml` ve `compose.apps.yaml` ile açar (bağımlılıklar compose'dan).
  * `freshness.sh`'yi, sonra Gatling'i koşar. Gatling tazelik düşse de koşar (`!cancelled()`).
  * Gatling'in raporları 14 gün saklanır; düşünce compose'un logları da.
* `read-model`'de gateway'in istek sınırı yükseltilir (`RESERVATION_RATELIMIT_POLICIES_API_LIMIT`). Tek sağlayıcı saniyede
  100 istek atar; ölçülen şey sınır değil, sınır ADR-0077'nin testlerinde.
* Her PR'da değil. Tazelik smoke'ta zaten sınanıyor (görünüyor mu, 60 s); burada süresi ve eşiği.

### Sonuçlar

* İyi: "booking'e yaz, raporda gör" sorusunun ölçülmüş bir cevabı ve eşiği var. Okuma modeli ile önbelleğin payı ayrı.
* İyi: başlangıç sunucunun saati. İstemcinin yavaşlığı (Windows'ta Git Bash'in curl ve jq açması) başlangıcı kaydırmaz.
* İyi: Kafka'nın ya da saga'nın onaydan önceki gecikmesi ölçüye girmez. Ölçü yalnızca okuma modelinin yolu. Onayın
  gecikmesi ADR-0076'nın konusu.
* Kötü: ölçünün sonu istemcide. Sorgu aralığı ve istemcinin hızı kadar geç ölçülür: değer yukarıdan sınır.
* Kötü: gece. Bir gerileme ertesi sabah görünür, PR'da görünmez.
* Kötü: altı imaj her gece yeniden üretilir: her biri yaklaşık 5 dakika, paralel. Runner dakikası harcar.
* Kötü: Gatling'in grup eşiği bu iş için kullanılamaz. Grup süresi beklemeleri saymıyor (aşağıda, Doğrulama).

### AWS'de

* Aynı betik ALB'nin adresine (`GATEWAY_URL`) ve Cognito ya da Keycloak'un token adresine (`TOKEN_URL`) karşı koşar.
  Eşikler aynı. Saat farkı için istemci ile sunucu NTP'li olmalı (Amazon Time Sync).
* Sürekli ölçüm için CloudWatch Synthetics canary: aynı akış birkaç dakikada bir, süre CloudWatch metriği, alarm p95'e.
  Gecelik iş o zaman yalnızca gerileme testi olarak kalır.
* Gatling simülasyonu EKS'teki gateway'e karşı. Kurumsal kullanımda Gatling Enterprise ya da kendi runner'ımız.
* ClickHouse Cloud'un kotası prod'da da okuyucuya göre: yük testi ayrı bir kullanıcıyla ya da prod dışı ortamda.

### Doğrulama

* Yerel compose; imajlar bu adımın commit'inden (altısı da `bootBuildImage` 0).
* `freshness.sh`, 20 rezervasyon, ardışık iki koşu (aynı tasarımın önceki iki koşusu da aynı aralıkta):

  | Ölçü | p50 | p95 | En kötü | Hedef (p95) |
  |---|---|---|---|---|
  | Okuma modeli (önbelleksiz) | 2,4 s / 2,3 s | 3,8 s / 3,9 s | 3,9 s / 4,2 s | 10 s |
  | Sağlayıcının ekranı (önbellekle) | ~26 s | 29,5 s / 29,8 s | ~30 s | 60 s |

  `trap` düzeltmesinden sonraki koşu: okuma modeli p95 4,2 s, ekran 29,1 s, çıkış 0. Ekranın p95'i önbelleğin süresine
  (30 s) yakın: önbellek ekranın gecikmesinin büyük kısmı.
* `ReportCacheSimulation`, gateway üzerinden: 3351 istek, 0 hata. İsabet p95 16 ms (eşik 100), ıskalama p95 40 ms
  (eşik 1000), genel p95 22 ms.
* Gatling'in grup eşiği denendi: 2 s bekleyen bir grubun süresi 54 ms ve 61 ms ölçüldü, "p95 < 1000" iki kez de geçti.
  `gatling.charting.useGroupDurationMetric = true` eşiği değiştirmedi. Belge: grubun eşiği cumulated response time.
* İlk tasarımlarda bulunanlar:
  * İstemcinin saatiyle başlangıç iki tepeli çıktı (0 ve ~27 s): 60 eş zamanlı bash döngüsü süreç açmakta gecikti.
  * Rezervasyon başına sorgucu (20 × saniyede 4) okuyucunun kotasını tüketti, sistemi yavaşlattı: okuma modeli 17–43 s,
    ekrandan yavaş.
  * Önceki koşudan kalan sorgucular bir ölçümü 16,6 s'ye çıkardı. `trap` ile düzeldi.
* Gecelik iş CI'da elle tetiklendi (`workflow_dispatch`, 003a683): bütün işler yeşil.
  * `freshness.sh`: okuma modeli p95 0,9 s, ekran p95 24,0 s (20 rezervasyon). p50 ile en kötü aynı: hızlı runner'da
    onaylar tek partide geldi, rezervasyonlar aynı sorguda göründü.
  * `ReportCacheSimulation`: 3351 istek, 0 hata; isabet p95 14 ms, ıskalama p95 59 ms.
* `actionlint` 1.7.12 `load-test.yml` için temiz.
* Kır ve gör: 7 deneyin 6'sı kırdı, Kafka'nın duraklatılması geçti (ölçü onaydan başlıyor, beklenen)
  ([step-14.14](../steps/step-14.14.md)). Bir deney betiğin çıkış kodunu düzeltti: `trap`'teki işsiz `kill` 2 dönüp kodu
  eziyordu.
* OpenAPI ve göçler değişmedi (oasdiff ve göç değişmezliği denetimi boş).

## Seçeneklerin Artı ve Eksileri

### Betik ve var olan Gatling simülasyonu, gecelik (seçilen)

* İyi, çünkü süre doğrudan ölçülür: onaydan raporda görünmeye.
* İyi, çünkü smoke'un araçları ve var olan simülasyon. Yeni bağımlılık yok.
* Kötü, çünkü bitiş istemcide ölçülür; değer yukarıdan sınır.

### Tazelik de Gatling'de, grubun süresine eşik

* İyi, çünkü tek araç ve Gatling'in raporu.
* Kötü, çünkü grup eşiği beklemeleri saymıyor (ölçüldü). "N saniyede görünür" Gatling'in eşiğiyle ifade edilemez;
  `asLongAs` ve oturum değişkeniyle yazılsa bile süre elle hesaplanır.

### Tazelik Prometheus'tan, yazma gecikmesinin histogramına eşik

* İyi, çünkü ölçü zaten var (ADR-0087), uyarısı da.
* Kötü, çünkü önbelleği ve kullanıcının sorgusunu görmez. Sağlayıcının ekranının 30 s'si hiç görünmez.

### Tazelik her PR'da, smoke'un içinde

* İyi, çünkü gerileme PR'da görünür.
* Kötü, çünkü paylaşılan runner'da süre gürültülü; eşik ya gevşek olur ya da PR'ları rastgele düşürür.
* Kötü, çünkü 20 rezervasyon ve 30 s'lik önbellek PR'ın süresine bir dakika ekler.

## Ek Bilgiler

* [Gatling: Assertions](https://docs.gatling.io/concepts/assertions/): grubun eşiği cumulated response time.
* [Gatling: yapılandırma](https://docs.gatling.io/reference/script/core/configuration/)
* [ADR-0078](0078-okuma-modeli-cqrs-rapor-katalogu.md): tazelik hedefi 60 s.
* [ADR-0081](0081-reporting-service-ve-rapor-kapsami.md): rapor API'si ve kapsamı.
* [ADR-0082](0082-okuma-modelinin-beslenmesi.md): okuma modelinin beslenmesi.
* [ADR-0085](0085-rapor-onbellegi-ve-sorgu-sinirlari.md): rapor önbelleği, `ReportCacheSimulation`.
* [ADR-0087](0087-okuma-modeli-tazelik-ve-mutabakat.md): yazma gecikmesinin histogramı ve uyarısı.
* [ADR-0077](0077-gateway-hiz-siniri-devre-kesici-sureler.md): gateway'in istek sınırı.
* [ADR-0079](0079-clickhouse-kullanicilari-ve-test.md): okuyucunun kotası.
* [ADR-0033](0033-yuk-testi-gatling.md): yük testinin gecelik koşusu.
