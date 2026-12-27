---
status: "accepted"
date: 2026-12-27
decision-makers: [proje ekibi]
---

# Müşteri ödemesi: tutma hemen rezervasyona döner ve sayfanın kaynağı odur, anahtar sonuç öğrenilene kadar aynı kalır, rezervasyon içeriğini (yer, adet, aralık) tekliften alıp saklar

## Bağlam ve Problem

step-17.3 müşteriyi tutmaya kadar getirdi (ADR-0097); tutma yalnızca ekranın belleğindeydi, sayfa yenilenince
kayboluyordu. Bu adım (step-17.4, #71) ödemeyi, sonucunu, Rezervasyonlarım'ı ve iptali ekler. Uçlar hazırdı: ödeme ve
iptal 202 döner, sonuç rezervasyondan okunur (ADR-0074, ADR-0094). Sorular:

* Tutma ve ödeme durumu tarayıcıda nerede durur?
* Çift tıklama, yeniden deneme ve kopan bağlantı nasıl tek ödeme kalır?
* Rezervasyonlarım ne gösterir? Rezervasyon yanıtında yer, adet ve saat yoktu; tutma ise satıştan sonra silinir.
* Sunucu "biraz sonra gel" derse (503 ya da 429, `Retry-After`) ekran ne yapar?

## Karar Etkenleri

* Para: aynı niyet iki kez ödenmez; sonucu belirsiz istek "olmadı" sayılmaz (ADR-0047).
* Sayfa kapanıp açılınca müşteri kaldığı yerden sürer.
* Bir bilginin tek sahibi olur; kopyalanan bilgi değişmeyen bilgi olmalı.
* Sözleşme kırılmaz; servisler ayrı ayrı yayına çıkar (canary, ADR-0068).

## Değerlendirilen Seçenekler

Durumun yeri: **"Ödemeye geç" rezervasyonu açar, sayfa `/bookings/{id}`** (seçildi); tutmayı `sessionStorage`'da
saklamak; ayrı bir ödeme sayfası ve durumu.

Anahtar: **bir deneme = bir anahtar, sonuç öğrenilene kadar** (seçildi); her istekte yeni anahtar; yalnızca düğmeyi
kapatmak.

İçerik: **tekliften alınır, rezervasyonda saklanır; ad ve saat inventory'den canlı okunur** (seçildi); her şeyi (ad ve saat
dahil) saklamak; ekranın tutmayı ya da satışı inventory'den okuması.

Sonucu bekleme: **ekrana bağlı sorgu (`refetchInterval`)** (seçildi); isteği atan düğmede `pollUntil`; sunucudan itme (SSE).

Sorulmadı, önerilen seçildi.

## Karar

### inventory-service ve booking-service

* inventory'nin teklifi içeriği de taşır: `slots` (bölüm, sıra, numara), `quantity` ya da `from`/`to`; türün alanı dolu.
* booking onu rezervasyon açılırken bir kez alır ve `booking.items` (`jsonb`, V13) sütununda saklar. Yanıtta türün kendi
  alanı: `slots`, `quantity`, `from`/`to`. Önceki rezervasyonlarda ve eski inventory sürümünün teklifinde boş; rezervasyon
  yine açılır, ekran satırı göstermez.
* Etkinliğin adı ve saati saklanmaz: etkinlik ertelenebilir (ADR-0094). Ekran `eventId` ya da `resourceId` ile okur.
* `GET /bookings?newestFirst=true`: yeniden eskiye, aynı imleçle. Varsayılan eski davranış. Yeni indeks yok:
  `(customer_id, id)` sondan okunur.

### Müşteri uygulaması

* "Ödemeye geç" `POST /bookings` atar ve `/bookings/{id}`'ye gider. Aynı tutmanın tekrarı aynı rezervasyonu döndüğü için
  (ADR-0046) bu istek anahtarsız yeniden denenebilir. Tutma `sessionStorage`'a yazılmaz.
* `/bookings/{id}` tek sayfa; ne gösterileceğini sunucudaki durum söyler: geri sayım ve ödeme formu, bekleme, sonuç, iptal,
  "Yeniden seç" (aynı bölüm ya da gün). Geri sayım dolunca rezervasyon yeniden okunur, `EXPIRED`'ı sunucu söyler.
