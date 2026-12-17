---
status: "accepted"
date: 2026-12-16
decision-makers: [proje ekibi]
---

# Hata kataloğu: Redis'te paylaşılan kopya (L2), değişiklik pub/sub ile duyurulur; koşullu yazma sayaçla, L1 yenilemesi 5 dakika

## Bağlam ve Problem

Hata kataloğunun tablosu (`error_message`, ADR-0026) her servis kopyasının belleğinde önbellekli (L1, ADR-0027). Bir
kopyadaki değişiklik o kopyada hemen görünür; aynı servisin öbür kopyaları onu yenileme süresi dolunca (30 saniye)
görür. ADR-0027 bunu step-04'e bırakmıştı.

İki soru var:

1. **Değişiklik öbür kopyalara nasıl ulaşır?** Yönetici mesajı değiştirince dört kopyanın dördü de hemen yeni mesajı
   vermeli.
2. **Redis'te ayrıca bir kopya tutulsun mu?** Her kopya tabloyu kendisi okuyabilir; ya da tabloyu bir kopya okur,
   Redis'e yazar, öbürleri oradan alır.

Altyapı step-04.1'de kuruldu (ADR-0029): servisin kullanıcısı yalnızca kendi önekli anahtarlarına ve kanallarına
(`inventory:*`) erişir.

## Karar Etkenleri

* Yöneticinin değişikliği öbür kopyalarda saniyeler içinde görünmeli; 30 saniye beklemek "değişmedi mi?" diye ikinci
  bir değişikliğe yol açıyor.
* Hata yanıtı Redis'e bağlı olmamalı: Redis kapalıyken de mesaj dönmeli.
* Eski bir kopya bir kez Redis'e yazılırsa herkese dağıtılır; bu olmamalı.
* Servis kod yazmamalı: her şey platform-starter'da, Redis'li dört serviste kendiliğinden.

## Değerlendirilen Seçenekler

Duyuru:

* **Redis pub/sub**
* **Redis Streams**
* **Sunucu destekli istemci önbelleği** (`CLIENT TRACKING`, Lettuce `ClientSideCaching`)
* **Duyuru yok, kısa yenileme** (bugünkü 30 saniye)

Redis'te kopya:

* **Evet, tablonun tamamı tek hash'te**
* **Hayır, yalnızca duyuru**

L1 yenilemesi:

* **5 dakika**
* **30 saniye** (bugünkü)

## Karar

* **Duyuru: pub/sub.** Değişiklik `inventory:errors:changed` kanalına yayınlanır. Her kopya kanalı dinler, mesaj gelince L1'i
  atar.
* **Redis'te kopya: evet.** Tablonun tamamı `inventory:errors:messages` hash'inde, süresi 5 dakika. L1 yenilenirken önce
  buraya bakar; yoksa tabloyu okur ve buraya yazar. Dört kopya tabloyu süre başına bir kez okur.
* **L1 yenilemesi: 5 dakika.** Değişiklik artık duyuruyla gelir; yenileme yalnızca kaçan duyurunun ve elle SQL'in
  yedeği.

### Ayrıntılar

**Zincir.**

```text
DatabaseErrorCatalog → CachingErrorMessageStore (L1, Caffeine) → ErrorMessageSnapshot
                                                                   ├── RedisErrorMessageSnapshot (L2) → tablo
                                                                   └── yalnızca tablo (Redis yoksa)
```

**Redis'teki anahtarlar** (`RedisNamespace`, ADR-0029):

```text
inventory:errors:messages     hash  "PLT-SEC-0001|tr" → mesaj; "#" → "1"   süre: 5 dakika
inventory:errors:generation   sayaç, her değişiklikte bir artar             süre: 1 gün
inventory:errors:changed      kanal
```

`#` alanı her zaman var: değişikliği olmayan tablo da bir kopyadır. Redis boş hash tutmaz; işaret olmasa boş tablo
her yüklemede yeniden okunurdu.

**Değişiklik.** `save` ve `delete` tabloya yazar, sonra tek bir Lua betiği çalıştırır: sayacı artır, hash'i sil,
kanala yayınla. Sonra kendi L1'ini atar. Elle SQL'den sonra `CachingErrorMessageStore.changed()` aynısını yapar.

**Yarış ve sayaç.** Önbelleğin bilinen yarışı (cache-aside): A kopyası tabloyu okur; okuma ile Redis'e yazma arasında
B kopyası değişiklik yapar ve hash'i siler; A eski satırları Redis'e yazar. Eski kopya 5 dakika herkese dağıtılır.
Çözüm: A tabloyu okumadan önce sayacı okur, Redis'e yazarken bir Lua betiğinde sayaç hâlâ aynı mı diye bakar. Aynı
değilse yazmaz. Denetim ve yazma tek betikte; arada başka komut çalışamaz. Facebook'un memcache "lease"leri aynı
sorunu çözer.

