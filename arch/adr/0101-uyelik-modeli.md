---
status: "accepted"
date: 2026-12-29
decision-makers: [proje ekibi]
---

# Üyelik: planların sahibi sağlayıcı, kayıt Keycloak'ta, ayrı `membership-service`; inventory üyeliğin yerel kopyasını tutar ve indirimi tutma anında sabitler

## Bağlam ve Problem

Kullanıcılar bugün realm dosyasında elle tanımlı; kayıt akışı ve üyelik yok (#47). Üyelik üç ayırma türünde (slot, adet,
aralık) fiyatı, erişim penceresini ve kotayı aynı şekilde etkilemeli. Bu ADR #47'nin beş açık kararını kapatır ve alt
adımları kesinleştirir. Kod yok (step-15.1, #88).

Kodda bulunan ve kararı belirleyen olgular:

* Fiyat, tutma ve satış kuralları **inventory**'de. booking fiyatı tekliften alır, kendisi hesaplamaz. Üyeliği bilmesi
  gereken servis, #47'nin sorduğu booking değil, inventory.
* Slot ve adet satışı fiyatı **onay anında yeniden hesaplar** (`SlotSale.priceOf`, `QuantitySale.priceOf`); aralık satışı
  tutmadaki fiyatı taşır (`RangeHold.price`). Etkinliğin fiyatı değişmediği için bugün ikisi aynı sonucu verir. Zamana
  bağlı bir indirim bunu bozar: üyelik tutma ile onay arasında biterse müşterinin ödediği ile satışa yazılan ayrışır.
* Ödeme sağlayıcıya bağlı: `payment.provider_id` zorunlu ([ADR-0057](0057-saglayici-kimligi-kaynakta.md)); rapor ve yetki
  `provider_id = sub` ile süzer.
* Ödeme rezervasyona bağlı: `payment.booking_id` zorunlu ve etkin ödeme rezervasyon başına tekil. Saga'nın komutları ve
  `payment.events` `bookingId` taşır; saga ve raporlama onu rezervasyon diye okur
  ([ADR-0076](0076-saga-orkestrasyon.md), [ADR-0082](0082-okuma-modelinin-beslenmesi.md)).

## Karar Etkenleri

* Üç ayırma türünde aynı kural; kural domain'de ([ADR-0014](0014-yetkilendirme-rol-ve-sahiplik.md)).
* Tutma sıcak yol: her tutmada ikinci bir servise gitmek istenmez.
* Bitmiş üyelik indirim almaz, olay gecikse de.
* Kişisel veri en az yerde.
* Rezervasyon ödemesinin sözleşmeleri değişmez.

## Değerlendirilen Seçenekler

1. **Üyeliğin sahibi:** sağlayıcı (seçilen) · platform · ikisi birden
2. **Kayıt:** Keycloak self-registration (seçilen) · uygulama içi kayıt API'si ve Keycloak Admin API
3. **Servis:** yeni `membership-service` (seçilen) · booking ya da inventory'nin içinde
4. **Üyeliğin öğrenilmesi:** olayla yerel kopya (seçilen) · token claim'i · her tutmada HTTP çağrısı
5. **Ücret:** payment'ın genelleştirilmesi, ayrı komut ve olay şemalarıyla (seçilen) · üyelik kimliğini `bookingId`'ye
   yazmak · ayrı bir ödeme tablosu

## Karar

Kararlar kullanıcıya sorulmadı, önerilen seçildi.

### 1. Planın sahibi sağlayıcı

Her sağlayıcı kendi planlarını tanımlar; plan yalnızca o sağlayıcının etkinlik ve kaynaklarında geçerlidir. Müşteri birden
çok sağlayıcıya üye olabilir; bir sağlayıcıda en çok bir açık üyeliği olur. Nedeni para: indirimi veren, geliri azalan
taraftır. Platform planında indirimin bedelini sağlayıcıya ödetmek ya da mahsuplaşmak gerekirdi. Sağlayıcı planında var
olan yetki, ödeme ve rapor anahtarı (`provider_id`) aynen çalışır.

### 2. Kayıt Keycloak'ta

* Kayıt formu, e-posta doğrulama, şifre politikası ve şifre sıfırlama Keycloak'ın. Ad ve e-posta Keycloak'ta kalır;
  `membership-service` yalnızca `sub` saklar.
* Yeni kullanıcı varsayılan rolle `CUSTOMER` olur. `PROVIDER` ve `ADMIN` kayıtla alınamaz.
* Realm'e dört ayar birlikte girer: kayıt, e-posta doğrulama, varsayılan rol ve şifre politikası. Yalnızca kaydı açmak
  yetmez (Doğrulama).
* Tohum kullanıcıların şifresi realm dosyasına hash'li yazılır. Düz `test` şifresi politikaya takılır ve Keycloak hiç
  açılmaz.

### 3. `membership-service`

Yeni servis (8089), kendi veritabanı şeması, platform-starter'la. Plan kataloğunun, üyeliğin ve yenilemenin sahibi.

* **Plan sürümlü.** Ücret, süre ve avantajlar yayınlanan sürümde değişmez; değişiklik yeni sürümdür. Üye, dönem sonuna
  kadar kendi sürümünde kalır, yenilemede yürürlükteki sürüme geçer.
* **Avantajlar:** indirim oranı, erken erişim süresi, müşteri başına açık tutma kotası.
* **Durumlar:** `PENDING_PAYMENT → ACTIVE → PAST_DUE → EXPIRED | CANCELED`. Müşterinin iptali dönem sonunda geçerli olur:
  üyelik o zamana kadar `ACTIVE` kalır, yenilenmez. İlk ödemesi süresinde alınamayan üyelik `EXPIRED` olur.
* **Kapsam dışı:** dönem ortasında plan değişikliği ve kısmi dönem ücreti; değişiklik bir sonraki dönemde geçerli olur.

### 4. inventory'de yerel kopya

* `membership-service` üyeliğin **tam durumunu** `membership.events`'e outbox'tan yazar
  ([ADR-0075](0075-transactional-outbox.md)): müşteri, sağlayıcı, avantajlar, `validUntil`, sürüm. inventory kopyayı
  yalnızca daha yeni sürümle günceller.
* Kopya `validUntil` taşır ve kural onu saatle karşılaştırır. Bitiş için olay beklenmez: bitiş olayı gecikse ya da kaybolsa
  da süresi dolan üyelik indirim almaz. Bayatlık yalnızca yeni üyeliğin ve yenilemenin birkaç saniye geç görünmesidir.
* Topic sıkıştırılmış (`cleanup.policy=compact`, anahtar üyelik kimliği): kopya baştan kurulabilir. Bu yüzden olayda e-posta
  **yok**; yoksa silinen hesabın e-postası topic'te süresiz kalırdı. Bildirimler, alıcıyı taşıyan ayrı ve süreli bir
  topic'ten gider.

### 5. İndirim, erken erişim ve kota

* **İndirim tutma anında hesaplanır ve tutmayla saklanır**, üç türde de. Teklif ve satış tutmadaki tutarı kullanır. Müşteri
  gördüğü fiyatı öder, üyelik arada bitse de ödenen ve satılan tutar aynıdır.
* **Erken erişim:** etkinlikte genel satış başlangıcı (yeni alan), aralıkta en uzak rezervasyon tarihi (yeni alan). Üye
  planındaki süre kadar önce ya da ileri gider. Alan boşsa bugünkü davranış sürer.
* **Kota:** müşterinin bir sağlayıcıda aynı anda açık tutma sayısı. Bir taban sınır, plan bunu yükseltir. Taban değer ve atomik
  sayım step-15.5'in kararı.

### 6. Ücret payment'tan

* `payment` bir **konu** kazanır: rezervasyon ya da üyelik dönemi. `booking_id` boş olabilir hâle gelir, ikisinden tam biri dolu
  olur (`CHECK`), etkin ödeme konu başına tekildir. Genişlet-daralt göçüyle.
* Üyelik ödemesi **ayrı komut ve olay şemaları, ayrı topic'ler** kullanır. `payment.commands` ve `payment.events` değişmez:
  saga ve raporlama üyelik ücretini rezervasyon sanmaz.
* Dönem başına ödeme anahtarı `üyelik + dönem`'den türer; yenileme işi yeniden çalışsa da ücret bir kez alınır. Yenileme Quartz ile
  ([ADR-0044](0044-zamanlanmis-isler-quartz-cluster.md)).

### Alt adımlar

| Adım | Kapsam | Kalite / test |
|---|---|---|
| step-15.2 (#89) | Kayıt: realm ayarları, hash'li tohum şifreleri, SMTP, müşteri uygulamasında "Kayıt ol" | Kayıttan `CUSTOMER` token'ına IT ve Playwright |
| step-15.3 (#90) | `membership-service` ve sürümlü plan kataloğu | Sahiplik (404), yayınlanan sürüm değişmez |
| step-15.4 (#91) | Üye olma, durum makinesi, payment'ın konusu, `membership.events` | Çift istek tek ödeme; rezervasyon sözleşmeleri aynı |
| step-15.5 (#92) | inventory: yerel kopya, indirim, erken erişim, kota | Üç türde IT, önce/sonra Gatling |
| step-15.6 (#93) | Yenileme, `PAST_DUE`, bitiş, bildirimler | Başarısız ödeme, iki kopyada tek ödeme |
| step-15.7 (#94) | Ekranlar (müşteri, sağlayıcı, ADMIN) ve raporlar | Playwright, axe, iki sağlayıcı ayrımı |
| step-15.8 (#95) | Veri dışa aktarma, hesap silme, koşulların kabulü | Silinen e-posta hiçbir yerde yok |

### AWS'de

Keycloak'ın SMTP'si Amazon SES olur; kimlik bilgisi Secrets Manager'dan. `membership-service` öbür servisler gibi bir görev;
topic'in sıkıştırma ayarı MSK'de aynıdır.

### Sonuçlar

* İyi, çünkü tutma yolu yeni bir ağ çağrısı kazanmaz; `membership-service` kapalıyken rezervasyon ve var olan indirimler sürer.
* İyi, çünkü yetki, ödeme ve rapor anahtarı aynı kalır.
* İyi, çünkü şifre ve e-posta doğrulama kodu yazılmaz.
* Kötü, çünkü bütün sağlayıcılarda geçen tek bir üyelik yok. İstenirse indirimin bedelini kimin karşıladığı önce kararlaştırılmalı.
* Kötü, çünkü üye olduktan sonraki ilk saniyelerde indirim görünmeyebilir. Ekran üyelik etkinleşince bunu söyler; ölçüm step-15.5'te.
* Kötü, çünkü bir servis, iki topic grubu ve inventory'de bir tablo daha.
* Kötü, çünkü `payment` göçü canlı bir tabloda zorunlu bir sütunu gevşetiyor.

### Doğrulama

Realm dosyasının kopyasıyla, repo dışında, Keycloak 26.8.2 (`start-dev`) ve Mailpit ile (2026-12-29):

| Deney | Sonuç |
|---|---|
| Yalnızca `registrationAllowed: true` | Kullanıcı e-postası doğrulanmadan token aldı (`email_verified: false`); roller `default-roles-reservation`, `offline_access`, `uma_authorization`; **`CUSTOMER` yok** |
| Şifre politikası + düz `test` şifreli tohum kullanıcılar | Keycloak açılmadı: `invalidPasswordMinLengthMessage` |
| Şifre politikası + hash'li (`pbkdf2-sha512`) tohum şifreleri | Realm yüklendi; `ayse` / `test` hâlâ giriyor (200) |
| Dört ayar birlikte, kayıt akışı | Form şifre sormuyor; şifre e-posta doğrulandıktan sonra belirleniyor. Doğrulamadan önce token 400, kısa şifre reddedildi; sonunda `email_verified: true` ve `CUSTOMER` var |

Fiyatın ayrışması ve ödemenin rezervasyona bağlılığı koddan okundu, çalıştırılarak denenmedi. İlk karşılığı step-15.5'in testidir.

CI (`dd3ffc3`, koşu 52451696250) yeşil. Kod değişmedi; koşu var olan testleri doğrular, bu kararları değil.

## Seçeneklerin Artı ve Eksileri

### Üyeliğin sahibi

* **Sağlayıcı (seçilen):** indirimi veren bedelini de öder; var olan sahiplik modeli yeter. Müşteri her sağlayıcıya ayrı üye olur.
* **Platform:** müşteri için basit, tek üyelik. Sağlayıcılarla mahsuplaşma ve platformun kendi gelir kaydı gerekir; ikisi de yok.
* **İkisi birden:** en esnek. Üst üste binen indirimlerin önceliği gibi kuralları baştan ister.

### Kayıt

* **Keycloak (seçilen):** doğrulama, politika, sıfırlama ve sonra MFA hazır. Form Keycloak'ın temasında.
* **Uygulama içi API:** ekran bizim. Şifre bizim servisten geçer, geniş yetkili bir Admin API hesabı gerekir, doğrulama akışı elle yazılır.

### Servis

* **Ayrı servis (seçilen):** üyeliğin kendi yaşam döngüsü ve zamanlanmış işleri var. Bir dağıtım birimi daha.
* **inventory'nin içinde:** kopya gerekmez. Ücret ve yenileme stok servisine girer, sıcak yolun servisi büyür.

### Üyeliğin öğrenilmesi

* **Olayla yerel kopya (seçilen):** ek ağ çağrısı yok, kaynak servis kapalıyken çalışır; kopyalama ve alıcıda durum tutma bedeli var.
* **Token claim'i:** en ucuz. Token 300 saniye geçerli, üyelik o kadar bayat kalır; sağlayıcı başına avantajlar token'ı büyütür.
* **HTTP çağrısı:** en taze. Tutmanın gecikmesi ve erişilebilirliği `membership-service`'e bağlanır.

### Ücret

* **Ayrı şemalar (seçilen):** eski tüketiciler etkilenmez. İki dinleyici.
* **Üyelik kimliğini `bookingId`'ye yazmak:** göç yok. Raporlama üyelik ücretini rezervasyon geliri sayar, alanın anlamı bozulur.
* **Ayrı tablo:** rezervasyon ödemesine dokunulmaz. Ödeme durum makinesi, takılı ödeme işi ve iade kodu ikinci kez yazılır.

## Ek Bilgiler

* [Keycloak 26.8.4, Server Administration Guide](https://www.keycloak.org/docs/26.8.4/server_admin/): kayıt, varsayılan roller, hesap
  silme. Varsayılan rollerin davranışı belgeden değil, yukarıdaki deneyden alındı.
* [Martin Fowler, What do you mean by "Event-Driven"?](https://martinfowler.com/articles/201701-event-driven.html):
  Event-Carried State Transfer; dayanıklılık ve gecikme kazancı, kopya ve alıcıda karmaşıklık bedeli.
* [Stripe, Manage prices](https://docs.stripe.com/products-prices/manage-prices): fiyatın tutarı API'de değiştirilemez, yenisi
  oluşturulur; sürümlü planın örneği.
* [Stripe, How subscriptions work](https://docs.stripe.com/billing/subscriptions/overview): `incomplete`, `past_due` ve ilk ödeme penceresi.
* [Stripe, Cancel subscriptions](https://docs.stripe.com/billing/subscriptions/cancel): dönem sonunda iptal.
