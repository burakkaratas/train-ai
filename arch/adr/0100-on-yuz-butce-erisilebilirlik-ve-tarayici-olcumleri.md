---
status: "accepted"
date: 2026-12-28
decision-makers: [proje ekibi]
---

# Ön yüzün kalite kapıları: ilk yük JS bütçesi ve LCP eşiği, WCAG 2.2 AA her ekranda, tarayıcı testleri kind'da da; Web Vitals ve hatalar web-bff üzerinden

## Bağlam ve Problem

Ön yüzün ekranları bitti (ADR-0097, ADR-0098, ADR-0099). step-17.6 (#73) onları koruyan denetimleri ister. Tarama kapsamın bir
kısmının önceki adımlarda yapıldığını gösterdi: web-bff'in Helm chart'ı, Envoy rotası, smoke adımı, compose'da Playwright ve
axe (step-17.2…17.5). Eksik olanlar ve taramada bulunanlar:

* JavaScript'in boyutunu denetleyen bir şey yok. Üstelik web-bff dosyaları **sıkıştırmadan** veriyordu: ilk yükte müşteriye 491 kB
  JS iniyordu (gzip ile 153 kB).
* axe'ın WCAG 2.2 kuralı (hedef boyutu) varsayılanda kapalı; hiç koşmamış. Sekme başlığı hiçbir sayfada değişmiyor, `<html lang>`
  arayüz İngilizceyken de `tr`, sayfa değişince klavye odağı kayboluyordu. axe bu üçünü söylemedi.
* Tarayıcı testleri yalnızca compose'da; Envoy'un arkasında hiç koşmadı. CI'daki ilk koşu
  sebebini gösterdi: web uygulaması kind'da step-17.2'den beri çalışmıyordu (aşağıda).
* Tarayıcıda ne olduğu (yavaşlık, JavaScript hatası) sunucudan görünmüyor.

## Karar Etkenleri

* Kapı kararlı olmalı: aynı kod bir koşuda geçip ötekinde düşmemeli.
* Tarayıcıya eklenen her şey ilk yükü büyütür; ölçüm aracının kendisi de.
* Collector dışarı açılmaz; güvenilmeyen girdi metrikte seri patlatamaz (ADR-0062), kimlik loga sızmaz (ADR-0060).
* Sözleşme bozulmaz: iptalin `If-Match`'i güçlü `ETag` ister (ADR-0074); sıkıştırma ona dokunmamalı.

## Değerlendirilen Seçenekler

JS bütçesi: **`index.html`'in yüklediği dosyaları ölçen 40 satırlık betik** (seçildi); `size-limit` (ADR-0095'in ilk tercihi); Vite'in
`chunkSizeWarningLimit` ayarı.

İlk yükü küçültmek: **gzip** (seçildi); rota başına kod bölme; derlemede brotli dosyaları üretmek.

Lighthouse kapısı: **ortanca LCP ve en kötü CLS** (seçildi); performans puanı; Lighthouse CI sunucusu.

Web uygulamasının kind'daki yeri: **Gateway'de kendi dinleyicisi, 8088** (seçildi); `/api`'yi çereze bakıp yönlendirmek; ayrı host
adı (`app.localhost`).

Tarayıcı ölçümleri: **`web-vitals` + web-bff'te bir uç** (seçildi); OpenTelemetry'nin tarayıcı SDK'sı; dış hizmet (ör. Sentry).

Sorulmadı, önerilen seçildi.

## Karar

### İlk yük

* web-bff HTML, CSS, JS ve SVG'yi gzip'ler (`server.compression`). API'nin JSON'u listede yok:
  yanıtlar küçük, bu adımın konusu ilk yük. İleride eklenirse `If-Match` bozulmaz: Tomcat güçlü `ETag` taşıyan yanıtı hiç
  sıkıştırmaz (`CompressionConfig`; deneyle doğrulandı).
* `web/js-budget.mjs` derlenen `index.html`'in yüklediği JS'i gzip ile ölçer: müşteri 165 kB, sağlayıcı 161 kB. Bugün 157,2 ve
  155,3 kB. CI'ın `web` işi aşımda düşer, tablo iş özetinde.
* Rotalar bölünmedi. Denendi: müşterinin ilk yükü 153 kB'tan 150 kB'a indi. Kazanç %2; karşılığında her sayfa geçişine bir istek ve
  yeni sürümde bulunamayan parça sorunu gelir. Ağırlık sayfalarda değil kütüphanelerde.
* Önbellek başlıkları zaten doğruydu (ADR-0096): `assets/*` bir yıl ve `immutable`, `index.html` `no-cache`. İkincisine test eklendi.

