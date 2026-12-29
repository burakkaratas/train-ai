---
status: "accepted"
date: 2026-12-29
decision-makers: [proje ekibi]
---

# Üyeliğin rezervasyona etkisi: tutar tutmada sabitlenir, kota Redis'te ayrılır, inventory üyeliğin yerel kopyasına bakar

## Bağlam ve Problem

[ADR-0101](0101-uyelik-modeli.md) üyeliğin inventory'de yerel bir kopyayla uygulanmasını ve indirimin tutma anında hesaplanmasını
kararlaştırdı; [ADR-0104](0104-uyelik-ve-ucreti.md) `membership.events`'i yayınlar. Bu adım avantajları üç ayırma türünde uygular (#92).

Açık kalanlar: sabitlenen tutar nerede dursun, dağıtım sürerken tutarsız eski tutmalar ne olsun, müşterinin açık tutmaları üç ayrı
depodayken kota nasıl atomik sayılsın, taban sınır kaç olsun, Redis kapalıyken kota ne yapsın.

## Karar Etkenleri

* Müşterinin gördüğü, ödediği ve satışa yazılan tutar aynı.
* Süresi dolan üyelik avantaj vermez, bitiş olayı gelmese de.
* Tutma sıcak yol: başka servise çağrı yok, veritabanı bağlantısı Redis beklenirken tutulmaz ([ADR-0033](0033-yuk-testi-gatling.md)).
* Eski ve yeni sürümün podları bir süre birlikte çalışır ([ADR-0068](0068-kesintisiz-dagitim-graceful-shutdown-canary.md)).

## Değerlendirilen Seçenekler

* **Tutar:** tutmayla saklanır (seçilen) · indirim oranı saklanır · onayda yeniden hesaplanır
* **Kota:** ayrı sayaçta önce ayırma (seçilen) · tutmanın betiğinde sayma · veritabanında sayma
* **Sayaca ulaşılamazsa:** tutma sürer (seçilen) · tutma reddedilir

## Karar

Kararlar kullanıcıya sorulmadı, önerilen seçildi.

### 1. Yerel kopya

`membership` tablosu `membership.events`'ten dolar. Yazma sürüm koşulludur: tekrar gelen ya da geç kalan eski olay kopyayı değiştirmez.
Her tutma geçerli üyeliği indeksten okur; `valid_until` geçtiyse üyelik yok sayılır. Olaydaki duruma bakılmaz.

### 2. Tutar tutmada sabitlenir