* `Idempotency-Key` ilk basışta üretilir. Yanıt gelmediyse, 5xx, 429 ya da "aynı anahtar sürüyor" (`PLT-BUS-0005`)
  geldiyse sonraki deneme aynı anahtarı kullanır; kesin yanıttan (202, diğer 4xx) sonra yeni deneme yeni anahtar alır.
* `packages/api-client` `retry.ts`: 503 ve 429 sunucunun `Retry-After`'ı kadar beklenir (en çok 30 s); kaybolan yanıt
  yalnızca tekrarı zararsız yazmada 1, 2, 4 saniye sonra yeniden denenir. Çevrimdışıyken istek bekler, bağlanınca gider.
  Her durum ekranda söylenir.
* `PAYING` ve `CANCELLING` saniyede bir okunur, 30 okumadan sonra 5 saniyede bir. Sorgu ekrana bağlı: yenilenen sayfa da
  sonucu bulur. ADR-0096'nın `pollUntil`'i kullanılmadı ve silindi.
* İptal `If-Match` ve `Idempotency-Key` ile, sonucu söyleyen onay penceresinden. Son an etkinliğin (şimdiki) ya da aralığın
  başlangıcı; kararı inventory verir. Ret `CANCELLING → CONFIRMED` olarak döner ve ekranda söylenir.
* Kart bilgisi istenmez: sahte sağlayıcının üç yöntemi (alınan, reddedilen, bakiyesi yetersiz).

### Issue'daki iki kabul ölçütü düzeltildi

* "Reddedilen ödemede yer serbest kalır" doğru değil: rezervasyon `PENDING_PAYMENT`'a döner, yer tutmanın süresi dolana
  kadar müşteride kalır ki başka bir kartla denesin (ADR-0074). Test bunu denetler.
* "`Idempotency-Key` gönderilmeyince çift tıklama iki ödeme açar" doğru değil: anahtarsız istek 400 alır
  (`PLT-VAL-0011`), yeni anahtarlı ikinci istek de 409 (`BKG-BUS-0004`). Sunucu iki ödeme açmaz; bozulan, yanıtı kaybolan
  müşterinin ödediği hâlde hata görmesidir. Deney buna göre yazıldı.

### Sonuçlar

* İyi, çünkü ödeme sayfası yenilense, kapansa ya da başka cihazda açılsa da aynı durum görünür.
* İyi, çünkü "Rezervasyonlarım" tutma silindikten sonra da ne alındığını gösterir.
* Kötü, çünkü "Ödemeye geç"e basmadan yenilenen sayfada tutma yine ekrandan kaybolur; süresi dolunca düşer.
* Kötü, çünkü ödeme sayfasında "Bırak" yok: vazgeçen müşterinin yeri sürenin sonunu bekler. Tutmayı bırakmak rezervasyonu
  kapatmıyor; arada basılan ödeme satılamaz ve iade edilirdi.
* Kötü, çünkü liste etkinlik ve kaynak başına bir istek atar (aynı etkinlik bir kez); toplu uç gerekirse ayrı karar.
* Kötü, çünkü açık sayfa her bekleyen rezervasyon için saniyede bir istek atar; 30 okumadan sonra seyrekleşir.

### Doğrulama

Yerelde (2026-12-27, Node 26, JDK 25):