**Kaçan duyuru.** pub/sub "en fazla bir kez" iletir: bağlantı koptuğu sırada yapılan duyuru kaybolur, Redis onu
saklamaz. Bu yüzden dinleyici abonelik her kurulduğunda (açılışta ve yeniden bağlanınca) L1'i de atar
(`SubscriptionListener`). Kopmayan ama mesajı kaçıran bir durum kalırsa L1 en geç 5 dakikada yenilenir.

**Redis kapalıysa.** Hash okunamazsa tablo okunur; değişiklik duyurulamazsa uyarı loglanır, kayıt yine yapılır. Hata
yanıtı Redis'e bağlı değil. Komut süresi 1 saniye (ADR-0029).

**Güncelleme (step-04.5, ADR-0033):** Redis açılışta kapalıysa servis açılmıyordu: container ilk aboneliği yeniden
denemez, `start()` hata fırlatır. Artık `RetryingSubscriptionStarter` başlatır: açılış kırılmaz, abonelik 5 saniyede bir
yeniden denenir, kurulunca L1 atılır. `StartsWithoutRedisIT` dört serviste.

**Ayrı dinleyici bağlantısı.** Abone olan bağlantı başka komut çalıştıramaz; dinleyici kendi `RedisMessageListenerContainer`'ında
(`reservationErrorMessageListenerContainer`). Spring Boot 4.2'nin kendi `redisMessageListenerContainer`'ı `@RedisListener`
metotları içindir ve spring-messaging ister; ona bağlı kalınmadı.

**Ayarlar.**

| Ayar | Varsayılan | Ne |
|---|---|---|
| `reservation.errors.cache.refresh` | `5m` (önce `30s`) | L1 bu süreden eskiyse arka planda yenilenir |
| `reservation.errors.cache.shared-ttl` | `5m` | L2'nin süresi |

Elle SQL ile yapılan ve `changed()` çağrılmayan değişiklik en geç `shared-ttl + refresh` (10 dakika) sonra görünür.

### Ne nerede?

| Yer | Ne |
|---|---|
| platform-starter `error/catalog/ErrorMessageSnapshot` | L1'in kaynağı: Redis ya da tablo |
| `RedisErrorMessageSnapshot` | L2, koşullu yazma, değişiklik betiği |
| `RedisErrorMessageListener` | Duyuruyu ve aboneliği dinler, L1'i atar |
| `CachingErrorMessageStore` | `changed()` (duyur ve at), `invalidate()` (yalnızca L1) |
| `ReservationErrorMessageAutoConfiguration.SharedCopy` | Redis'li serviste L2 ve dinleyici |
| testFixtures `AbstractSharedErrorMessageCopyIT` | Dört serviste `SharedErrorMessageCopyIT` |

### Sonuçlar

* İyi: değişiklik öbür kopyalarda milisaniyeler içinde görünür.
* İyi: tablo süre başına bir kez okunur, kopya sayısından bağımsız.
* İyi: Redis kapalıyken hata yanıtı değişmez; yalnızca duyuru gecikir.
* İyi: eski kopya Redis'e yazılamaz (sayaç).
* Kötü: Redis'te iki kopya daha: L2 ve L1'ler. Elle SQL'in değişikliği artık en geç 10 dakika sonra görünür (önce 30
  saniye); `changed()` çağrılmalı.
* Kötü: pub/sub kaybedebilir; yedek 5 dakikalık yenileme ve yeniden abonelikte atma.
* Kötü: her kopya bir bağlantı daha açar (dinleyici).
* Kötü: Lua betikleri kodda metin; Redis Cluster'da iki anahtar aynı slotta olmalı (`{event}:errors:...` hash tag).
  Cluster bu projede yok.

### Doğrulama

* `CachingErrorMessageStoreTest` (9): değişiklik duyurulur, başka kopyanın duyurusu (`invalidate`) geri yansımaz.
* `RedisErrorMessageSnapshotTest` (2): Redis kapalıyken tablo okunur, duyuru hata vermez.
* `SharedErrorMessageCopyIT` dört serviste (5, gerçek Redis ve PostgreSQL):
  * İlk yükleme hash'i yazar; değişikliği olmayan tablo da (`#`), süresiyle.
  * L1 atılınca tablo değil L2 okunur; L2 de atılınca tablo.
  * Yönetici API'siyle değişiklik: sayaç artar, hash silinir, kanala yayınlanır.
  * Başka bir kopyanın duyurusu bu kopyanın L1'ini hemen atar.
  * Yarış: tabloyu okuyup bekleyen yükleme, araya giren değişiklikten sonra eski kopyayı yazamaz.
