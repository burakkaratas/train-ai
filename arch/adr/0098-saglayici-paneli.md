---
status: "accepted"
date: 2026-12-27
decision-makers: [proje ekibi]
---

# Sağlayıcı paneli: kendi listesi `mine=true` ile ve kapsam token'dan, grafikler kütüphanesiz (düğmeli sütunlar ve tablo içi çubuklar), komut sonrası ekran sahip servisin yanıtından, iptal onayı yerleşik `<dialog>`

## Bağlam ve Problem

ADR-0095 sağlayıcı panelini React'e verdi, ADR-0096 iskeletini kurdu (403 ekranı ve selamlama). Bu adım (step-17.5, #72)
ekranları yapar: raporlar (gelir, huni, doluluk; ADR-0078), etkinlik (taslak, yayınla, ertele, iptal) ve kaynak (tanımla,
kapat). Rapor ve komut uçları hazırdı. Sorular:

* Sağlayıcı kendi etkinlik ve kaynaklarını nereden listeler? `GET /events` herkesin yayındakilerini kendi taslaklarıyla
  karışık verir, `GET /resources` herkesin açık kaynaklarını; kapatılmış kaynak hiçbir listede yok. Tarayıcı kendi
  kullanıcı kimliğini bilmez (`/api/me` ad, rol, dil).
* Grafikler hangi araçla çizilir, klavye ve ekran okuyucuyla nasıl okunur?
* Komuttan sonra ekran neyi gösterir? Rapor okuma modeli geriden gelir.
* Etkinliği iptal etmek onaylı rezervasyonları iadeye sokar (ADR-0094) ve geri alınmaz: nasıl onaylatılır?

## Karar Etkenleri

* Kapsam token'dan gelir, istemciden değil (ADR-0014, ADR-0078).
* Sözleşme kırılmaz (oasdiff); yeni isteğe bağlı parametre serbest. Sayfalama keyset (ADR-0011, ADR-0025).
* Aynı bilgi fare, klavye ve ekran okuyucuyla erişilir; axe ihlali yok. Az bağımlılık, küçük JS (bütçe step-17.6).

## Değerlendirilen Seçenekler

Kendi listesi: **var olan iki uca `mine=true`** (seçildi); istemcide `providerId`'ye göre süzmek; ayrı
`/api/v1/provider/...` uçları; raporlama okuma modelinden liste.

Grafik: **kendi bileşenlerimiz, HTML + CSS** (seçildi); Recharts; Chart.js (canvas).

Komuttan sonra: **komutun yanıtı detay önbelleğine yazılır** (seçildi); iyimser güncelleme; yalnızca yeniden sorgulamak.

Onay: **yerleşik `<dialog>` + `showModal()`** (seçildi); Radix Dialog; `window.confirm`.

Sorulmadı, önerilen seçildi.

## Karar

### inventory-service

* `GET /api/v1/events?mine=true` ve `GET /api/v1/resources?mine=true`: yalnızca token'daki kullanıcının kayıtları, her
  durumda (taslak, iptal, kapatılmış), **yeniden eskiye**. Sahip `AuthenticatedUser`'dan gelir; istekteki `providerId`
  okunmaz. Yönetici de burada kendi kayıtlarını görür. `after` ve `next` aynı; varsayılan `mine=false` eski davranış.
* Port: `EventQueries.listOwned`, `ResourceQueries.listOwned` → `findOwnedBefore` (`id < :before order by id desc`).
* V14 (`CONCURRENTLY`): `event (provider_id, id)` ve `resource (owner_id, id)`. V11 `event_provider_id_idx`'i "sorgu hiç
  yazılmadı" diye silmişti; sorgu artık var, indeks sırayı da verir.

### Sağlayıcı uygulaması (`web/apps/provider`)

* Rotalar: `/` raporlar (`?days=7|90`, varsayılan 30 yazılmaz), `/events`, `/events/new`, `/events/$eventId`,
  `/resources`, `/resources/new`, `/resources/$resourceId`. Rol kapısı düzende (`Layout`): sağlayıcı olmayana hiçbir sayfa
  açılmaz, sayfaların istekleri de gitmez. Asıl koruma servislerde.