* Slot ve adet tutması da tutarını taşır (Redis'te hash alanı, tabloda iki sütun); aralık tutması zaten taşıyordu. Teklif ve satış onu
  kullanır.
* İndirim toplama bir kez uygulanır ve yarım yukarı yuvarlanır.
* **Tutarı olmayan tutma** eski sürümden kalmıştır; bugünkü gibi liste fiyatından hesaplanır. Dağıtımdan en çok 10 dakika sonra böyle
  tutma kalmaz.
* Tutma yanıtı tutarı gösterir: müşteri indirimi rezervasyondan önce görür.

### 3. Erken erişim

* Etkinlikte `saleOpensAt` (genel satış başlangıcı), aralıkta `horizonDays` (en uzak rezervasyon tarihi). İkisi de isteğe bağlı, boşsa
  bugünkü davranış. Üyenin erken erişim süresi satışı o kadar öne, en uzak tarihi o kadar ileri alır.
* Yalnızca tutmada denetlenir: alınmış tutma, üyelik bitse de satılır.
* `saleOpensAt` etkinlik başlamadan önce olmalı; ertelemede de denetlenir.

### 4. Kota

* Müşterinin bir sağlayıcıdaki açık tutmaları, üç tür birlikte. Taban sınır **20** (`inventory.hold.max-open`); plan yalnızca yükseltir.
  Bir tutma en çok 10 yer: taban, bir müşterinin aynı anda en çok 200 yeri kapatması demek.
* Redis'te müşteri ve sağlayıcı başına bir sıralı küme; betik süresi geçenleri çıkarır, sayar ve yer ayırır. Yer **tutmadan önce**
  ayrılır, tutma olmazsa geri verilir; bırakılınca ve satılınca da kalkar.
* Tek betik olamaz: sayaç müşteriye, tutma etkinliğe göre anahtarlanır ve Redis Cluster'da ayrı yuvalardadır.
* Redis'e ulaşılamazsa tutma sürer, kota sayılmaz; istek sınırındaki kararla aynı ([ADR-0077](0077-gateway-hiz-siniri-devre-kesici-sureler.md)).

### AWS'de

Yeni altyapı yok. Kotanın anahtarı hash tag'li olduğu için ElastiCache'in cluster kipinde de tek yuvadadır.

### Sonuçlar

* İyi, çünkü ödenen ve satılan tutar üyelik ya da liste fiyatı arada değişse de aynı.
* İyi, çünkü membership-service kapalıyken var olan avantajlar sürer.
* Kötü, çünkü üye olduktan sonraki ilk saniyelerde indirim görünmeyebilir.
* Kötü, çünkü her tutma bir veritabanı okuması ve bir Redis çağrısı daha yapar (ölçüm Doğrulama'da); aralık tutması ilk kez Redis'e gider.
* Kötü, çünkü dağıtım sürerken eski pod sabit tutarı okumaz: o birkaç dakikada üyenin teklifi indirimsiz çıkabilir.
* Kötü, çünkü süreç ayırma ile tutma arasında ölürse kotadaki yer tutmanın süresi kadar boşa dolu kalır.
* Kötü, çünkü etkinlik iptal edilince ya da kaynak kapanınca kotadaki yerler hemen değil, süreleri dolunca kalkar.

### Doğrulama

Yerelde (2026-12-29):

| Denetim | Sonuç |
|---|---|
| PIT | `inventory-service` 361/383 mutasyon (%94) |
| `MembershipHoldIT` | 5 test: tutulan, teklif edilen ve satılan tutar üyelik arada bitse de aynı; eski sürüm kopyayı ezmez; genel satıştan önce ve en uzak tarihten sonra yalnızca üye tutar; kota üç türü birlikte sayar, aynı anda gelen on istekte aşılmaz |
| Sözleşme testleri | `membership-service` 3/3, `inventory-service` 23/23 |
| Tam build | `inventory-service` (280 birim, 302 entegrasyon, 23 sözleşme) ve `membership-service` (73, 165, 3) geçti |
| `check-charts.sh` | 177 kaynak geçerli |
| Ön yüz | Üretilen tipler güncel; lint, tip denetimi ve testler geçti |
| `oasdiff` (step-15.4'e göre) | Kırıcı değişiklik yok |
| Smoke (indirimli üye) | CI'da geçti, compose'da ve kind'da: tutmada, teklifte ve raporda 540 |

CI: `f73a0a3` (koşu 52575432400) yeşil; 34 işten 32 geçti, 2 atlandı (yalnızca PR'da koşanlar).

**Yük (Gatling, yerel).** step-15.4 ile bu adım yan yana, senaryolar dönüşümlü üç tur. 500 kullanıcıda bu makine iki sürümde de bağlantı
reddetti ve havuz doldu (eski sürümde de 500 yanıtları); karşılaştırma bu yüzden 150 kullanıcıyla. Kota ölçüme girmesin diye 1 000 000.
Her koşuda hata sıfır, kazanan sayısı doğru, eşikler (p95 1500 ms) tuttu.

| Yarış, p95 (ms), tur 1 / 2 / 3 | Önce | Sonra |
|---|---|---|
| Aynı slot | 578 / 548 / 434 | 1020 / 874 / 618 |
| Aynı bölümden adet | 563 / 407 / 276 | 787 / 706 / 222 |
| Aynı saat | 490 / 415 / 156 | 867 / 659 / 399 |
| Aynı slot, Redis kapalı (tek koşu) | 279 | 271 |

Aynı anda gelen patlamada tutma belirgin yavaşladı: dokuz turun sekizinde, çoğunda 1,4 ile 1,8 kat. Olası neden, her isteğin 10'luk
havuzdan bir bağlantı daha alması (üyelik kopyası) ve Redis'e bir, kaybeden isteğin iki kez daha gitmesi; payları ayrıca ölçülmedi.
Turlar arasında iki sürüm de hızlanıyor, yani JIT ısınması sayıların içinde. Karar değişmedi: eşikler tutuyor. 500 kullanıcılı gecelik
koşu eşiği aşarsa ilk aday, etkinlik ile üyeliği tek bağlantıda okumak.

## Seçeneklerin Artı ve Eksileri

### Tutar

* **Tutmayla saklanır (seçilen):** üç tür aynı davranır; teklif, satış ve ekran tek değeri okur. Redis'teki kayıt ve tablo büyür.
* **İndirim oranı saklanır:** daha küçük. Yuvarlama ve liste fiyatı iki yerde yeniden hesaplanır, fiyat değişirse tutar yine kayar.
* **Onayda yeniden hesaplama:** saklanacak bir şey yok. Üyelik arada biterse ödenen ile satılan ayrışır.

### Kota

* **Önce ayırma (seçilen):** sayım atomik, tutma betiği değişmez. Bir Redis çağrısı daha; başarısız tutma geri verme ister.
* **Tutmanın betiğinde:** tek çağrı. Redis Cluster'da iki anahtar farklı yuvada, betik çalışmaz; aralık tutması zaten Redis'te değil.
* **Veritabanında sayma:** Redis'teki tutmaları görmez; aynı anda gelen iki istek sınırı geçer.

### Sayaca ulaşılamazsa

* **Tutma sürer (seçilen):** Redis kapalıyken satış durmaz (tablo yedeği, [ADR-0032](0032-koltuk-tutma-redis-ve-tablo-yedegi.md)). O sürede kota yok.
* **Reddetmek:** kota her zaman geçerli. Redis'in arızası satışı durdurur, tablo yedeğinin anlamı kalmaz.

## Ek Bilgiler

* [Redis, Cluster specification](https://redis.io/docs/latest/operate/oss_and_stack/reference/cluster-spec/): hash tag aynı yuvaya koyar
* [Redis, Scripting with Lua](https://redis.io/docs/latest/develop/programmability/eval-intro/): betik atomik çalışır
* [Redis, ZREMRANGEBYSCORE](https://redis.io/docs/latest/commands/zremrangebyscore/)
* [PostgreSQL 18, ALTER TABLE](https://www.postgresql.org/docs/18/sql-altertable.html): `NOT VALID` taramayı atlar
