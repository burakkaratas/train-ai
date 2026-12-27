# step-17.4: Müşteri: ödeme, rezervasyon durumu, Rezervasyonlarım

**Konu:** Tutmadan rezervasyona geçiş, geri sayım, `Idempotency-Key` ile ödeme, 202 + sorgu, Rezervasyonlarım, iptal ve
iade; rezervasyonun içeriği (yerler, adet, aralık) arka uçta.
**ADR:** [ADR-0099](../adr/0099-musteri-odeme-ve-rezervasyonlarim.md). **Issue:** #71.
**Önceki:** [step-17.5](step-17.5.md) (sırası öne alındı), [step-17.3](step-17.3.md). **Sonraki:** step-17.6 (#73).

## Bu adımda ne yaptık?

Önce tarama: ödeme, iptal ve durum uçları hazırdı (step-09, step-16.1). Eksik olan, rezervasyonun ne olduğunu söylemesiydi:
yanıtta yer, adet ve saat yoktu; liste de yalnızca eskiden yeniyeydi.

1. **inventory-service:** teklif `slots`, `quantity` ya da `from`/`to` taşır (`HeldItems`); üç sözleşme güncellendi.
2. **booking-service:** içerik `booking.items`'ta (V13, `jsonb`), yanıtta türün kendi alanında; `newestFirst=true`.
3. **Müşteri uygulaması:** `/bookings` ve `/bookings/$bookingId`; `bookings.ts` kancaları, `Countdown`, `RequestState`;
   üst çubukta Keşfet ve Rezervasyonlarım.
4. **`packages/api-client`:** `retry.ts` (`Retry-After`, tekrarı zararsız yazma, belirsiz sonuç); kullanılmayan `pollUntil`
   silindi.
5. **Testler:** Vitest, Playwright `booking.spec.ts` 3, booking ve inventory birim, sözleşme, plan ve API testleri.

## Öğrenilecekler

### Bir niyet, bir anahtar

Anahtar isteğin değil, niyetin kimliğidir. "Öde"ye basınca bir kez üretilir ve sonuç öğrenilene kadar değişmez. Yanıt
yolda kaybolursa tarayıcı ödemenin alınıp alınmadığını bilemez; aynı anahtarla sorunca sunucu yeniden ödeme istemeden
şimdiki hâli döner (`Idempotent-Replayed: true`). Kart reddedilince niyet biter: yeni deneme, yeni anahtar.

| Yanıt | Sonuç belli mi? | Sonraki deneme |
|---|---|---|
| 202 | evet, istek alındı | ret gelirse yeni anahtar |
| 400, 404, 409, 422 | evet, istek yapılmadı | yeni anahtar |
| yanıt yok, 5xx, 429, `PLT-BUS-0005` | hayır | **aynı anahtar** |

### Durumun yeri

Ödeme sayfasının kendi durumu yok. Rezervasyonu okur ve durumuna göre çizer; bu yüzden yenilemek, kapatıp açmak ya da
başka cihazdan bakmak aynı sonucu verir. Sorgu da düğmeye değil sayfaya bağlı.

### Kopyala ya da sor

Yerler, adet ve aralık rezervasyon açıldıktan sonra değişmez: kopyası eskimez, saklanır. Etkinliğin adı ve saati
değişebilir: sahibinden okunur. Ertelenen etkinlikte son iptal anı kendiliğinden doğru çıkar.

### Sürüm geçişi

booking yeni alanları boş olabilir sayar. Canary sırasında eski inventory'den gelen teklifte içerik yoktur; rezervasyon
yine açılır.

## Kendin dene

```bash
cd booking-service
./gradlew test contractTest
./gradlew integrationTest --tests '*BookingApiIT' --tests '*BookingQueryPlanIT'   # Docker gerekir

cd ../web
pnpm install && pnpm exec biome ci . && pnpm -r typecheck
pnpm --filter @reservation/customer test

# compose açıkken tarayıcıda: http://localhost:8088/ → ayse / test
WEB_URL=http://localhost:8088 pnpm run e2e -- booking
```

Bir yer tut, "Ödemeye geç", önce "Reddedilen kart", sonra "Onaylanan kart". Geliştirici araçlarında ağı "Offline" yapıp
"öde"ye bas, sonra ağı aç.

## Kır ve gör

Hepsi bu adımda koşuldu (2026-12-27):

1. **`Idempotency-Key` gönderilmesin:** "yanıt kaybolursa aynı anahtarla" ve "ret" testleri düştü (`expected null to be
   truthy`). Gerçek sunucu 400 verirdi; iki ödeme açılmaz, hiç ödeme yapılamaz.
2. **Her gönderimde yeni anahtar:** kaybolan yanıt ve 502 testleri düştü: iki deneme iki ayrı anahtarla gitti.
3. **Belirsiz hatadan sonra anahtar unutulsun:** yalnızca 502 testi düştü; otomatik deneme aynı anahtarı taşıyor, kullanıcının
   ikinci basışı taşımıyordu.
4. **Kesin yanıttan sonra anahtar saklansın:** ilk koşuda **hiçbir test düşmedi**. 409 testi eklendi, deney yeniden koşuldu
   ve düştü: ikinci basış eski anahtarla gitti.
5. **Kaybolan yanıt denenmesin:** "yeniden deneniyor" hiç görünmedi.
6. **`Retry-After` okunmasın:** `expected 1006 to be greater than or equal to 1900`: iki saniye denmişken bir saniye bekledi.
7. **202 sonrası sorgu olmasın:** 4 test düştü; durum `PAYING`'de kaldı.
8. **İptalde `If-Match` olmasın:** `[ null, … ]`.
9. **`newestFirst` istenmesin:** `expected '?limit=20' to be '?limit=20&newestFirst=true'`.
10. **Çevrimdışı beklenmesin** (`networkMode: "always"`): "Bağlantı yok" görünmedi.
11. **inventory teklifinde yerler olmasın:** inventory'nin sözleşme testi `validate_quoteSlotHold` düştü; booking'e dokunmadan.
12. **booking içeriği yazmasın** (`cast(null as jsonb)`): `BookingApiIT.whatWasBookedIsKeptWithTheBooking`.
13. **Yeniden eskiye `created_at` ile sırala:** `BookingQueryPlanIT`: sıra indeksten gelmiyor.

12. deneyin ilk denemesi geçersizdi: değişiklik kullanılmayan bir yöntem bıraktı ve derleme düştü (`-Werror`). Çıkış kodu yine
1'di ama hiçbir test koşmamıştı.

**Gözden geçirmede bulunan:** tekrarlanan ödemenin yanıtı doğrudan `CONFIRMED` gelebilir. Ödeme yanıtında `ETag` yok,
`CONFIRMED` de sorgulanmaz: iptal düğmesi sayfa yenilenene kadar kapalı kalıyordu. Önce düşen test yazıldı, sonra sürüm
yoksa hemen yeniden okuma eklendi.

Ekran görüntüsünde bulunan: 380 px genişlikte iki yeni bağlantı üst çubuğu taşırıyordu; `AppShell` artık alt satıra iner.
axe bunu söylemez, taşma erişilebilirlik ihlali sayılmaz.

**CI sonucu:** `08ec9bf` (koşu 52141522030) yeşil: Playwright 17/17, smoke, kind, Sonar kapısı.
