---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Yük testi: Gatling, ayrı bir build'de, çalışan servise karşı; gece ve elle

## Bağlam ve Problem

ADR-0032 slot tutmanın aynı slota aynı anda gelen yüzlerce isteğe dayanacağını söyledi. Testleri bunu 20 HTTP ve
50 Redis isteğiyle gösteriyor (`SlotHoldApiIT`, `RedisSlotHoldStoreIT`). 500 eşzamanlı istekte iki şey değişir:

* Doğruluk yine tutmalı: tek kazanan, sıfır 5xx.
* Bir sınıra çarpılır: bağlantı kuyruğu, veritabanı havuzu, Redis'in komut süresi. Sınıra çarpan servis, ilgisiz
  istekleri de bekletebilir.

Bu adımın soruları:

1. Hangi araç?
2. Yük testi nerede durur, neye karşı çalışır?
3. CI'da ne zaman çalışır?
4. Neyi doğrular?

## Karar Etkenleri

* Simülasyon da kod: aynı dil (Java), aynı build aracı (Gradle), aynı denetimler (Spotless, Checkstyle, Error Prone).
* Doğrulama makine tarafından yapılmalı: "rapora bakınca iyi görünüyor" değil, kırılan bir build.
* Gerçeğe yakın: gerçek Keycloak token'ı, gerçek PostgreSQL ve Redis, gerçek Tomcat.
* PR'ları yavaşlatmamalı; gürültülü süre ölçümü PR'ı kırmamalı.
* Kural gereği tüm projelere uygulanabilir olmalı: başka bir servis senaryo eklemek için yeni bir yapı kurmamalı.

## Değerlendirilen Seçenekler

Araç:

* Gatling (Java DSL, Gradle eklentisi)
* Grafana k6 (JavaScript)
* Apache JMeter (XML test planı, arayüz)
* Locust (Python)

Yer ve hedef:

* Ayrı bir `load-tests` build'i, çalışan servise karşı
* Servisin içinde `src/gatling`, çalışan servise karşı
* Testcontainers ile kendi kendini kuran test

CI:

* Gecelik ve elle tetiklenen ayrı workflow
* Her PR'da
* Yalnızca yerelde

## Karar

Seçilen seçenekler:

* **Araç:** Gatling 3.16.1, Java DSL. Simülasyon Java'dır, Gradle ile derlenir, platformun denetimlerinden geçer.
  `assertions` tutmazsa `gatlingRun` kırılır (ölçüldü).
* **Yer ve hedef:** ayrı bir `load-tests` build'i, çalışan servise karşı. Servis sınıflarını görmez; HTTP üzerinden
  konuşur. İleride step-13'teki tam sistem testi de buraya gelir. Ortak ayarlar build-logic'teki
  `reservation.load-test`'te durur (kullanıcının kararı).
* **CI:** `.github/workflows/load-test.yml`, her gece ve elle. `ci.yml` simülasyonları yalnızca derler ve denetler.

### Ayrıntılar

```text
build-logic/src/main/kotlin/reservation.load-test.gradle.kts   Gatling eklentisi, Java 25, Spotless/Checkstyle/Error Prone,
                                                             -Ploadtest.* → sistem özelliği
load-tests/src/gatling/java/.../SameSlotHoldSimulation.java  hazırlık → ısınma → yarış + seyirci
.github/workflows/load-test.yml                              compose, bootRun, Redis açık ve kapalı iki koşu
```

**Simülasyon** (`SameSlotHoldSimulation`). Bölümler art arda çalışır:

1. **Hazırlık** (1 kullanıcı): Keycloak'tan token'lar (`reservation-dev-cli`), iki slotlu bir salon, yayınlanmış bir
   etkinlik. Her koşu kendi etkinliğini kurar, önceki koşunun tutması sonucu bozmaz.
