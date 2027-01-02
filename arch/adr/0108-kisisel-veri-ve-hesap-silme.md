---
status: "accepted"
date: 2027-01-02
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
* **Dışa aktarma:** ekran, servislerin kullanıcıya zaten açık uçlarını okuyup tek dosya yapar (önerilen) · bir servis öbürlerinden toplar
* **Koşulların kabulü:** Keycloak'ın kayıt formundaki onay adımı (önerilen) · kendi tablomuz

## Karar (sorulmadı, önerilen seçildi)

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
* **Hesap silme:** `DELETE /api/v1/account` isteği kaydeder (202). Zamanlanmış iş önce açık üyelikleri bitirir, sonra Keycloak
  kullanıcısını siler. İkinci silme 404 döner ve başarı sayılır; iş bu yüzden güvenle yeniden denenir.
* **Ücretinin sonucu beklenen üyelik varken silinmez:** para alınmışken üyelik kapanmaz (ADR-0104). İstek bir dakikada bir yeniden
  denenir. Biten üyeliğin kalan dönemi iade edilmez; onay penceresi bunu söyler.
* **Rezervasyonlar iptal edilmez.** Geçerli kalırlar ama sahibi artık onları göremez; ekran önce iptal etmesini ister.
* **Sağlayıcı ve yönetici hesabını buradan silemez** (409): etkinliklerinde başkalarının rezervasyonları var.
* **Silinmesi istenmiş hesap yeni üyelik açamaz.** Access token kullanıcı silindikten sonra da süresi dolana kadar (5 dakika) geçerlidir.
  Üye olma ile silme isteği müşteri başına bir danışma kilidiyle sıraya girer.
* **Dışa aktarma ekranda birleşir:** kişisel veri (`GET /api/v1/account`), rezervasyonlar ve üyelikler tek JSON dosyası. Bir parça
  okunamazsa dosya inmez. Yeni servisler arası yetki gerekmedi.
* **Koşulların kabulü** kayıtta zorunlu; Keycloak anını kullanıcının `terms_and_conditions` özniteliğine yazar. Bunun için realm'de
  `TERMS_AND_CONDITIONS` eylemi açık olmalı (Doğrulama).

### Ne kalır, ne kadar

| Kayıt | Silmeden sonra | Dayanak |
|---|---|---|
| Ad, e-posta, dil, giriş | Silinir | KVKK m.7/1 |
| Rezervasyon, ödeme, üyelik | `customer_id` ile kalır; ad ve e-posta hiç yazılmaz | KVKK m.5/2 (ç); TTK m.82/5: 10 yıl, takvim yılının bitişinden (82/6). VUK m.253'teki 5 yıl bunun içinde |
| Silme isteği (`account_deletion`) | Kimlik, istek ve bitiş anı | Yönetmelik m.7/3: silme işleminin kaydı en az 3 yıl |

Yönetmelik m.12 talebin 30 günde sonuçlanmasını ister; burada dakikalar sürer. `customer_id` takma kimliktir, kayıtlar
anonimleştirilmiş sayılmaz: bu yüzden dayanakları ayrıca yazılı. Tablo hukuki görüş yerine geçmez; canlıya çıkmadan bir hukukçu
bakmalı.

### Bilinen sınırlar

* 10 yılı dolan kayıtları silen iş yok; en eski kayıt 2026'dan.
* Ad ve e-posta, web-bff'in Redis oturumunda da durur (OIDC kimliği). Silme ekranı çıkış düğmesini gösterir. Başka cihazdaki oturum
  kullanılmazsa 30 dakikada düşer.
* Keycloak'ın ve PostgreSQL'in yedekleri bu kararın dışında.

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

Kabul anı (2027-01-02, geçici Keycloak 26.8.2, kayıt formundan gerçek kayıt). Yukarıdaki ön deney özniteliği dolu görmüştü, ama
realm dosyasında eylem kapalıydı ve `53f545a` kabul anını hiç saklamıyordu:

| Realm | Kullanıcının öznitelikleri |
|---|---|
| Kutu zorunlu, `TERMS_AND_CONDITIONS` eylemi kapalı (varsayılan) | Boş. Profilde gizli de değil: yönetilmeyen öznitelikler açılınca da yok |
| Kutu zorunlu, eylem açık | `terms_and_conditions` dolu, servis hesabı okur |
| Eylem sonradan açılınca eski kayıt | Boş kalır: geçmiş kabul geri gelmez |

Realm dosyasındaki eylem listesi Keycloak'ın varsayılan 14 eyleminin tamamıdır; yalnızca biri açıldı.

Bütünü (2027-01-02):

| Denetim | Sonuç |
|---|---|
| Silinen e-posta membership-service'in hiçbir tablosunda yok, outbox dahil (`AccountApiIT`) | Geçti |
| Kayıt, indirme, silme, bir daha girememe (`account.spec.ts`) | Compose'da ve kind'da geçti |
| `oasdiff` (step-15.7'ye göre) | Kırıcı değişiklik yok |
| `check-charts.sh` | Geçti |
| Kır ve gör | 4/4 düştü ([step-15.8](../steps/step-15.8.md)) |

CI (`7eecf4a`, koşu 53276059185) yeşil, ilk denemede: 34 işten 32 geçti, 2 atlandı (yalnızca PR'da koşanlar).

**Güncelleme (2027-01-02, #97, [step-15.9](../steps/step-15.9.md)):** sütunlar kalktı (booking `V15`, membership `V7`). Yukarıdaki "adres sütunla
birlikte gider" eksikti: PostgreSQL `drop column`'da satırı yeniden yazmaz, değer diskte kalır (ölçüldü). Göç önce değeri boşaltır, sonra
sütunu kaldırır; ölü satırlar için dağıtımdan sonra `vacuum` çalıştırılır.

**Güncelleme (2027-01-02, #98):** süresi dolan kayıtları silen iş geldi, varsayılan kapalı: [ADR-0109](0109-saklama-suresi-dolan-kayitlar.md).

## Kaynaklar

* [6698 sayılı KVKK, m.5, m.7](https://www.mevzuat.gov.tr/mevzuatmetin/1.5.6698.pdf)
* [6102 sayılı TTK, m.82](https://www.mevzuat.gov.tr/mevzuatmetin/1.5.6102.pdf)
* [VUK m.253, TÜRMOB özeti](https://www.turmob.org.tr/BasinOdasi/BasinArsiv/Detay/9682a497-ca2e-487e-abb6-fe3440cdfa69/vuk-a-gore-defter-ve-belgelerin-saklanma-sureleri-ve-ozellikli-durumlar) (ikincil kaynak; resmî metne ulaşılamadı)

* [Keycloak yükseltme rehberi: Admin API'de audience denetimi (26.8.2)](https://github.com/keycloak/keycloak/blob/26.8.2/docs/documentation/upgrading/topics/changes/changes-26_8_2.adoc)
* [Kişisel Verilerin Silinmesi, Yok Edilmesi veya Anonim Hale Getirilmesi Hakkında Yönetmelik](https://www.kvkk.gov.tr/Icerik/5441/KISISEL-VERILERIN-SILINMESI-YOK-EDILMESI-VEYA-ANONIM-HALE-GETIRILMESI-HAKKINDA-YONETMELIK)
* [Kafka'da silme hakkı: saklama, mezar taşı, anahtar yok etme](https://conduktor.io/blog/gdpr-kafka-right-to-erasure)
