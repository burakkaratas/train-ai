---
status: "accepted"
date: 2027-01-02
decision-makers: [proje ekibi]
---

# Saklama süresi dolan kayıtlar: platformda tek iş, serviste kural; varsayılan kapalı

## Bağlam ve Problem

[ADR-0108](0108-kisisel-veri-ve-hesap-silme.md) rezervasyon, ödeme ve üyelik kayıtlarını takma kimlikle 10 yıl, silme isteklerini en az 3
yıl tutar. Süresi dolanı silen bir şey yok (#98). KVKK m.7/1, işleme nedeni kalkan verinin silinmesini ister. İlk süre 2030'da dolar.

## Karar Etkenleri

* Silme geri alınamaz: erken silmek, geç silmekten kötüdür.
* Süreler hukuki; ADR-0108'deki tabloya henüz bir hukukçu bakmadı.
* Müşteri kimliği taşıyan her tablo kapsanmalı.
* İş yılda bir gerçekten siler; öbür günler bedeli sıfıra yakın olmalı.

## Değerlendirilen Seçenekler

* **İşin yeri:** platformda tek iş, serviste tablo başına kural (önerilen) · her serviste ayrı iş
* **Süre neyden sayılır:** kaydın son değişikliğinden (önerilen) · oluşturulmasından
* **Bölümlenmiş tablo:** satır silmek (önerilen) · partition düşürmek
* **Başlangıç durumu:** kapalı, hukukçu onayından sonra açılır (önerilen) · açık

## Karar (sorulmadı, önerilen seçildi)

* **Platform `RetentionPurge`, servis `RetentionRule` bildirir.** Kural tek bir silme cümlesidir; sınırı, partiyi (1000 satır) ve zamanı
  platform verir. Her gün 02:30 UTC'de, cluster'da tek kopyada.
* **Süre, son değişikliğin takvim yılı bitince başlar** (TTK m.82/6). 2026'nın kaydı 1 Ocak 2037'de silinir. Yılın sınırı Türkiye
  saatiyle: UTC ile 1 Ocak'ın ilk üç saatinde oluşan kayıt bir yıl erken silinirdi.
* **Yalnızca kapanmış kayıt silinir.** Süren saga, bekleyen ödeme, açık rezervasyon ve üyelik yaşına bakılmadan kalır.
* **booking'e `updated_at` eklendi** (`V16`). Son değişiklik tutulmuyordu; oluşturmadan saymak, ertesi yıl iade edilen rezervasyonu bir yıl
  erken silerdi. Var olan satırlar göçün anını alır.
* **Partition düşürülmez, satır silinir.** Aynı ayın rezervasyonları farklı yıllarda kapanabilir; partition'ı düşürmek bekleyeni de
  götürürdü. Boşalan partition kalır, zararsızdır.
* **Varsayılan kapalı** (`reservation.retention.enabled`). Süre yasal alt sınırın (10 ve 3 yıl) altına yazılırsa servis açılmaz.
* **Her kural birincil anahtardan da süzer** (UUIDv7 zamana göre sıralı): silinecek kayıt yokken tablo taranmaz. İstisna
  `account_deletion`: anahtarı Keycloak'ın kimliği, tablo küçük.

| Servis | Silinen | Süre |
|---|---|---|
| booking | `booking`, `booking_hold` | 10 yıl |
| payment | `payment` | 10 yıl |
| saga | `saga`, `saga_step` | 10 yıl |
| membership | `membership` | 10 yıl |
| membership | `account_deletion` | 3 yıl |
| inventory | `sale`, satılmış `resource_occupancy`, `booking_allocation`, `membership` kopyası | 10 yıl |

### Kapsam dışı ve nedeni

* **ClickHouse:** müşteri kimliği hiç yazılmıyor ([ADR-0082](0082-okuma-modelinin-beslenmesi.md), [ADR-0107](0107-uyelik-ekranlari-ve-raporlari.md)).
  Kaynaktaki kayıt silinince rapor satırı bir kişiye bağlanamaz.
* **Denetim kaydı (`audit_event`):** müşterinin değil çalışanların ve sağlayıcıların işlemleri. Silmeye karşı tetikleyiciyle korunuyor
  ([ADR-0088](0088-denetim-kaydi.md)) ve ADR-0108'de süresi yok. Süresi belirlenmeden korumayı delmek yanlış olurdu.

### Açık kalanlar

* **Hukukçuya sorulacak:** süreler; rezervasyonun süresi ödemeden mi, hizmetin verildiği yıldan mı başlar (bugün son değişiklikten);
  denetim kaydının süresi.
* **`membership.events` sıkıştırılmış topic:** Kafka her üyeliğin son olayını, `customerId` ile, süresiz tutar. Tablodan silinen üyelik için
  silme mesajı (tombstone) gönderilmiyor.
* Yedekler ADR-0108'deki gibi kapsam dışı.

**Güncelleme (2027-01-02, #99, [step-15.11](../steps/step-15.11.md)):** ikinci madde kapandı (sorulmadı, önerilen seçildi). Silinen
üyeliğin anahtarına boş değer (tombstone) gider; silme ve outbox satırı aynı cümlede (`RetentionRule.withTombstones`). inventory kopyasını
siler, reporting mesajı atlar. Kafka eski olayı hemen değil, sıkıştırınca siler: `max.compaction.lag.ms` 7 gün. Silmenin açılması için
kalan tek koşul hukukçunun onayı.

### Sonuçlar

* İyi: yeni tablo tek bir kural bildirir; sınır ve takvim hesabı tek yerde.
* İyi: süre yanlış yazılırsa servis açılmaz, kayıt gitmez.
* Kötü: kapanmadan takılan kayıt hiç silinmez.
* Kötü: müşteri kimliği taşıyan yeni bir tablonun kuralı unutulabilir; bunu denetleyen test yok.

### Doğrulama

Yerel (2027-01-02): platformda yıl sınırı, partiler, alt sınır ve kapalı durum; beş serviste kurallar gerçek şemada (`RetentionIT`). Süresi
dolan gider; sonradan değişen ve kapanmamış olan kalır. Kır ve gör 5/5 düştü ([step-15.10](../steps/step-15.10.md)).

CI (`f4e3864`, koşu 53299832105) yeşil, ilk denemede: 34 işten 32 geçti, 2 atlandı (yalnızca PR'da koşanlar).

## Kaynaklar

* [6102 sayılı TTK, m.82](https://www.mevzuat.gov.tr/mevzuatmetin/1.5.6102.pdf)
* [6698 sayılı KVKK, m.7](https://www.mevzuat.gov.tr/mevzuatmetin/1.5.6698.pdf)
* [Kişisel Verilerin Silinmesi, Yok Edilmesi veya Anonim Hale Getirilmesi Hakkında Yönetmelik](https://www.kvkk.gov.tr/Icerik/5441/KISISEL-VERILERIN-SILINMESI-YOK-EDILMESI-VEYA-ANONIM-HALE-GETIRILMESI-HAKKINDA-YONETMELIK)
