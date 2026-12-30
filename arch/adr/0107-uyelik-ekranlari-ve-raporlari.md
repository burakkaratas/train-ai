---
status: "accepted"
date: 2026-12-30
decision-makers: [proje ekibi]
---

# Üyelik ekranları ve raporları: sağlayıcı üyeyi numarasıyla görür, plan geliri ayrı raporlanır

## Bağlam ve Problem

Üyelik çalışıyor ([ADR-0104](0104-uyelik-ve-ucreti.md), [ADR-0105](0105-uyeligin-rezervasyona-etkisi.md),
[ADR-0106](0106-uyelik-yenileme-ve-bildirimleri.md)) ama yalnızca API'den. Bu adım müşteri, sağlayıcı ve yönetici ekranlarını ve
sağlayıcının sorduğu üç sayıyı ekler: kaç üyem var, kaçı ayrılıyor, planlar ne kazandırıyor (#94).

Açık kalanlar: sağlayıcı üyesi hakkında ne görsün, ayrılma oranı nasıl hesaplansın, plan geliri var olan gelir raporuna girsin mi,
sayılar nereden okunsun, indirim tutma özetinde nasıl görünsün.

## Karar Etkenleri

* Sağlayıcı yalnızca işine gereken veriyi görür; iki sağlayıcı birbirinin üyesini görmez.
* Rezervasyonun gelir raporu ve mutabakatı ([ADR-0087](0087-okuma-modeli-tazelik-ve-mutabakat.md)) değişmez.
* Rapor membership-service'i yormaz; kapalıyken de okunur.
* Ekrandaki tutar ile ödenen tutar aynıdır.

## Değerlendirilen Seçenekler

* **Üye listesi:** üyelik numarası ve durumu (seçilen) · ad ve e-postayla
* **Ayrılma oranı:** dönemin başındaki üyelere göre (seçilen) · dönem içinde katılanlar da paydada
* **Plan geliri:** ayrı tablo ve uç nokta (seçilen) · var olan gelir raporunda ayrı satır
* **Üye sayıları:** olaylardan, okuma modelinde (seçilen) · membership-service'in tablosundan · her durum değişikliğini saklayarak
* **Tutma özetinde indirim:** ekrandaki fiyatla farkı (seçilen) · sunucunun liste fiyatını da dönmesi

## Karar

Kararlar kullanıcıya sorulmadı, önerilen seçildi.

### 1. Sağlayıcının gördüğü

* `GET /api/v1/plans/{id}/members`: planın sahibi ve `ADMIN`. Yanıtta üyelik numarası, durum, plan sürümü, başlangıç, dönem sonu ve
  iptalin istenip istenmediği var. **Müşterinin kimliği, adı ve e-postası yok.** Numarayı müşteri de kendi ekranında görür; destek
  isteyen üye onu söyler.
* Başkasının planı `404 MBR-BUS-0001`, planın öbür komutlarındaki gibi ([ADR-0103](0103-uyelik-plani-surumleri.md)).
* İlk ücreti hiç alınmamış üyelik listede ve raporda sayılmaz.

### 2. Raporlar

| Uç nokta | Ne döner |
|---|---|
| `GET /api/v1/reports/memberships` | Şimdiki üye, ücreti geciken, ayrılacak; aralıkta katılan, ayrılan; ayrılma oranı. Toplam ve plan başına |
| `GET /api/v1/reports/membership-revenue` | Gün ve para birimi başına alınan üyelik ücretleri |

* **Ayrılma oranı** = aralığın başındaki üyelerden aralıkta ayrılanlar ÷ aralığın başındaki üyeler. Başta üye yoksa oran `null`dur,
  sıfır değil: sıfır "kimse ayrılmadı" diye okunurdu.
* Plan geliri `/reports/revenue`'ya girmez. O rapor rezervasyonların net geliridir ve mutabakatla payment'a karşı denetlenir.
* Kapsam öbür raporlardaki gibi: `ReportScope` ve ClickHouse'ta satır politikası
  ([ADR-0084](0084-clickhouse-satir-politikasi.md)).

### 3. Okuma modeli

* `membership_current`: üyeliğin son hali, `membership.events`'ten; tekilleştirme olaydaki sürümle
  ([ADR-0082](0082-okuma-modelinin-beslenmesi.md)). Katılma ve ayrılma anları satırda durduğu için geçmiş dönemin sayıları da bu tek
  satırdan çıkar. Topic sıkıştırılmış olduğu için tablo baştan kurulabilir.
* `fact_membership_payment`: alınan ücretler, `membership-payment.events`'ten.
* Müşterinin kimliği okuma modeline **yazılmaz**.
* Önceden hesaplama yok: üyelik sayısı rezervasyona göre küçüktür, sorgu `FINAL` ile ham tablodan okur. Milyonlarca üyelikte
  [ADR-0083](0083-onceden-hesaplama-materialized-view.md)'teki yenilenen görünüm eklenir.
* Olaylara boş olabilen alanlar eklendi: `MembershipEvent.startedAt`; `MembershipPaymentEvent.providerId`, `amount`, `currency`. Eski
  `membership.events` kaydında başlangıç yoksa üyelik numarasının (UUIDv7) anı kullanılır. Tutarsız eski ücret olayı DLT'ye gider.

### 4. Ekranlar

* **Müşteri:** planlar (etkinlik ve kaynak sayfasından sağlayıcının planlarına bağlantı), üye olma, üyeliklerim, yeniden ödeme, iptal.
  Ücretin sonucu rezervasyondaki gibi 202 + sorgu ile beklenir ([ADR-0099](0099-musteri-odeme-ve-rezervasyonlarim.md)).
* **Tutma özeti:** toplam artık sunucunun döndüğü tutardır; "Üyelik indirimi" satırı ekrandaki liste fiyatıyla farktır. Etkinlik
  sayfası toplamı liste fiyatından kendisi hesaplıyordu: üye indirimsiz toplam görüp indirimli ödüyordu.
* **Sağlayıcı:** planlar, yeni sürüm, kapatma, üyeler; raporlarda üyelik bölümü. Planın adı okuma modelinde yok, membership-service'ten
  okunur.
* **Yönetici:** backoffice'te "Üyelikler": bütün sağlayıcıların sayıları ve plan geliri, seçilen planın üyeleri.
* Üyelik sayfaları ilk yüke dahil. Ayrı parçaya bölmek denendi: müşteride 0,3 kB kazandırdı, sağlayıcıda 0,3 kB büyüttü.

### AWS'de

Yeni altyapı yok. İki yeni tüketici MSK'dan okur, tablolar ClickHouse'ta.

### Sonuçlar

* İyi, çünkü sağlayıcı üyesinin kişisel verisini hiç almaz: hesap silinirken (#95) sağlayıcı ekranında ve okuma modelinde temizlenecek
  bir şey yok.
* İyi, çünkü rezervasyon geliri, raporu ve mutabakatı bu adımdan etkilenmedi.
* Kötü, çünkü sağlayıcı üyesine ulaşamaz ve onu adıyla arayamaz. Duyuru gerekirse sistem üzerinden gönderilmeli.
* Kötü, çünkü gecelik mutabakat üyelikleri ve ücretlerini kapsamaz: okuma modelinde eksik bir ücret kendiliğinden fark edilmez.
* Kötü, çünkü üyelik satırı son hali tutar: "geçen ay kaç kişinin ücreti gecikmişti" sorusu yanıtlanamaz.
* Kötü, çünkü bu adımdan önce alınan üyelik ücretleri plan gelirinde yok; olayları tutarsız.

### Doğrulama

Yerelde (2026-12-30):

| Denetim | Sonuç |
|---|---|
| Tam build | `reporting-service` (100 birim, 156 entegrasyon, 13 sözleşme), `membership-service` (84, 170, 7), `payment-service` (71, 178, 13), `backoffice-service` (17, 11). Üç serviste ısınma testi (`SecurityBaselineIT`) kind duraklatılmışken düştü, kind açıkken geçti |
| PIT | reporting 83/89, membership 160/168, payment 62/62 |
| `MembershipReportIT`, `RowPolicyIT` | Gerçek ClickHouse: sayılar, ayrılma oranı, plan geliri; bir sağlayıcı ötekinin satırını okuyamaz |
| `MembershipQueryPlanIT` | Planın üyeleri kısmi indeksten, sıralama yapılmadan (100 plan, 20.000 üyelik) |
| Sözleşme testleri | `inventory-service` ve `notification-service` yeni olay alanlarından etkilenmedi |
| Ön yüz | Vitest: müşteri 52, sağlayıcı 30, paketler 20 test. JS bütçesi: müşteri 161,2/165 kB, sağlayıcı 159,5/161 kB |
| `oasdiff` (step-15.6'ya göre) | Kırıcı değişiklik yok |
| `check-charts.sh` | Geçti |
| Kır ve gör | 4/4 düştü ([step-15.7](../steps/step-15.7.md)) |
| Playwright (`membership.spec.ts`, axe, 320 px), smoke (üyelik raporu) | CI'da geçti; smoke compose'da ve kind'da |

CI: ilk koşu (`9d171f2`) iki build'de düştü: reporting-service'te bir dosyanın biçimi ve ayın son iki gününde düşen eski bir booking plan
testi. `d8973a4` ikisini de düzeltti (koşu 52740349213): 34 işten 32 geçti, 2 atlandı (yalnızca PR'da koşanlar). kind işi ilk denemede
düştü, yeniden koşulunca geçti: PostgreSQL'in 1 saniyelik sondası yük altında veritabanını yeniden başlatmıştı. Süre sonraki commit'te
(`837999a`) 5 saniye oldu.

## Seçeneklerin Artı ve Eksileri

### Üye listesi

* **Numara ve durum (seçilen):** amaç üyeliği yönetmek; bunun için kimlik gerekmez. Veri en aza indirme ilkesine uyar.
* **Ad ve e-posta:** sağlayıcı üyesine kendisi yazabilir. Her sağlayıcı kişisel veri alıcısı olur; silinen hesap onun ekranında ve
  dışa aktardığı dosyada kalır.

### Ayrılma oranı

* **Başındaki üyelere göre (seçilen):** pay paydanın parçası, oran 1'i geçmez. Dönem içinde katılıp ayrılan oranda görünmez, ama
  "ayrılan" sayısındadır.
* **Katılanlar da paydada:** Stripe Billing böyle sayar: pencerede başlayıp biten abonelik hem payda hem paydadadır. Hızlı büyüyen bir
  planda ayrılmayı düşük gösterir.

### Plan geliri

* **Ayrı uç nokta (seçilen):** var olan rapor ve mutabakatı değişmez. Ekran iki istek yapar.
* **Gelir raporunda satır:** tek istek. "Net gelir" iki farklı şeyin toplamı olur; mutabakat üyelik ödemesini de öğrenmek zorunda kalır.

### Üye sayıları

* **Okuma modelinde son hal (seçilen):** kapsam, önbellek ve satır politikası hazır. Birkaç saniye geriden gelir.
* **membership-service'ten:** anında. Rapor yükü ücret alan veritabanına biner; her servise ayrı rapor kodu
  ([ADR-0078](0078-okuma-modeli-cqrs-rapor-katalogu.md) bunu elemişti).
* **Her değişikliği saklamak:** geçmişteki her durum sorulabilir. Topic sıkıştırılmış olduğu için eski haller silinir, tablo baştan
  kurulamaz.

### Tutma özetinde indirim

* **Ekrandaki fiyatla fark (seçilen):** API değişmez. Fark yalnızca gösterilir, ödenen tutar sunucunundur.
* **Sunucu liste fiyatını döner:** hesap tek yerde. Üç tutma türünün yanıtına, saklanan tutmaya ve sözleşmelere alan ekler.

## Ek Bilgiler

* [Stripe, Calculating churn rate in Billing](https://support.stripe.com/questions/26646ee8-d686-4da0-a777-49741f249522)
* [ICO, Data minimisation](https://ico.org.uk/for-organisations/uk-gdpr-guidance-and-resources/data-protection-principles/a-guide-to-the-data-protection-principles/data-minimisation/)
* [ClickHouse, ReplacingMergeTree](https://clickhouse.com/docs/engines/table-engines/mergetree-family/replacingmergetree)