### Lighthouse

* Girişli ilk ekran, telefon, yavaş 4G ve 4 kat yavaş işlemci benzetimi; üç koşu. Ortanca LCP en çok 3,2 s, en kötü CLS en çok 0,1,
  erişilebilirlik puanı 100. Performans puanı rapora yazılır, kapı değildir.
* Puan işlemci süresine (TBT) bağlı ve makineden makineye oynar. Ölçüm: sıkıştırılmamış sürüm müşteri uygulamasında ortanca 85 puan
  aldı, sıkıştırılmış olan 84. LCP ikisini ayırdı: 3,8 s ve 2,6 s.
* CI'daki ilk koşu ekranların kaydığını gösterdi: CLS sağlayıcıda 0,24, müşteride üç koşunun birinde 0,34. Bölümler ayrı isteklerle
  geliyor, üstteki geç gelince alttakini itiyordu. Artık istekler yine birlikte gider, bölümler yukarıdan aşağı sırayla görünür.
  Bedel: hızlı gelen alt bölüm üsttekini bekler.
* Yalnızca compose'da koşar; kind'da bütün küme aynı makineyi paylaşır.

### Erişilebilirlik

* axe her ekranda WCAG 2.0'dan 2.2 AA'ya kadar etiketlerle ve iyi uygulamalarla. Bir test on iki ekranı gezer; her birinde başlık,
  axe ve 320 px genişlikte yana kaymama (WCAG 1.4.10) denetlenir. Geniş tablolar kendi içinde kayar.
* Hedef boyutunda axe'ın "gözden geçir" sonucu da ihlal sayılır: ok tuşlarıyla gezilen ızgarada küçük düğmeye ihlal demiyor.
* `usePageTitle` her sayfada; `AppShell` `<html lang>`'ı arayüzün diliyle eşitler ve yol değişince odağı `main`'e taşır. Süzgeçler
  (`?q=`) yol değildir, yazarken odak kaymaz.
* Klavye testi: ara, etkinliği aç, yer seç, tut, öde, iptal et. Yalnızca Tab, Enter ve boşluk; varılan her öğede odak göstergesi
  aranır.

### Tarayıcı ölçümleri

* `packages/telemetry`: LCP, INP, CLS, FCP, TTFB sayfa gizlenirken tek istekte; yakalanmamış hatalar olduğu anda, aynı hata bir kez,
  sayfa başına en çok on. İstek `keepalive`'lı `fetch`: `sendBeacon` CSRF başlığı taşıyamaz. API istemcisi kullanılmaz, onun 401 kuralı
  sayfayı yeniden yükler.
* `POST /api/telemetry` (web-bff, 204): oturum ve CSRF ister. Ölçüm adları kapalı küme, metinler sınırlı, sayfa adresi değil rota
  kalıbı (`/bookings/$bookingId`).
* Metrikler `reservation.web.vital.duration` (saniye), `reservation.web.layout_shift`, `reservation.web.errors`; öznitelik yalnızca
  `web.app` ve `web.vital`. Web Vitals eşikleri kova sınırı. Hatanın kendisi logda (`event.action=web.error`). Pano:
  "Reservation: ön yüz".
* İz web-bff'te başlar ve servislere uzanır (ADR-0056'nın enstrümantasyonu). Ekrandaki `traceId`'nin üç serviste de göründüğü
  artık testte. Tarayıcı span üretmez.

### CI

* `web`: JS bütçesi. `e2e` (compose): Playwright, ardından Lighthouse. `kubernetes` (kind): aynı Playwright testleri Envoy'un arkasında,
  smoke ile kesinti testi arasında.

### Web'in kendi dinleyicisi (kind)

* Web uygulaması ve API 8080'i paylaşıyordu. Envoy en uzun öneki seçtiği için sayfanın `/api` isteği web-bff'e değil doğrudan
  api-gateway'e gidiyordu; o oturum çerezini tanımaz, yanıt 401. Smoke görmedi: girişsiz `/api/me`'ye iki servis de 401 verir.
* Artık Gateway'de `web` dinleyicisi var: 8088, compose'daki adres. Keycloak'ın dönüş adresi zaten kayıtlıydı. 8080'de `/` artık
  sayfa vermez.
* Smoke `/api/me` yanıtında `XSRF-TOKEN` çerezini arar: onu yalnızca web-bff yazar.
* Bedel: port eşlemesi kümenin kuruluşunda belirlenir, var olan yerel küme sonraki `terraform apply`'da yeniden kurulur.

### AWS'de

