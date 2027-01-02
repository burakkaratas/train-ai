---
status: "proposed"
date: 2026-12-30
decision-makers: [proje ekibi]
---

# Kişisel veri: e-posta yalnızca Keycloak'ta; hesap silme onu siler, servislerde takma kimlik kalır

## Bağlam

Kullanıcı verisini alabilmeli ve hesabını silebilmeli (#95). Kabul ölçütü sert: silinen e-posta hiçbir serviste, raporda ve Kafka'da
görünmez. Bugün e-posta giriş token'ından `booking.contact_email` ve `membership.contact_email` sütunlarına, oradan outbox'a,
`booking.events` ve `membership-notice.events` topic'lerine ve onların DLT'lerine kopyalanıyor. Kafka'da tek kayıt silinemez.

## Seçenekler

* **E-postanın yeri:** yalnızca Keycloak'ta, bildirim gönderilirken okunur (önerilen) · kopyalar kalır, silme olayı temizler, topic'ler
  kısa saklanır · kopyalar kişi başına anahtarla şifrelenir, silmede anahtar yok edilir
* **Silmeyi kim yürütür:** membership-service'te bir istek ve zamanlanmış iş (önerilen) · Keycloak'ın kendi "hesabı sil" eylemi
* **Koşulların kabulü:** Keycloak'ın kayıt formundaki onay adımı (önerilen) · kendi tablomuz

## Karar (öneri; sorulmadı, önerilen seçildi)

* **E-posta olaylardan ve tablolardan çıkar.** notification-service alıcının adresini ve dilini gönderirken Keycloak'tan okur. ADR-0072 ve
  ADR-0106 bunu yetki ve bağımlılık yüzünden elemişti. Silme koşulu dengeyi değiştirir: kopya yoksa temizlenecek yer de yoktur.
* **Kullanıcı yoksa (404) bildirim atlanır**, hata sayılmaz. Keycloak'a ulaşılamazsa var olan yeniden deneme ve DLT işler.
* **Var olan kayıtlar göçle temizlenir** (booking `V14`, membership `V5`). Sütunlar bu sürümde kalır: göç yeni sürümün ilk podunda çalışır, eski
  podlar o sırada bu sütunlara yazıp onlardan okur. Eski podun geçişte yazdığı adres, sütunla birlikte sonraki sürümün daraltmasında gider.
* **`BookingEvent.recipient` boş kayıt olarak kalır.** Varsayılanı olmadığı için `FULL_TRANSITIVE` alanın çıkarılmasına izin vermez; içindeki
  iki alan (`email`, `locale`) çıktı.
* **Denetim kaydında e-posta biçimindeki ad yerine kullanıcı kimliği yazılır**, eski satırları platformun `V6` göçü düzeltir. Kendi kaydolan
  kullanıcının adı e-postasıdır (ADR-0102) ve denetim satırı silinemez. `actor_id` değişmez, kimin yaptığı kaybolmaz.
* **Eski olaylar süresiyle gider.** Gönderilmiş outbox satırı 7 gün, Kafka'nın varsayılanı da 7 gün. Kafka süreyi segment kapandıktan sonra
  saydığı için (varsayılan segment ömrü de 7 gün) az yazılan topic'te bu iki haftayı bulabilir. Gönderilemeyen outbox satırlarını
  (`failed_at` dolu) temizlik işi silmez: dağıtımdan sonra elle bakılır.
* **Dağıtım sırası:** önce notification-service, sonra booking ve membership. Ters sırada eski notification adressiz olayı alıcısız sayar ve
  bildirimi atlar.
* **Alıcı önbelleğe alınmaz:** önbellek, silinen adresi süresi dolana kadar yaşatırdı.
* **Admin API token'ı ayrı bir istemci kaydından** (`keycloak-admin`): aynı servis hesabı, `kc-admin-api` kapsamıyla. Öbür servislere giden
  token bu kapsamı taşımaz.
* **`MembershipNoticeEvent`'e `customerId` eklendi** (varsayılan `null`). Alandan önce yazılmış mesajın alıcısı bulunamaz; uyarıyla atlanır.
* **Hesap silme:** istek kaydedilir, üyelikler biter, Keycloak kullanıcısı silinir. İkinci silme 404 döner ve başarı sayılır; iş bu
  yüzden güvenle yeniden denenir.
* **Rezervasyon ve ödeme kayıtlarında `customer_id` kalır.** Kullanıcı silinince kimliği bir kişiye bağlayan kayıt sistemde kalmaz.
* **Koşulların kabulü** kayıtta zorunlu; Keycloak anını kullanıcının `terms_and_conditions` özniteliğine yazar.

### Doğrulama

Ön deney (2026-12-30, geçici Keycloak 26.8.2):

| Denetim | Sonuç |
|---|---|
| `view-users` rollü servis hesabı, `kc-admin-api` kapsamı olmadan | 401. 26.8.2'den beri Admin API kendi `aud`'unu ister |
| Aynı hesap, kapsamla | Kullanıcıyı okur (200), silemez (403) |
| `manage-users` rollü servis hesabı | Siler (204); ikinci kez 404 |
| Rolü ve kapsamı olmayan servis hesabı | 401 |
| Kayıt, onay kutusu işaretlenmeden | Kullanıcı oluşmaz |
| Kayıt, onayla | `terms_and_conditions` özniteliğinde kabul anı |

Realm dosyasından içe aktarma (2026-12-30, geçici Keycloak 26.8.2):

| Denetim | Sonuç |
|---|---|
| İstemciye yalnızca `optionalClientScopes` yazmak | Varsayılan kapsamları boşalır (`roles`, `basic`); bu yüzden `defaultClientScopes` da açıkça yazılı |
| `authenticationFlows`'a yalnızca kayıt akışını yazmak | Öbür yerleşik akışları Keycloak kendisi kurar |
| Koşul metni | `localizationTexts.termsText` kayıt formunda iki dilde görünür |

## Kaynaklar

* [Keycloak yükseltme rehberi: Admin API'de audience denetimi (26.8.2)](https://github.com/keycloak/keycloak/blob/26.8.2/docs/documentation/upgrading/topics/changes/changes-26_8_2.adoc)
* [Kişisel Verilerin Silinmesi, Yok Edilmesi veya Anonim Hale Getirilmesi Hakkında Yönetmelik](https://www.kvkk.gov.tr/Icerik/5441/KISISEL-VERILERIN-SILINMESI-YOK-EDILMESI-VEYA-ANONIM-HALE-GETIRILMESI-HAKKINDA-YONETMELIK)
* [Kafka'da silme hakkı: saklama, mezar taşı, anahtar yok etme](https://conduktor.io/blog/gdpr-kafka-right-to-erasure)
