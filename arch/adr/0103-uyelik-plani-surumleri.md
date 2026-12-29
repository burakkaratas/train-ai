---
status: "accepted"
date: 2026-12-29
decision-makers: [proje ekibi]
---

# Üyelik planı: taslak yok, yayınlanan sürüm yalnızca eklenir, yürürlükteki sürüm en büyük numaradır

## Bağlam ve Problem

[ADR-0101](0101-uyelik-modeli.md) üyeliği ayrı bir `membership-service`'e verdi ve planın sürümlü olmasını istedi: üye, ödediği
dönemin sonuna kadar girdiği koşullarda kalır. Bu adım servisi kurar ve plan kataloğunu ekler (#90). Açık kalanlar: sürüm nasıl
saklansın, "yürürlükteki sürüm" nereden bilinsin, taslak olsun mu, başkasının planını değiştirmek isteyen ne görsün.

## Karar Etkenleri

* Yayınlanmış bir sürümün ücreti, kodda hata olsa da değişemesin.
* Aynı plana aynı anda gelen iki değişiklik birbirini ezmesin.
* Sahiplik kuralı domain'de olsun ([ADR-0014](0014-yetkilendirme-rol-ve-sahiplik.md)).
* Sonraki adımlar (üye olma, indirim) yalnızca plan kimliği ve sürüm numarasını saklasın.

## Değerlendirilen Seçenekler

* **Sürümün saklanması:** ayrı, yalnızca eklenen tablo (seçilen) · planı güncelleyip eskisini geçmiş tablosuna kopyalamak · koşulları her üyeliğe kopyalamak
* **Yürürlükteki sürüm:** en büyük numara (seçilen) · `plan` tablosunda sürüm numarası sütunu
* **Taslak:** yok (seçilen) · etkinlikteki gibi `DRAFT` ve yayınlama
* **Başkasının planı:** 404 (seçilen) · 403

## Karar

Kararlar kullanıcıya sorulmadı, önerilen seçildi.

* **İki tablo.** `plan` (sahip, ad, kapanış) ve `plan_version` (ücret, dönem, avantajlar), anahtarı `(plan_id, number)`. Depoda
  sürümü değiştiren bir metot yok; göç uygulamanın rolünden `plan_version` üstündeki `UPDATE` ve `DELETE` yetkisini de geri alır.
* **Yürürlükteki sürüm numarası en büyük olandır**; ayrıca yazılmaz. Okuma her plan için birincil anahtarın sonundan bir satırdır.
* **Taslak yok.** Plan açılınca 1. sürümü yayındadır. Yapılabilecek iki değişiklik var: yeni sürüm ve kapatma. Kapatılan plan
  listeden düşer, kimliğiyle okunur, yeniden açılmaz. Ad değişmez.
* **Yeni sürümün gövdesi koşulların tamamıdır.** Verilmeyen avantaj önceki sürümden gelmez. Koşullar aynıysa 409
  (`MBR-BUS-0003`): yinelenen istek boş sürüm açmaz.
* **Eşzamanlılık:** plan satırı kilitlenir, sonra ayrı bir sorguyla okunur. `ETag` planın değişme sayısıdır (`revision`), sürüm
  numarası değil: kapatma da onu artırır. `If-Match` isteğe bağlı ([ADR-0028](0028-eszamanlilik-satir-kilidi-ve-surum.md)).
* **Başkasının planını değiştirmek 404** (`MBR-BUS-0001`). Sahiplik `If-Match`'ten önce denetlenir. Yönetici muaftır.
* **Sınırlar:** ücret sıfırdan büyük, dönem 1–12 ay, indirim %0–99, erken erişim 0–720 saat, açık tutma kotası 1–100 ya da boş
  (sistemin taban sınırı, step-15.5). Ücretsiz plan ve %100 indirim yok: payment sıfır tutar almaz.
* **API:** `POST /api/v1/plans`, `POST /plans/{id}/versions`, `POST /plans/{id}/close`; `GET /plans` (`providerId`, `mine`),
  `GET /plans/{id}`, `GET /plans/{id}/versions`. Değiştirme `PROVIDER`, okuma `CUSTOMER`.
* **Servis:** port 8089, şema `membership`, Redis öneki `membership` (hata kataloğunun kopyası). Kafka yok; ilk olay step-15.4'te.

### Kopya sayısı ve bağlantı bütçesi

Altıncı veritabanlı servis bütçeyi ([ADR-0073](0073-baglanti-ve-istemci-ayarlari.md)) büyüttü. `test`'te iki kopya 203 bağlantı isterdi, sınır 200;
bu yüzden `membership-service` orada tek kopya (193). `prod`'da iki kopya, örnek sınır 200'den 250'ye çıktı (223).

### AWS'de

Öbür servisler gibi: RDS'te ayrı şema ve roller, ElastiCache'te ACL kullanıcısı, sırlar Secrets Manager'dan. RDS'in `max_connections`
değeri en az 250 olmalı.

### Sonuçlar

* İyi, çünkü değişmezlik üç yerde: domain'de değiştiren işlem yok, depoda metot yok, veritabanında yetki yok.
* İyi, çünkü "yürürlükteki" ile "en son" ayrışamaz; tek kayıt var.
* Kötü, çünkü yanlış girilen ücret düzeltilemez, ancak yeni sürümle geçilir; hatalı sürüm geçmişte görünür kalır.
* Kötü, çünkü herkesin okuyabildiği bir plana 404 dönmek, okuyabilen sağlayıcıyı şaşırtabilir.
* Kötü, çünkü ileri tarihli sürüm ("ocakta zam") yok. Gerekirse `effective_from` sütunu ve en büyük numara kuralının değişmesi gerekir.
* Kötü, çünkü kind'da `membership-service` kopyası silinince kısa kesinti olur.

### Doğrulama

Yerelde (2026-12-29):

| Denetim | Sonuç |
|---|---|
| Birim ve mimari testleri, PIT | Geçti; 58 mutasyondan 53'ü yakalandı (%91). Kalan 5'i denetim kaydı çağrıları; onları `PlanApiIT` görür |
| `PlanApiIT` | 9 test geçti: başkasının planı 404, yeni sürümden sonra 1. sürüm aynı, veritabanı `UPDATE` ve `DELETE`'i reddediyor, kilidi bekleyen yayın sonraki numarayı alıyor |
| `PlanQueryPlanIT` | 20 000 plan, 60 000 sürüm: listeler `(provider_id, id)` ve birincil anahtardan, `Seq Scan` yok |
| `membership-service` ve `api-gateway` tam build | Geçti; `SecurityBaselineIT`'in ısınma testi kind kümesi duraklatılmışken ikisinde de düştü (8180 yanıtsız), küme açıkken `membership-service`'te ve CI'da ikisinde de geçti |
| `check-charts.sh` | Bağlantı bütçesi dev 143/200, test 193/200, prod 223/250; 177 kaynak geçerli |
| `terraform test` | 8 geçti |
| Kır ve gör: tek sorguda kilit · yetki geri alınmadı · sahiplik yok | 3/3 düştü (`arch/steps/step-15.3.md`) |
| Smoke (plan senaryosu), kind kurulumu | CI'da geçti: compose'da ve kind'da; on servis metrik gönderiyor |

CI: `d277a95` (koşu 52485456778) yeşil; 34 işten 32 geçti, 2 atlandı (yalnızca PR'da koşanlar). İlk koşu (`59b5469`) `platform-starter`'ın biçim denetiminde düştü.

## Seçeneklerin Artı ve Eksileri

### Sürümün saklanması

* **Yalnızca eklenen tablo (seçilen):** üyelik `(plan_id, number)` ile koşula bağlanır; yetkiyle korunabilir. Her okuma bir join.
* **Geçmiş tablosu:** güncel okuma tek tablodan. Ücret güncellenebilir bir satırda durur; kopyalama unutulursa geçmiş kaybolur.
* **Üyeliğe kopyalamak:** üyelik tek başına okunur. Müşterinin gördüğü plan ile kopyanın aynı olduğu kanıtlanamaz.

### Yürürlükteki sürüm

* **En büyük numara (seçilen):** ikinci bir kayıt yok. İleri tarihli sürüme uymaz.
* **Sütun:** ileri tarihli sürüme uyar. İki tablo birbirine yabancı anahtarla bağlanır, sütunun güncel kalması koda kalır.

### Başkasının planı

* **404 (seçilen):** #90'ın kabul ölçütü; `If-Match` yanıtı da planın değişip değişmediğini söylemez.
* **403:** inventory'nin yayınlanmış etkinlikte ve kaynakta verdiği yanıt. Plan herkese açık olduğundan bilgi sızdırmaz, iki servis
  aynı davranırdı.

## Ek Bilgiler

* [PostgreSQL 18, Read Committed](https://www.postgresql.org/docs/18/transaction-iso.html#XACT-READ-COMMITTED): kilidi bekleyen sorgunun hangi satırları yeniden okuduğu
* [ADR-0046](0046-rezervasyon.md): düz SQL ile depo
* [ADR-0088](0088-denetim-kaydi.md): komutların denetim kaydı