* Raporlar: dönem UTC günleri, bugün dahil. **Gelir** para birimi başına ayrı grafik (iki ölçek tek eksende olmaz);
  ödemesiz gün sıfır, iadesi fazla gün sıfırın altında. Her gün bir `button`: ipucu fareyle, odakla ve dokunmayla; tek
  sekme durağı, ok tuşları. "Tablo olarak göster" aynı sayıları verir. **Huni** ve **doluluk** bir `table`'ın içinde
  yatay çubuk: değer zaten metin, çubuk `aria-hidden`. Doluluk en yeni 5 yayındaki etkinlik ve 5 kiralık kaynak.
  Her bölümde `asOf`: "Veri … UTC itibarıyla". Rapora henüz düşmemiş etkinlik (`RPT-BUS-0002`) hata değil, bekleme metni.
* İstekler `providerId` taşımaz.
* Komutlar `If-Match` ile, ekranda görülen sürüme (ADR-0028). Yanıt detay önbelleğine yazılır (yazdığını görme), liste
  tazelenir. Hata (412 dahil) gösterilir ve etkinlik yeniden okunur.
* İptal ve kapatma onay penceresinde sonucu söyler: onaylı rezervasyonlar iptal ve iade edilir, geri alınmaz; rapordaki
  satılmış yer sayısı. İlk odak "Vazgeç"te.
* Kaynak formu üç ayırma türünü (yer seçimli, adetli, zaman aralığı) aynı kaynakta kurar. Etkinlik formu yalnızca açık
  ve bölümü olan kaynakları sunar, her bölüm için fiyat ister. Kuralların sahibi sunucu; alan hataları (`errors`) listelenir.
* Ortak paketler: biçimleyiciler `packages/i18n`'e, `ProblemAlert` `packages/ui`'a taşındı (iki uygulama aynısını
  kullanır); `ConfirmDialog`, `Field`, `NativeSelect` eklendi; `Problem.errors` tipi sözleşmeye uyduruldu (liste; tipi
  yanlışlıkla sözlüktü).

### Sonuçlar

* İyi, çünkü iki sağlayıcı birbirinin taslağını, listesini ve raporunu göremez ve bu tarayıcıya bağlı değil.
* İyi, çünkü yeni çalışma zamanı bağımlılığı yok.
* Kötü, çünkü sağlayıcı adresini bildiği başka bir sağlayıcının yayındaki etkinliğini panelde açabilir (müşteri olarak da
  görebilir) ve düğmeleri görür; komut 403 (`INV-BUS-0004`) alır ve hata gösterilir. Tarayıcı kendi kimliğini bilseydi
  düğmeler gizlenirdi; yönetici zaten her etkinliği yönetebildiği için `/api/me`'ye kimlik eklenmedi.
* Kötü, çünkü doluluk bölümü etkinlik başına bir istek atar (en çok 10); toplu uç gerekirse ayrı karar.
* Kötü, çünkü eksen, ipucu ve klavye kodu bizim; grafik türü çoğalırsa kütüphane yeniden değerlendirilir.
* Kötü, çünkü form para birimi TRY ile sabit ve bir bölümdeki bütün sıralar eşit; API daha fazlasını destekler.

### Doğrulama

Yerelde (2026-12-27, Node 26.15.0, pnpm 12.31.0, JDK 25):