2. **Isınma** (saniyede 50 istek, 10 saniye): aynı istek ikinci slota. Yeni açılmış servisin JIT'i soğuktur. Yarış
   soğuk sunucuda ölçülünce p95 yaklaşık 500 ms daha kötü çıkıyordu (1405 ms yerine 720-917 ms). Üretimde satış
   açıldığında servis çoktan ısınmıştır.
3. **Yarış** (500 kullanıcı, hepsi aynı anda): aynı slotu tutmaya çalışır. Yanıt ya 201 ya da `INV-BUS-0011` ile
   409 olmalı. 201 alan, slotu bölüm listesinde `HELD` görür. Bu ayrı adlı bir istektir: tam bir kez çalışması,
   tek kazanan demektir.
4. **Seyirci** (50 kullanıcı, yarışla birlikte, 300 ms sonra): etkinliği okur, Redis'e hiç gitmez. Yarış sürerken
   yavaşlarsa tutma istekleri paylaşılan bir kaynağı (veritabanı bağlantısı) elinde tutuyordur.

**Doğrulamalar:**

| Doğrulama | Varsayılan | Redis kapalı (CI) |
|---|---|---|
| Başarısız istek | 0 | 0 |
| Tutma isteği | 500 | 500 |
| Kazanan | 1 | 1 |
| Tutma p95 / en çok | 1500 / 3000 ms | 3000 / 5000 ms |
| Seyirci p95 | 1500 ms | 700 ms |

Eşikler bir SLO değildir; gerilemeye karşı bir korkuluktur. Ölçümler tek bir dizüstü bilgisayarda yapıldı. Gatling ile
servis aynı işlemciyi paylaşıyor ve 500 bağlantıyı aynı anda açıyor. Redis açıkken tutma p95'i 720-917 ms arasında.
Veritabanı havuzu darboğaz değil: havuz 10'dan 30'a çıkınca sonuç değişmedi.

### İlk koşuların bulduğu üç kusur

Yük testi daha ilk koşularında, birim ve entegrasyon testlerinin göremediği üç kusur buldu. Üçü de bu adımda düzeltildi
(kullanıcının kararı).

**1. Bağlantı kuyruğu taştı.** Yeni açılmış servise aynı anda 500 bağlantı gelince 124-165 istek
`Connection refused` aldı. Tomcat'in `accept-count`'u (işletim sisteminin bekleyen bağlantı kuyruğu, listen backlog)
varsayılan olarak 100. Sanal thread'lerle (ADR-0003) istek başına thread sınırı yok; sınır, acceptor'ın bağlantıyı kabul
etme hızı. JIT soğukken acceptor yavaş, kuyruk taşıyor.

* Windows taşan bağlantıyı reddeder. Linux reddetmez, SYN'i düşürür (`tcp_abort_on_overflow` = 0): istemci
  yaklaşık bir saniye sonra yeniden dener, aynı istek o kadar gecikir.
