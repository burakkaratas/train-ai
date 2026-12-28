# step-17.6: Ön yüzün kalite kapıları: bütçe, erişilebilirlik, tarayıcı ölçümleri

**Konu:** İlk yük JS bütçesi ve sıkıştırma, Lighthouse, WCAG 2.2 AA her ekranda, klavyeyle tam akış, tarayıcı testleri kind'da da,
Web Vitals ve tarayıcı hataları web-bff üzerinden.
**ADR:** [ADR-0100](../adr/0100-on-yuz-butce-erisilebilirlik-ve-tarayici-olcumleri.md). **Issue:** #73.
**Önceki:** [step-17.4](step-17.4.md).

## Bu adımda ne yaptık?

Önce tarama: Helm chart'ı, Envoy rotası, smoke adımı, önbellek başlıkları, compose'da Playwright ve axe önceki adımlarda
yapılmıştı. Yalnızca eksikler eklendi:

1. **web-bff:** HTML, CSS ve JS gzip ile; `POST /api/telemetry` (`TelemetryController`, `BrowserTelemetry`).
2. **`web/packages/telemetry`:** Web Vitals ve yakalanmamış hatalar; iki uygulamanın `main.tsx`'i başlatır.
3. **`packages/ui`:** `usePageTitle`; `AppShell` belgenin dilini ve sayfa değişince odağı yönetir.
4. **`web/js-budget.mjs`:** `pnpm run budget`.
5. **Playwright:** `accessibility.spec.ts` (on iki ekran; klavye akışı), `observability.spec.ts` (iz ve ölçüm),
   `lighthouse.spec.ts`; ortak `accessible.ts`.
6. **CI:** `web` işinde bütçe, `e2e` işinde Lighthouse, `kubernetes` işinde aynı Playwright testleri.
7. **Grafana:** "Reservation: ön yüz" panosu.
8. **Kayma:** Raporlar ve Keşfet'te bölümler yanıt sırasıyla değil, yukarıdan aşağı görünür.
9. **kind:** web uygulamasının kendi dinleyicisi (`web`, 8088); smoke yanıtın web-bff'ten geldiğini denetler.

## Öğrenilecekler

### Kapı neyi ölçmeli?

Lighthouse'un puanı birkaç ölçümün karışımıdır ve üçte biri işlemci süresidir. Aynı kod yoğun bir makinede düşük puan alır. Biz de
gördük: 491 kB ham JS gönderen sürümle 153 kB gönderen sürüm neredeyse aynı puanı aldı. LCP farkı gösterdi. Kapıya, korumak
istediğin şeyi doğrudan ölçen sayıyı koy; puanı rapora yaz.

### axe yeşilse sayfa erişilebilir mi?

Hayır. axe işaretlemeye bakar, davranışa değil. Bu adımda axe yeşilken şunlar bozuktu:

| Sorun | Nasıl bulundu |
|---|---|
| Sekme başlığı her sayfada aynı | başlık denetimi |
| İngilizce arayüzde `<html lang="tr">` | bileşen testi |
| Sayfa değişince odak kayboluyor | bileşen testi, klavye akışı |
| 320 px'te zaman ızgarası sayfayı yana kaydırıyor (629 px) | genişlik denetimi |