| Deney | Sonuç |
|---|---|
| inventory-service `./gradlew build --continue` | Birim, sözleşme, mimari yeşil; PIT 325/342 (%95); 297 entegrasyon testinin 296'sı geçti: `SecurityBaselineIT.warmupRunsBeforeReadiness` kind duraklatılmışken yerelde düşer (ADR-0097'deki ortam bulgusu, bu değişiklikten bağımsız) |
| `OwnershipIT` 5/5 (orhan, zeynep, ada; gerçek PostgreSQL ve Keycloak) | `mine=true` yalnızca token'daki kullanıcının kayıtlarını verir, istekte başkasının `providerId`'si olsa da; kapatılmış kaynak listede ve en üstte |
| `EventQueryPlanIT` 3/3 (100 bin etkinlik, 10 bini Orhan'ın) | `Index Scan Backward using event_provider_id_id_idx`, `Sort` ve `Seq Scan` yok |
| oasdiff (eski sözleşme HEAD'den) | inventory-service: kırıcı değişiklik yok |
| `web/`: Biome, `tsc`, Vitest | Temiz; sağlayıcı 21, müşteri 22 (ortak pakete taşımadan sonra değişmedi), `api-client` ve `i18n` 12 |
| `vite build` | Sağlayıcı 435 → 482 kB JS (151 kB gzip), müşteri 474 kB (150 kB gzip) |
| Tarayıcıda sahte API ile (Chromium, `vite dev`): raporlar (30 ve 90 gün), 400 px genişlik, liste, detay, onay penceresi, kaynak formu | axe her ekranda 0; onay penceresinde ilk odak "Vazgeç"; dar ekranda doluluk çubukları kayboluyordu, sütunlar daraltıldı |
| Kır ve gör | 9/9 yakalandı ([step-17.5](../steps/step-17.5.md)) |
| Playwright `provider-manage.spec.ts` (compose, CI e2e işi) | 3/3: yönetim akışı 6,3 s, iki sağlayıcı 5,4 s, raporlar 2,7 s. İlk koşusunda iki hata buldu: kırmızı düğmenin fare üstündeki rengi (axe 4,3 < 4,5) ve iki dönemin birden `aria-current` taşıması |
| CI `2294ae5` (koşu 52125307933) | Yeşil: inventory entegrasyon testleri, imajlar, compose e2e (Playwright 14/14, 32,6 s), smoke, kind, Sonar kapısı; öncesinde 2 koşu düştü (Sonar S2871, Playwright) |

## Seçeneklerin Artı ve Eksileri

### Var olan uçlara `mine=true` (seçilen)

* İyi, çünkü aynı gösterim, aynı yetki, aynı sayfalama; eski istemciler etkilenmez.
* Kötü, çünkü bir parametre sıralamayı da değiştirir (yeniden eskiye); belgede yazılı.

### İstemcide `providerId`'ye göre süzmek

* İyi, çünkü sunucu değişmez.
* Kötü, çünkü sayfalar başkalarının etkinlikleriyle dolar, kapatılmış kaynak hiç gelmez ve tarayıcı kendi kimliğini bilmez.

### Ayrı `/provider` uçları

* İyi, çünkü sözleşme role göre ayrılır.
* Kötü, çünkü aynı gövdeyi dönen ikinci bir uç kümesi, gateway ve testlerde çift iş.

### Raporlama okuma modelinden liste

* Kötü, çünkü yeni taslak birkaç saniye görünmez (yazdığını görememe) ve okuma modeli yönetim ekranının kaynağı olur.

### Kendi grafik bileşenlerimiz (seçilen)

* İyi, çünkü üç basit biçim var; öğeler yerleşik (`button`, `table`), erişilebilirlik ve axe kendiliğinden.
* Kötü, çünkü bakım bizde.

### Recharts ya da Chart.js

* İyi, çünkü çok sayıda grafik türü ve hazır ipucu.
* Kötü, çünkü yeni bağımlılık ve JS; canvas'ın içini ekran okuyucu görmez, SVG'de klavye ve adlar yine elle kurulur.

### Yerleşik `<dialog>` (seçilen)

* İyi, çünkü odak tuzağı, Escape ve arka planın etkisizliği tarayıcıdan.
* Kötü, çünkü jsdom `showModal`'ı bilmez: Vitest'te küçük bir yedek, gerçek davranış Playwright'ta.

## Daha Fazla Bilgi

* [ADR-0014](0014-yetkilendirme-rol-ve-sahiplik.md) rol ve sahiplik; [ADR-0025](0025-sorgular-plan-ve-sorgu-sayisi.md) keyset
  sayfalama; [ADR-0095](0095-web-on-yuzu-react-ve-bff.md), [ADR-0096](0096-web-bff-ve-on-yuz-calisma-alani.md),
  [ADR-0097](0097-musteri-kesfet-ve-secim.md) ön yüz.
* [MDN: `<dialog>`](https://developer.mozilla.org/en-US/docs/Web/HTML/Element/dialog);
  [WAI: karmaşık görseller](https://www.w3.org/WAI/tutorials/images/complex/) (grafiğin metin karşılığı);
  [PostgreSQL: indeksler ve ORDER BY](https://www.postgresql.org/docs/current/indexes-ordering.html).
* İzlenen: JS bütçesi (step-17.6).