* Web uygulaması ve API ayrı host adları alır; aynı host'ta `/api` iki sahipli olur.
* Statik dosyalar CloudFront'a taşınırsa sıkıştırma da orada (gzip ve brotli); web-bff'in ayarı zararsız kalır. ALB yanıtı sıkıştırmaz.
* `/api/telemetry` web-bff'e gider; CloudFront'ta önbelleğe alınmaz.

### Sonuçlar

* İyi, çünkü ilk yükte inen JS üçte birine indi (491 → 157 kB) ve büyümesi artık CI'da görünür.
* İyi, çünkü erişilebilirlik bütün ekranlarda ve axe'ın görmediği yerlerde de denetleniyor.
* Kötü, çünkü ölçüm kodu müşteriye ~4 kB (gzip) ekledi.
* Kötü, çünkü giriş yapmış bir kullanıcı uydurma ölçüm ve hata gönderebilir. Kabul: değerler sınırlı, seri sayısı sabit; bu uç
  gateway'den geçmediği için istek sınırı (ADR-0077) onu kapsamaz.
* Kötü, çünkü kaynak haritası yayımlanmıyor: hatanın yığını küçültülmüş dosyanın satırını gösterir.
* Kötü, çünkü `kubernetes` işi uzar.
* İzlenen: müşterinin ortanca LCP'si CI'da bir koşuda 2,6 s, sonrakinde 3,0 s; sınıra (3,2 s) payı dar.
* İzlenen: INP laboratuvarda ölçülemez, gerçek değer yalnızca panoda.

## Seçeneklerin Artıları ve Eksileri

* **`size-limit`:** olgun, PR'a yorum yazabiliyor. Dosyayı ada göre seçer; adı özetli dosyada kalıp ister ve yeni bir ilk yük parçasını
  kaçırabilir. `index.html`'i okumak neyin yüklendiğini tarayıcı gibi bulur. ADR-0095'teki tercih bu nedenle değişti.
* **Brotli dosyaları:** ~%15 daha küçük olurdu; derlemeye ve kaynak çözücüye ek parça ister. CloudFront bunu bedavaya yapacak.
* **OpenTelemetry tarayıcı SDK'sı:** tarayıcıda başlayan iz verir. Tarayıcı desteği deneysel; Collector'ı ya da bir vekili dışarı açmak
  ister; ilk yükü büyütür.
* **Çereze bakan yönlendirme:** adres değişmezdi; ama kural `Cookie` başlığında düzenli ifade ister ve girişsiz istek yine yanlış
  servise gider.
* **`app.localhost`:** üretime en yakın olanı. Her işletim sistemi ve araç bu adı çözmez, Keycloak'a yeni dönüş adresi ister.
* **Dış hizmet:** hata gruplama ve kaynak haritası hazır gelir; kullanıcı verisi dışarı çıkar, hesap ve ücret ister.

## Doğrulama

| Denetim | Sonuç |
|---|---|
| web-bff | `check` yeşil: gzip'li betik, gzip istenirken bozulmayan güçlü `ETag`, telemetri ucu (CSRF'siz 403, sınır dışı 400), kovalar |
| Vitest | `telemetry` 5, müşteri 40 (+3), sağlayıcı 22 (+1), diğerleri değişmedi |
| Yerel tarayıcı | sahte arka uçla: 12 ekran axe 0 ve 320 px, klavye akışı, Lighthouse |
| Bulunan ve düzeltilen | sıkıştırma, sayfa başlığı, belge dili, odak, 320 px'te taşan zaman ızgarası (629 px) |
| CI `4b375d9` (koşu 52301746169) | Yeşil: Playwright 20/20 compose'da ve kind'da, Lighthouse, smoke, kesinti testi, Sonar kapısı. Ortanca LCP müşteri 3,0 s, sağlayıcı 2,6 s; CLS altı koşuda da 0 |

## Daha Fazla Bilgi

* [Web Vitals eşikleri](https://web.dev/articles/vitals), [`web-vitals`](https://github.com/GoogleChrome/web-vitals)
* [Lighthouse puanlaması ve değişkenlik](https://developer.chrome.com/docs/lighthouse/performance/performance-scoring)
* [WCAG 2.2](https://www.w3.org/TR/WCAG22/), [axe kuralları](https://github.com/dequelabs/axe-core/blob/develop/doc/rule-descriptions.md)
* [Tomcat HTTP bağlayıcısı: compression](https://tomcat.apache.org/tomcat-11.0-doc/config/http.html)
* Adım: [step-17.6](../steps/step-17.6.md); önceki kararlar: [ADR-0095](0095-web-on-yuzu-react-ve-bff.md),
  [ADR-0096](0096-web-bff-ve-on-yuz-calisma-alani.md)