* `ErrorMessageOverrideIT` dört serviste: elle SQL'den sonra `changed()`.
* Bozma denemeleri (kod bozulup testler koşuldu, sonra geri alındı):
  * Betikten sayaç denetimi çıkarıldı: yarış testi kırıldı (eski kopya Redis'e yazıldı).
  * Betikten `PUBLISH` çıkarıldı: duyuru testi ve başka kopya testi kırıldı.
  * Dinleyici L1'i atmadı: başka kopya testi kırıldı.
* PIT: `Redis*` sınıfları Redis ister, IT'lerde sınanır; PIT'ten çıkarıldı (`JdbcErrorMessageStore` gibi).

## Seçeneklerin Artı ve Eksileri

### Redis pub/sub (seçilen)

* İyi: en basiti; ek anahtar yok, mesaj dinleyen her kopyaya anında gider.
* İyi: ACL kanal kalıbı (`&inventory:*`) step-04.1'de hazır.
* Kötü: en fazla bir kez; bağlantı kopukken yapılan duyuru kaybolur. Burada zararsız: mesaj içerik taşımıyor,
  yalnızca "at" diyor; yedek yenileme var.

### Redis Streams

* İyi: mesaj saklanır; yeniden bağlanan kopya kaçırdığını okur (`XREAD` son kimlikten).
* Kötü: akışın uzunluğu yönetilmeli (`XTRIM`), her kopya son okuduğu kimliği tutmalı. "At" mesajı için fazla; kaçan
  mesajın yerini zaten yeniden abonelikte atma tutuyor.

### Sunucu destekli istemci önbelleği (`CLIENT TRACKING`)

* İyi: Redis, istemcinin okuduğu anahtar değişince kendisi haber verir; kod duyuru yazmaz. Lettuce'ta
  `ClientSideCaching` var.
* Kötü: yalnızca Redis'teki anahtarlar izlenir. Değişiklik tabloda; L1'in kaynağı tablo olduğu sürece işe yaramaz.
  Hash'in kendisini L1 yapmak gerekirdi: her `HGET` bir istemci önbelleği girişi, "yok" cevabı önbelleklenmez.
* Kötü: RESP3 ve bağlantı başına izleme tablosu; Spring Data Redis'te soyutlaması yok.

### Duyuru yok, kısa yenileme

* İyi: hiçbir şey eklenmez.
* Kötü: değişiklik 30 saniye gecikir; süre kısaltılırsa tablo o kadar sık okunur.

### Redis'te kopya: evet (seçilen)

* İyi: kopya sayısı artınca tablo okuması artmaz; açılışta kopyalar tabloyu değil Redis'i okur.
* Kötü: ikinci bir önbellek; yarışı (sayaç) ve süresi yönetilmeli.

### Redis'te kopya: hayır

* İyi: tek önbellek, yarış yok.
* Kötü: her duyuru dört kopyanın dördünün de tabloyu okuması demek; tablo küçük, ama kopya sayısıyla büyür.

### L1 yenilemesi 5 dakika (seçilen)

* İyi: tablo ve Redis daha az okunur; değişiklik zaten duyuruyla gelir.
* Kötü: duyuru kaçarsa ve abonelik kopmadıysa değişiklik 5 dakika gecikebilir.

### L1 yenilemesi 30 saniye

* İyi: kaçan duyurunun etkisi kısa.
* Kötü: duyuru varken gereksiz okuma; 5 dakikanın kazancı tablo ve Redis yükünde.

## Daha Fazla Bilgi

* Redis pub/sub, "at-most-once" iletim: <https://redis.io/docs/latest/develop/pubsub/>
* Redis Lua betikleri, bölünmeden çalışma: <https://redis.io/docs/latest/develop/programmability/eval-intro/>
* Redis Streams: <https://redis.io/docs/latest/develop/data-types/streams/>
* Redis istemci önbelleği (`CLIENT TRACKING`): <https://redis.io/docs/latest/develop/reference/client-side-caching/>
* Spring Data Redis, pub/sub ve `RedisMessageListenerContainer`:
  <https://docs.spring.io/spring-data/redis/reference/redis/pubsub.html>
* Caffeine, yenileme ve süren yenilemenin atılması: <https://github.com/ben-manes/caffeine/wiki/Refresh>
* Facebook memcache, eski değerin yazılması yarışı ve "lease": <https://www.usenix.org/conference/nsdi13/technical-sessions/presentation/nishtala>
* ADR-0027 (L1), ADR-0029 (Redis, ACL)
