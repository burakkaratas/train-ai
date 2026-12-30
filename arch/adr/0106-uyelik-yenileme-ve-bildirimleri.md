---
status: "accepted"
date: 2026-12-30
decision-makers: [proje ekibi]
---

# Üyelik yenileme: hatırlatma sürümü sabitler, ücret dönem sonunda istenir, bildirimler ayrı topic'ten gider

## Bağlam ve Problem

[ADR-0104](0104-uyelik-ve-ucreti.md) ilk ücreti ekledi; dönemi biten üyelik `PAST_DUE` olup orada kalıyor. Bu adım üyeliği yeniler,
ücreti alınamayanı yeniden dener ya da bitirir ve üyeye haber verir (#93).

Açık kalanlar: ücret ne zaman istensin, sağlayıcı bu arada planı değiştirdiyse ya da kapattıysa ne olsun, ret kaç kez denensin, üyenin
e-postası nereden gelsin.

[ADR-0101](0101-uyelik-modeli.md) yenilemenin yürürlükteki sürüme geçmesini, ADR-0104 kimsenin görmediği ücreti ödememesini söyler.
Hatırlatmadan sonra yayınlanan bir sürüm bu ikisini çeliştirir.

## Karar Etkenleri

* Dönem başına tek ödeme; işin iki kopyada koşması bunu bozmaz.
* Müşteri, bildirilmemiş bir ücreti ödemez.
* Avantaj yalnızca ücreti alınmış dönemde.
* E-posta adresi süresiz bir topic'te durmaz.
* Yeni altyapı ve yeni zamanlanmış iş yok.

## Değerlendirilen Seçenekler

* **Ücretin zamanı:** dönem sonunda (seçilen) · dönem bitmeden önce
* **Yenilemenin sürümü:** hatırlatmada sabitlenir (seçilen) · dönem sonunda yürürlükteki · hep üyenin kendi sürümü
* **Ret:** sabit aralıkla yeniden deneme ve süre (seçilen) · yalnızca müşteri dener · ödeme sağlayıcısının zamanlaması
* **Alıcının adresi:** üye olurken saklanır (seçilen) · gönderirken Keycloak'tan okunur

## Karar

Kararlar kullanıcıya sorulmadı, önerilen seçildi.

### 1. Yenilemenin akışı

| An | Ne olur |
|---|---|
| Dönem sonundan 7 gün önce | Planın yürürlükteki sürümü üyeliğe yazılır (`renewal`) ve ücreti bildirilir |
| Dönem sonu | Üyelik `PAST_DUE` olur, sonraki dönemin ücreti istenir |
| Ücret alındı | `ACTIVE`; yeni dönem **bu anda** başlar |
| Ücret alınamadı | Günde bir, yeni anahtarla ve son yöntemle yeniden denenir; müşteri başka yöntemle de ödeyebilir |
| Dönem sonundan 7 gün sonra | `EXPIRED` |

* Süreler ayardan: `membership.renewal.reminder`, `retry-after`, `grace`.
* Hatırlatmadan sonra yayınlanan sürüm bir sonraki yenilemede geçer. İş o hafta hiç çalışmadıysa üyelik **kendi sürümüyle** yenilenir:
  müşterinin bildiği ücret odur.
* İptali istenmiş üyelik `CANCELED` olur. **Planı kapatılmış üyelik yenilenmez**, dönem sonunda `EXPIRED` olur: sağlayıcının planı
  sonlandırmasının başka yolu yok.
* Sonucu beklenen ödeme varken üyelik yine düşmez ve iptal edilemez (ADR-0104).

### 2. Tek ödeme

Hatırlatma, yenileme, yeniden deneme ve süre aşımı var olan `due_at` sütunundan ve `MembershipDeadlineJob`'dan geçer. Quartz işi
cluster'da tek kopyada koşturur ([ADR-0044](0044-zamanlanmis-isler-quartz-cluster.md)), ama tek ödeme buna dayanmaz: üyelik satırı
kilitlenir, vakti kilitten sonra yeniden bakılır. İkinci kopya ilerlemiş üyeliği görür ve dokunmaz. Son güvence payment'ın dönem başına
etkin ödeme indeksidir.

### 3. Bildirimler

* Dört bildirim: hoş geldin, yenileme hatırlatması, yenileme ücreti alınamadı (dönemde bir kez), üyelik sona erdi. Müşterinin ekranda
  gördüğü sonuçlar (ilk ücretin reddi, iptal) bildirilmez.
* Ayrı topic: `membership-notice.events`, Kafka'nın saklama süresiyle. `membership.events` sıkıştırılmış olduğu için adres orada süresiz
  kalırdı. notification-service var olan yolundan gönderir: olay başına bir e-posta, yeniden deneme, DLT
  ([ADR-0072](0072-kafka-avro-olaylar-bildirim.md)).
* E-posta ve dil üye olurken token'dan alınır, `membership` tablosunda durur. booking de böyle yapar. ADR-0101 "yalnızca `sub` saklanır"
  demişti; yenileme token olmadan çalıştığı için bu adım o cümleden ayrılır. Hesap silme (#95) bu iki sütunu da temizler.

### 4. Göç

V3 yalnızca boş olabilen sütunlar ekler. step-15.4'ten `PAST_DUE` kalan üyeliklere `due_at` yazılır: ücretleri hiç istenmediği ve
süreleri geçtiği için iş onları `EXPIRED` yapar, müşteri yeniden üye olabilir.

### AWS'de

Yeni altyapı yok; bir topic ve DLT'si MSK'da. E-postalar Amazon SES'ten.

### Sonuçlar

* İyi, çünkü yenileme yeni bir iş, kilit ya da ödeme yolu istemedi.
* İyi, çünkü yenilemede alınan ücret her zaman müşteriye bildirilmiş ya da onun zaten ödediği ücrettir.
* Kötü, çünkü dönem sonu ile ücretin alınması arasında (iş 10 saniyede bir bakar, sonra ödeme) üye birkaç saniye indirimsizdir. payment
  kapalıysa bu süre uzar.
* Kötü, çünkü dönemin günü kayar: ay sonunda başlayan üyelik (31 Ocak → 28 Şubat → 28 Mart) ve geç ödeyen eski gününe dönmez.
* Kötü, çünkü kalıcı bir ret de (kapatılmış kart) her gün yeniden denenir.
* Kötü, çünkü Keycloak'ta değişen e-posta üyeliğe yansımaz.
* Kötü, çünkü dağıtım sürerken eski pod dönemi biten üyeliği `PAST_DUE` yapıp ücretini istemeyebilir. Müşteri onu iptal edip yeniden üye
  olabilir.

### Doğrulama

Yerelde (2026-12-30):

| Denetim | Sonuç |
|---|---|
| `MembershipApiIT` | 10 test. Yenileri: hatırlatılan sürümün ücreti istenir, ret `PAST_DUE`, kendiliğinden yeniden deneme, müşteri öder; süresinde alınamayan `EXPIRED`; aynı anda koşan dört kopya tek yenileme ücreti ister |
| `BookingNotificationIT` | Üyelik bildirimi gerçek Kafka'dan Mailpit'e; aynı olay iki kez gelince bir e-posta |
| Tam build | `membership-service` (83 birim, 168 entegrasyon, 5 sözleşme) ve `notification-service` (57, 141, 4) geçti; PIT 156/164 ve 8/8 |
| Sözleşme testleri | `membership-notice.events` iki yönde; `membership.events` ve `membership-payment.commands` değişmedi |
| `oasdiff` (step-15.5'e göre) | Kırıcı değişiklik yok |
| `check-charts.sh`, ön yüz | Geçti |
| Kır ve gör | 4/4 düştü ([step-15.6](../steps/step-15.6.md)) |
| Smoke (hoş geldin e-postası) | CI'da geçti, compose'da ve kind'da |

CI: ilk koşu (`643da79`) Sonar'ın kalite kapısında düştü: dizi taşıyan kayıt (java:S6218) ve yalnızca harf büyüklüğüyle ayrılan iki ad
(java:S1845). `dec5e12` ikisini de düzeltti (koşu 52714559505): 34 işten 32 geçti, 2 atlandı (yalnızca PR'da koşanlar).

## Seçeneklerin Artı ve Eksileri

### Ücretin zamanı

* **Dönem sonunda (seçilen):** iptal son ana kadar geçerli, iade yok; tek saat. Birkaç saniyelik avantajsız aralık.
* **Dönem bitmeden:** aralık olmaz. Ücreti alınmış ama başlamamış bir dönem doğar; o sırada iptal eden müşteriye iade gerekir.

### Yenilemenin sürümü

* **Hatırlatmada sabitlenir (seçilen):** bildirilen ile alınan ücret aynı. Üyelikte bir sütun daha.
* **Dönem sonunda yürürlükteki:** ek veri yok. Son hafta zam yapılırsa müşteri görmediği ücreti öder.
* **Hep kendi sürümü:** sürpriz yok. Sağlayıcı eski üyelerin koşullarını hiç değiştiremez.

### Ret

* **Sabit aralık ve süre (seçilen):** basit, sınanabilir; bakiyesi sonradan yetenlerin üyeliği kendiliğinden sürer.
* **Yalnızca müşteri dener:** kod az. E-postayı görmeyen her üye düşer.
* **Sağlayıcının zamanlaması:** Stripe Smart Retries gibi, deneme anını sağlayıcı seçer. Sahte sağlayıcımızda yok; bir sağlayıcıya bağlar.

### Alıcının adresi

* **Üye olurken saklamak (seçilen):** gönderim yalnızca olaya bağlı. Adres bir tabloda daha durur ve eskiyebilir.
* **Keycloak'tan okumak:** adres tek yerde ve güncel. notification-service'e kullanıcı okuma yetkisi ve her e-postada Keycloak'a bağımlılık.

## Ek Bilgiler

* [Stripe, Automate payment retries](https://docs.stripe.com/billing/revenue-recovery/smart-retries): varsayılan, iki haftada en çok 8
  deneme; ardından üyeliği iptal etme ya da `past_due` bırakma seçimi
* [Stripe, Revenue recovery](https://docs.stripe.com/billing/revenue-recovery)
* [Quartz, JDBC JobStore clustering](https://www.quartz-scheduler.org/documentation/quartz-2.2.2/configuration/ConfigJDBCJobStoreClustering.html)