* Düzeltme: platform-starter `ServerDefaultsEnvironmentPostProcessor`, `server.tomcat.accept-count` = 1000. Gateway
  dahil beş servise gelir; servis kendi ayarıyla ezebilir. Linux kuyruğu `net.core.somaxconn` ile sınırlar
  (5.4'ten beri 4096).
* Ölçüm: aynı soğuk servise aynı yük, kuyruk 1000 olunca sıfır ret.

**2. Redis kapalıyken veritabanı havuzu park etti.** `SlotHoldService` sınıf düzeyinde `@Transactional`'dı. Redis'e
ulaşılamayınca her tutma isteği 1 saniyelik komut süresini (ADR-0029), veritabanı bağlantısını elinde tutarak bekledi.
Havuzun bütün bağlantıları park etti, servisin veritabanına giden **her** isteği takıldı. Redis'e giden istek sayısı her
senaryoda havuz boyutuna eşitti: havuz 10 iken 10, 30 iken 30. Geri kalanlar bağlantı bekledi; bağlantı bulunca da tabloda
slotu tutulmuş gördü ve 409 aldı.

* Düzeltme: tutma ve bırakma işlemsiz. Okumalar depoların kendi kısa salt okunur işlemlerinde. Yedek yazma
  (`holdInDatabase`) kendi işleminde ve hepsi ya da hiçbiri kuralı oraya taşındı: koşulu tutan satır sayısı eksikse
  depo kendi işlemini geri alır. Bölüm listesi (`EventService.slots`, Redis'ten `MGET`) de işlem dışında.
* Ölçüm, Redis kapalıyken (seyirci p95, aynı eşiklerle):

  | | Seyirci p95 | Tutma p95 |
  |---|---|---|
  | Önce | 1186-1225 ms | 1459-1637 ms |
  | Sonra | 192-394 ms | 990-1805 ms |

* Bedeli: tutma isteğinin kendisi Redis kapalıyken çoğu zaman daha yavaş. Önceden havuz yalnızca 10 isteği Redis'te
  bekletiyor, geri kalanları tablodaki denetim hızlıca 409'la kesiyordu. Şimdi isteklerin hemen hepsi Redis'i bekliyor
  (koşu başına yaklaşık 550 uyarı), sonra aynı satırın kilidinde sıraya giriyor. Seçilen bu: Redis'in kapanması yalnızca
  tutmayı yavaşlatsın, servisin geri kalanını değil. Redis'in kapalı olduğu bilinirken 1 saniye beklememek (devre
  kesici) step-07'nin konusu.

**3. Redis kapalıyken servis açılmıyordu.** Redis'i durdurup servisi yeniden başlatınca açılış kırıldı:
`Failed to start bean 'reservationErrorMessageListenerContainer'`. Hata kataloğunun duyuru aboneliği (ADR-0030)
Spring Data Redis'in `RedisMessageListenerContainer`'ı ile kuruluyor. Container kopan aboneliği kendisi yeniden kurar;
**ilk** abonelik için yeniden denemez (`InitialBackoffExecution`), `start()` hata fırlatır. Kodumuzdaki "Redis kapalıyken
açılış beklemez" yorumu yanlıştı; hiç denenmemişti.

* Düzeltme: platform-starter `RetryingSubscriptionStarter`. Container'ın `autoStartup`'ını kapatır, kendisi başlatır.
  İlk deneme açılışta: Redis açıksa abonelik istek alınmadan kurulur. Tutmazsa uyarı loglanır, bir sanal thread
  5 saniyede bir yeniden dener. Dinleyici abone olunca L1'i atar; kaçan duyurular böylece görünür.
* Ölçüm: servis Redis kapalıyken açıldı (sağlık 503). Redis açılınca abonelik 5 saniye içinde kuruldu, sağlık 200'e
  döndü.

### Ne nerede?

| Ne | Nerede |
|---|---|
| Gatling eklentisi, `-Ploadtest.*` | build-logic `reservation.load-test` |
| Simülasyon | `load-tests/src/gatling/java/com/reservation/loadtest/inventory/SameSlotHoldSimulation.java` |
| Gecelik koşu | `.github/workflows/load-test.yml` |
| Bağlantı kuyruğu | platform-starter `server/ServerDefaultsEnvironmentPostProcessor` |
| Redis'siz açılış | platform-starter `redis/RetryingSubscriptionStarter`, `ReservationErrorMessageAutoConfiguration` |
| İşlemsiz tutma | inventory-service `SlotHoldService`, `EventService.slots`, `JpaEventSlotRepository` |

### Sonuçlar

* İyi, çünkü "500 istek, tek kazanan" iddiası artık her gece ölçülüyor; Redis kapalıyken de.
* İyi, çünkü ilk koşular üç gerçek kusuru buldu. İkisi (havuzun park etmesi, Redis'siz açılmama) yük ya da arıza
  olmadan görülmüyordu.
* İyi, çünkü seyirci senaryosu ilgisiz isteklerin yavaşlamasını ölçüyor: paylaşılan kaynağı tutan bir değişiklik
  gecelik koşuyu kırar.
* Kötü, çünkü süre eşikleri makineye bağlı. Paylaşılan runner'da gürültülü; eşikler cömert tutuldu ve gerilemeyi ancak
  büyükse yakalar.
* Kötü, çünkü gecelik koşu bir PR'daki gerilemeyi ertesi sabah gösterir, PR'da değil.
* Kötü, çünkü Redis kapalıyken tutma isteğinin kendisi daha yavaş (yukarıda, kusur 2).

### Doğrulama

* `SameSlotHoldSimulation` doğrulamaları: `gatlingRun` tutmazsa kırılır.
* Yük testinin kendisi bozularak denendi:
  * Lua betiğindeki `EXISTS` denetimi kaldırıldı: 500 isteğin 500'ü kazandı, "kazanan 1" doğrulaması kırıldı.
  * Eski işlem sınırı geri getirildi: Redis kapalıyken seyirci p95'i 1225 ms çıktı, 700 ms eşiği kırıldı.
  * Kuyruk 100 iken (ısınma eklenmeden önce) soğuk serviste 165 istek reddedildi, "başarısız istek 0" doğrulaması
    kırıldı.
* `SlotHoldApiIT`, `SlotHoldFallbackIT`: `noDatabaseConnectionIsHeldWhileTheStoreIsCalled`. `SlotHoldStoreWatch` her
  depo çağrısında açık işlem olup olmadığını ve havuzdaki kullanımda bağlantı sayısını kaydeder.
* `JpaSlotHoldIT.aPartlyWrittenHoldIsRolledBack`: gerçek işlemle; eksik yazılan tutma depoda geri alınır.
* `StartsWithoutRedisIT` (dört serviste, `AbstractStartsWithoutRedisIT`): Redis'e ulaşılamazken servis açılır.
* `RetryingSubscriptionStarterTest` (4): gerçek container ulaşılamayan Redis'le, yeniden deneme, durdurma.
* `ServerDefaultsEnvironmentPostProcessorTest` (2).

## Seçeneklerin Artı ve Eksileri

### Gatling (seçilen)

[Gatling](https://docs.gatling.io/): simülasyon Java, Kotlin ya da Scala ile yazılır;
[Gradle eklentisi](https://docs.gatling.io/integrations/build-tools/gradle-plugin/) `src/gatling` kaynak kümesi ve
`gatlingRun` görevini getirir. [3.16](https://docs.gatling.io/release-notes/gatling/whats-new/3.16/) son sürüm.

* İyi, çünkü simülasyon Java: aynı dil, aynı IDE, aynı Spotless/Checkstyle/Error Prone/NullAway.
* İyi, çünkü doğrulamalar (`assertions`) build'i kırar; HTML raporu da yanında.
* İyi, çünkü olay döngüsü (Netty) üzerinde çalışır: 500 sanal kullanıcı 500 thread değildir.
* Nötr, çünkü belgeler "Assertions"ı eski sayıp "SLO"ları öne çıkarıyor. SLO'lar Gatling Enterprise içindir; açık kaynak
  sürümde doğrulamalar çalışıyor.
* Kötü, çünkü eklenti Java 25 ve Gradle 9 için desteği açıkça yazmıyor. Burada denendi, çalışıyor.

### Grafana k6

[k6](https://grafana.com/docs/k6/latest/): Go ile yazılmış, senaryo JavaScript. `thresholds` işi kırar.

* İyi, çünkü tek ikili dosya, çok hızlı başlar; Grafana ile doğal.
* Kötü, çünkü senaryo JavaScript: projenin denetimleri (Error Prone, NullAway) ona uygulanmaz, ayrı bir araç zinciri.
* Kötü, çünkü Gradle'ın bir parçası değil; build-logic ile tüm projelere yayılmaz.

### Apache JMeter

[JMeter](https://jmeter.apache.org/): arayüzle kurulan XML test planı.

* İyi, çünkü en yaygın araç, eklentisi bol.
* Kötü, çünkü test planı XML: kod incelemesinde okunmaz, birleştirme çatışması çözülmez.
* Kötü, çünkü kullanıcı başına thread: aynı makinede 500 eşzamanlı kullanıcı ağırdır.

### Locust

[Locust](https://locust.io/): senaryo Python.

* İyi, çünkü senaryo yazmak kolay, dağıtık çalışır.
* Kötü, çünkü Python: makinede yok, projenin dili ve denetimleri dışında.

### Ayrı `load-tests` build'i (seçilen)

* İyi, çünkü servisler arası senaryolar (step-13) için doğal yer; servisin bağımlılıklarına Gatling girmez.
* İyi, çünkü yük testi servisi yalnızca HTTP üzerinden görür: gerçek bir istemci gibi.
* Kötü, çünkü servisin yanıt biçimi değişirse derleyici değil, simülasyonun denetimleri yakalar.

### Servisin içinde `src/gatling`

* İyi, çünkü senaryo koduna yakın; servisle birlikte değişir.
* Kötü, çünkü servisin build'ine Gatling girer; servisler arası senaryo yine ayrı bir yere gider.

### Testcontainers ile kendi kendini kuran test

* İyi, çünkü tek komut; altyapı elle kurulmaz.
* Kötü, çünkü uygulamayı Gatling'in yaşam döngüsü içinde açmak için yapıştırma kodu gerekir; Keycloak yerine sahte
  JWT kullanmak gerçekçiliği azaltır.

### Gecelik ve elle (seçilen)

* İyi, çünkü PR'lar yavaşlamaz; gürültülü süre ölçümü PR'ı kırmaz.
* Kötü, çünkü gerileme bir gün sonra görülür.

### Her PR'da

* İyi, çünkü gerileme PR'da yakalanır.
* Kötü, çünkü PR süresine birkaç dakika ekler; runner gürültüsü eşikleri PR'da kırar. Doğruluğu PR'da zaten
  `SlotHoldApiIT` ve `SlotHoldFallbackIT` sınıyor.

### Yalnızca yerelde

* Kötü, çünkü çalıştırılmayan test çürür.

## Ek Bilgiler

* ADR-0029: Redis komut süresi 1 saniye. ADR-0030 (duyuru aboneliği) ve ADR-0032 (slot tutma, tablo yedeği): bu ADR
  ikisini de düzeltir, birer "Güncelleme" notu eklendi.
* Tomcat `acceptCount`: [HTTP Connector](https://tomcat.apache.org/tomcat-11.0-doc/config/http.html). Linux
  kuyruğu: [listen(2)](https://man7.org/linux/man-pages/man2/listen.2.html) (`somaxconn`, 5.4'ten beri 4096),
  [tcp(7)](https://man7.org/linux/man-pages/man7/tcp.7.html) (`tcp_abort_on_overflow`).
* Spring Data Redis 4.2.0, ilk aboneliğin yeniden denenmemesi:
  [RedisMessageListenerContainer](https://github.com/spring-projects/spring-data-redis/blob/4.2.0/src/main/java/org/springframework/data/redis/listener/RedisMessageListenerContainer.java)
  (`InitialBackoffExecution`).
* Yeniden değerlendirme: step-07 (devre kesici: Redis kapalıyken 1 saniye beklememek), step-13 (tam sistem yük testi).
* **Güncelleme (2026-12-21, [ADR-0070](0070-redis-devre-kesici.md)):** step-07.1 Redis devre kesicisini getirdi:
  Redis kapalıyken ilk beş tutma komut süresini bekler, sonra devre açılır ve tutmalar beklemeden tabloya gider; kusur 2'nin
  "bedeli" ölçümle yeniden değerlendirildi: Redis kapalıyken tutma p95'i 3547 ms'den 1028 ms'ye, uyarı 553'ten 97'ye
  indi; kalan 1 s, devre açılmadan yola çıkan ilk dalganın komut süresi (ADR-0070 Ölçüm).
* **Güncelleme (step-04.6, [ADR-0034](0034-genel-rezervasyon-modeli.md)):** her ayırma türü kendi simülasyonunu
  getirir: aralık (step-04.8, aynı odaya kesişen 500 istek → bir kazanan), adet (step-04.9, 20 kişilik yere 500 istek
  → tam 20 kazanan).
* **Güncelleme (step-04.9, [ADR-0037](0037-dogrudan-aralik-tutmasi.md)):** aralık simülasyonu
  `SameRangeHoldSimulation`: aynı odanın aynı saatine 500 istek, tek kazanan; gecelik koşuda Redis kapatılmadan önce.
* **Güncelleme (2026-12-21, [ADR-0069](0069-dayaniklilik-yeniden-deneme-devre-kesici.md)):** yeniden değerlendirmede anılan
  devre kesici step-07'de servisler arası HTTP çağrılarına geldi; Redis için step-07.1 (#61).
* **Güncelleme (2026-12-24, [ADR-0091](0091-uctan-uca-tazelik-ve-rapor-yuk-testi.md)):** gecelik iş okuma modelini de ölçüyor: `image` (altı servisin imajı) ve
  `read-model` (compose'da açılmış sistem, `freshness.sh` ve gateway üzerinden `ReportCacheSimulation`).
* **Güncelleme (2026-12-26, #79):** gecelik yarış işi sınırdaki eşiklerle düşüyordu; hata yok. Runner'daki (ubuntu-24.04,
  4 çekirdek, inventory `bootRun`) beş koşunun raporları (`load-test` artifact'ı, `index.html` tablosu):

  | Koşu | Slot, Redis açık (1. sim) p95 | Slot, Redis kapalı (4. sim) p95 | Havuz, Redis kapalı seyirci p95 |
  |---|---|---|---|
  | 2026-12-22 10:29 | 1300 | 917 | 735 (kırdı) |
  | 2026-12-23 10:23 | 1082 | 698 | 611 |
  | 2026-12-24 18:37 | 1190 | 796 | 509 |
  | 2026-12-25 10:47 | 1379 | 1013 | 788 (kırdı) |
  | 2026-12-25 12:52 | 1649 (kırdı) | 1020 | 685 |

  İki bulgu. (1) Aynı işin ilk simülasyonu dördüncüsünden 1,3-1,6 kat yavaş: 10 s'lik ısınma akışı (500 istek) JIT'i
  ısıtıyor ama yarışın anlık yükünü (200 iş parçacığı, havuz bağlantıları, yığının büyümesi) ilk kez yarış yaşıyor.
  Çözüm **prova**: her simülasyonda ısınma akışından sonra `loadtest.rehearsals` kez (varsayılan 3, 0 kapatır) aynı anda
  `loadtest.users` istek ısınma hedefine, aralarında 2 s; eşiklere girmez. (2) Seyircinin p95'i 500 isteğin kuyruğundan
  runner'da 345-788 ms; 700 ms yerel ölçümden (192-394 ms) konmuştu ve gürültünün içindeydi. Redis kapalı adımlarda eşik
  1000 ms: park yeniden olursa okuma komut süresini (1 s) ve kuyruğu bekler, eşiğin üstüne çıkar (yerelde 1225 ms'ydi).
  Tutma eşikleri değişmedi. Ölçüm (2c153a7, `workflow_dispatch` 2026-12-26 10:02): slot Redis açık (1. sim) p95 998 ms,
  slot Redis kapalı (4. sim) 996 ms, oran 1,0 (önce 1,3-1,6); provanın kendi p95'i ilk simülasyonda 1225 ms, dördüncüde
  838 ms: soğukluğu prova yaşadı. Havuz Redis kapalı seyirci p95 718 ms; eski 700 ms eşiği bu koşuda da kırılırdı.