| Deney | Sonuç |
|---|---|
| booking-service `./gradlew build --continue` | Birim, sözleşme, mimari yeşil; PIT 113/126 (%90); 204 entegrasyon testinin 203'ü geçti: `SecurityBaselineIT.warmupRunsBeforeReadiness` kind duraklatılmışken yerelde düşer (ADR-0097'deki ortam bulgusu, bu değişiklikten bağımsız) |
| inventory-service `build` (entegrasyon testleri hariç) ve tutma API'sinin entegrasyon testleri | Yeşil; PIT 326/343 (%95). Bütün entegrasyon testleri CI'da |
| `BookingApiIT` 12/12 (gerçek PostgreSQL ve Keycloak) | Üç türün içeriği saklanıp okunur; içeriksiz teklifle de rezervasyon açılır; `newestFirst` iki sayfada doğru |
| `BookingQueryPlanIT` | Yeniden eskiye iki sorgu da `Index Scan Backward`; `Sort`, `Seq Scan`, `Filter` yok |
| oasdiff (eski sözleşme HEAD'den) | inventory ve booking: kırıcı değişiklik yok |
| `web/`: Biome, `tsc`, Vitest | Temiz; müşteri 37, sağlayıcı 21, `api-client` 10, `i18n` 5 |
| `vite build` | Müşteri 474 → 491 kB JS (155 kB gzip) |
| Tarayıcıda sahte API ile (Chromium): liste, ödeme, iptal onayı, süresi dolmuş; 1000 ve 380 px | axe her ekranda 0; 380 px'te üst çubuk taşıyordu, düzeltildi |
| Kır ve gör | 13 deney; 12'si ilk koşuda yakalandı, biri eksik bir testi gösterdi, test eklenince o da yakalandı ([step-17.4](../steps/step-17.4.md)) |
| Playwright `booking.spec.ts` (compose, CI e2e işi) | 3/3: ret → onay → iptal ve iade 13,3 s, kaybolan yanıt (`Idempotent-Replayed: true`, aynı anahtar) 5,0 s, çevrimdışı 4,1 s |
| CI `08ec9bf` (koşu 52141522030) | Yeşil: bütün servislerin entegrasyon testleri, imajlar, compose e2e (Playwright 17/17, 38,3 s), smoke, kind, Sonar kapısı |

## Seçeneklerin Artı ve Eksileri

### Durum rezervasyonda (seçilen)

* İyi, çünkü tek kaynak sunucu; bitiş anı, fiyat ve durum oradan okunur.
* Kötü, çünkü ödemeden vazgeçilen her "Ödemeye geç" bir `EXPIRED` rezervasyon bırakır; huni raporu bunu zaten ölçer.

### Tutmayı `sessionStorage`'da saklamak

* İyi, çünkü ödemeye geçmeden yenilenen sayfa da tutmayı gösterir.
* Kötü, çünkü tarayıcıdaki kopya eskir (bırakılmış, satılmış, süresi dolmuş) ve başka sekmede yoktur.

### Her istekte yeni anahtar

* Kötü, çünkü yanıtı kaybolan ödemenin tekrarı 409 alır: müşteri ödemiştir ama ekran "olmadı" der.

### Yalnızca düğmeyi kapatmak

* İyi, çünkü çift tıklamayı keser; bizde de var.
* Kötü, çünkü kopan bağlantıyı ve yeniden denemeyi çözmez.

### Ad ve saati de saklamak

* İyi, çünkü liste tek istekle dolar.
* Kötü, çünkü ertelenen etkinliğin eski saati görünür ve son iptal anı yanlış çıkar; düzeltmek için olay dinlemek gerekir.

### Ekranın tutmayı ya da satışı okuması

* Kötü, çünkü tutma silinir, satışın okunacağı bir uç yok ve düşen rezervasyonun satışı hiç olmaz.

### Sunucudan itme (SSE)

* İyi, çünkü boş sorgu yok, sonuç anında gelir.
* Kötü, çünkü BFF ve gateway'de uzun bağlantı, birden çok örnekte yayın gerekir; beklenen süre birkaç saniye.

## Daha Fazla Bilgi

* [ADR-0046](0046-rezervasyon.md) rezervasyon ve teklif; [ADR-0047](0047-odeme-ve-idempotency-key.md) `Idempotency-Key`;
  [ADR-0074](0074-saga-koreografi.md) 202 ve sorgu; [ADR-0094](0094-rezervasyon-iptali-ve-iadesi.md) iptal ve iade;
  [ADR-0097](0097-musteri-kesfet-ve-secim.md) tutma ekranı.
* [RFC 9110: Retry-After](https://www.rfc-editor.org/rfc/rfc9110#field.retry-after);
  [TanStack Query: network mode](https://tanstack.com/query/latest/docs/framework/react/guides/network-mode);
  [WAI-ARIA: timer](https://www.w3.org/TR/wai-aria-1.2/#timer).
* İzlenen: JS bütçesi (step-17.6).