Araçların bir de "emin değilim" sonucu vardır (axe'ta `incomplete`). Yalnızca ihlallere bakarsan onu kaçırırsın.

### Laboratuvar ve saha

Lighthouse laboratuvardır: sabit ağ, sabit cihaz, tekrar edilebilir; değişikliği yayına çıkmadan yakalar. Web Vitals sahadır:
gerçek kullanıcının cihazı. Tıklamanın gecikmesi (INP) yalnızca sahada ölçülür.

### Tarayıcıdan gelen ölçüm güvenilmez girdidir

Ölçüm adı kapalı kümeden (`enum`), metinler sınırlı, adres yerine rota kalıbı. Serbest bir ad kabul edilseydi her yeni değer
Prometheus'ta yeni bir seri açardı.

### Yeşil denetim doğru soruyu mu soruyor?

Web uygulaması kind'da step-17.2'den beri çalışmıyordu ve smoke yeşildi. Envoy 8080'de en uzun öneki seçer; sayfanın `/api` isteği
web-bff yerine api-gateway'e gidiyordu. Smoke girişsiz `/api/me`'nin 401 verdiğine bakıyordu, ama 401'i iki servis de verir.
Tarayıcı testleri kind'da ilk kez koşunca girişli her istek 401 aldı. Yanıtın durumuna bakmak yetmez, **kimden geldiğine** de bak:
smoke artık yalnızca web-bff'in yazdığı `XSRF-TOKEN` çerezini arıyor.

## Kendin dene

```bash
cd web && pnpm install && pnpm test && pnpm build && pnpm budget

# compose açıkken
docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait
cd web && pnpm e2e && pnpm --filter @reservation/e2e run e2e:lighthouse
```

http://localhost:8088/ adresinde fareyi bırak: Tab, Enter ve boşlukla bir yer tutup öde. Sonra Grafana'da
(http://localhost:3000) "Reservation: ön yüz" panosuna bak. Tarayıcı konsoluna `setTimeout(() => { throw new Error("deneme") })`
yaz; hata panoda sayılır, Loki'de `event.action=web.error` ile bulunur.

## Kır ve gör

Hepsi bu adımda koşuldu (2026-12-28), tarayıcı deneyleri sahte arka uçla:

1. **Sıkıştırma kapansın:** `LoginAndRelayIT.theShellAndItsHashedAssetsAreServedAfterLogin` düştü. Lighthouse da düştü: ortanca LCP
   3,9 s (müşteri) ve 4,1 s (sağlayıcı), sınır 3,2 s.
2. **Müşteri uygulaması 12 kB büyüsün:** `customer: ilk yük JS 167.4 kB, bütçe 165 kB (gzip)`, çıkış kodu 1.
3. **Süre milisaniye yazılsın:** `BrowserTelemetryTest.durationsAreSecondsWithTheAppAndTheVital` düştü.
4. **Odak taşınmasın:** `shell.test.tsx` düştü (`toHaveFocus`).
5. **Belge dili güncellenmesin:** `shell.test.tsx` düştü (`lang="en"` bekleniyordu).
6. **Sekme başlığı değişmesin:** `Expected: "Keşfet · Rezervasyon"`, `Received: "Rezervasyon"`.
7. **"Tut" klavyeden çıksın** (`tabIndex={-1}`): `Tab ile ulaşılamadı: getByRole('button', { name: 'Tut' })`.
8. **Yer düğmeleri 16 px olsun:** ilk koşuda **düşmedi**. axe, ok tuşlarıyla gezilen ızgarada "gözden geçir" diyor. Denetim bu sonucu da
   ihlal saymaya başladı, deney yeniden koşuldu ve düştü (`target-size`).
9. **Sıkıştırmaya JSON eklensin:** `If-Match` bozulur sanıyorduk, **bozulmadı**. Tomcat güçlü `ETag`'li yanıtı hiç sıkıştırmıyor; ADR'deki
   gerekçe düzeltildi.
10. **Raporlar ve Keşfet yanıt geldikçe çizilsin:** `reports.test.tsx` ve `discover.test.tsx` düştü.

**CI'ın bulduğu:** ilk ekran yüklenirken kayıyordu. Yerelde yanıtlar ters sırayla geciktirilince CLS sağlayıcıda 0,495, müşteride
0,176 oldu; düzeltmeden sonra denenen altı düzenin hepsinde 0. Sahte arka uç bunu daha önce göstermemişti: bütün yanıtlar aynı
anda geliyordu.

**Denetimin kendi hatası:** Lighthouse ilk hâliyle sıkıştırılmamış sürümü de geçiriyordu. Girişi koruyan ayar
(`disableStorageReset`) HTTP önbelleğini de bırakıyor, JS ikinci koşudan sonra diskten geliyordu. Önbellek artık her koşudan önce
boşaltılıyor. CLS de yalnızca ortanca koşudan okunuyordu; müşterinin üç koşudan birindeki 0,344'ü geçti. Artık en kötü koşu.

**CI sonucu:** `4b375d9` (koşu 52301746169) yeşil: Playwright 20/20 compose'da ve kind'da, Lighthouse (ortanca LCP 3,0 s ve 2,6 s, CLS 0),
smoke, kesinti testi, Sonar kapısı.
