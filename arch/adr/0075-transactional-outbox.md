---
status: "proposed"
date: 2026-12-22
decision-makers: [proje ekibi]
---

# Transactional Outbox platformda: olay durumu yazan işlemde `outbox_event`'e, kendi yayınlayıcımız commit sonrası uyanır ve 1 s'de bir tarar, advisory lock ile tek etkin yayınlayıcı; gönderilen satır işaretlenir, 7 gün sonra silinir

## Bağlam ve Problem

step-08.2'den (ADR-0072) beri olaylar işlem commit edildikten sonra doğrudan `KafkaTemplate.send` ile gider ve sonucu
beklenmez. step-09'da (ADR-0074) üç servis (booking, payment, inventory) birbirine olaylarla bağlandı; olay artık bildirim
değil, saga'nın adımı. Yayın "en çok bir kez" (issue #12):

* Broker'a ya da kayıt servisine ulaşılamazsa durum yazılmış kalır, olay kaybolur (uyarı satırı `*.event.publish`).
  Ödeme isteği (`PAYMENT_REQUESTED`) kaybolursa rezervasyon `PAYING`'de kalır; süre aşımı işi tutmanın bitişinde HTTP
  ile kapatır (ADR-0074, emniyet ağı), yani dakikalar sonra.
* Süreç commit'ten sonra, göndermeden önce ölürse (dağıtım, OOM) olay iz bırakmadan kaybolur.
* Broker kapalıyken her istek `max.block.ms` (2 s) bekler, sonra devre (ADR-0072) açılır; istek hızlanır ama olay yine
  kaybolur.
* Tersini yapmak (önce yayın, sonra commit) yazılmamış durumun olayını çıkarır; ikisini aynı anda yapmak için
  veritabanı ile Kafka arasında dağıtık işlem gerekir (2PC; Kafka XA desteklemez).

Soru: durum değişikliği ile olayı biri olup öbürü olmayacak biçimde nasıl bağlarız? Kafka kapalıyken yapılan işlemin olayı
sonra yayınlanmalı, uygulama yayından önce çökerse olay kaybolmamalı; sıra, tekrar teslim ve tablonun büyümesi nasıl
yönetilir?

## Karar Etkenleri

* Kabul kriterleri: Kafka kapalıyken yapılan işlemin olayı sonra yayınlanır; uygulama yayından önce çökerse olay
  kaybolmaz (issue #12).
* Özellik tüm servislere platformdan gelir (ADR-0013): servis yalnızca `Outbox.add` çağırır.
* İstek yolunda ağ beklenmez: işlem kayıt servisine (Apicurio) ya da broker'a gitmez.
* Saga gecikmesi step-09'dakine yakın kalmalı (202'den sonuca onlarca milisaniye, ADR-0074 Ölçüm).
* Aynı rezervasyonun olayları sırayla gitmeli (aynı anahtar, aynı bölüm; ADR-0072).
* Tüketiciler zaten tekrara dayanıklı (durum makinesi ADR-0074, `processed_event` ADR-0072): "en az bir kez" yeterli.
* Yeni altyapı (Kafka Connect, Debezium) kind, compose, CI ve AWS'de ayrı bir işletme yükü; diskte yer dar.

## Değerlendirilen Seçenekler

1. Yayınlayıcı: platformda kendi yoklayan yayınlayıcımız (seçildi) / Debezium CDC (Kafka Connect, outbox event router) /
   Spring Modulith olay kaydı ve dışa aktarma / Kafka işlemi ile veritabanı işlemini zincirlemek (best effort 1PC).
2. Zamanlama: commit sonrası uyandırma ve 1 s tarama (seçildi) / yalnızca tarama / PostgreSQL `LISTEN/NOTIFY`.
3. Birden çok pod: tek etkin yayınlayıcı, parti başına `pg_try_advisory_xact_lock` (seçildi) / her pod
   `FOR UPDATE SKIP LOCKED` ile kendi partisini alır / Quartz cluster işi (tek düğüm).
4. Temizlik: `sent_at` işaretlenir, 7 gün sonra partiler hâlinde silinir (seçildi) / gönderince hemen silinir /
   aylık partition'lar düşürülür (ADR-0052).
5. Yük: Avro ikili kodlaması, şemasız; şema kimliğini gönderirken serializer ekler (seçildi) / serializer'ın baytları
   (kayıt servisi işlemin içinde) / JSON.

## Karar

### Akış

```text
istek / tüketici                   aynı işlem                         yayınlayıcı (sanal thread)
─────────────────                  ──────────                         ──────────────────────────
BookingService.pay ──► update booking set status='PAYING' ...
                   └─► Outbox.add ─► insert into outbox_event ...
                       commit ──────────────────────────────────────► wake()
                                                                       begin
                                                                       pg_try_advisory_xact_lock(servis)
                                                                       select ... where sent_at is null
                                                                         and failed_at is null order by id limit 100
                                                                       KafkaTemplate.send (sırayla, izin içinde)
                                                                       onaylar beklenir (en çok 15 s)
                                                                       update ... set sent_at = now()
                                                                       commit
```

* `Outbox.add(topic, key, event)` (platform, `com.reservation.platform.outbox`) olayı çağıranın işlemine yazar. İşlem
  yoksa `SystemException` `PLT-SYS-0004`: işlemsiz yazılan olay durumla birlikte geri alınamaz. Kodlanamayan ya da
  okunamayan olay `PLT-SYS-0005` (`eventId` yok, tür olay paketinde değil, yük bozuk). Servis tarafında işlem sınırı
  `TransactionOperations` ile ve yalnızca "yazma + olay" çevresinde (booking `BookingService.written`, payment
  `PaymentService.written`): inventory ya da sağlayıcı beklenirken bağlantı tutulmaz (ADR-0033). Yazma tutmazsa
  (koşullu güncellemeyi başkası kazandı) olay da yazılmaz.
* Tablo platformun migration'ı (`V4__create_outbox_event.sql`), veritabanı olan her servisin şemasında: `id` (kimlik
  sütunu, sıra), `event_id`, `topic`, `message_key`, `event_type`, `payload`, `trace_parent`, `created_at`, `sent_at`,
  `failed_at`, `error`. Bekleyenlerin kısmi indeksi (`where sent_at is null and failed_at is null`), temizliğin kısmi
  indeksi (`sent_at`).
* Servislerin yayıncıları porta dokunmadan değişti: `KafkaBookingEvents` → `OutboxBookingEvents`, `KafkaPaymentEvents`
  → `OutboxPaymentEvents`, `KafkaSaleEvents` → `OutboxSaleEvents`. Eşleme (ADR-0071) ve topic'ler aynı; üretici sözleşme
  testleri `SentMessages.outbox()` ile yakalar.

### Yayınlayıcı

`OutboxRelay` (`SmartLifecycle`) tek bir sanal thread'dir. Commit'ten sonra `JdbcOutbox` bir `TransactionSynchronization`
ile onu uyandırır; uyandırılmazsa `reservation.outbox.poll-interval`'da (1 s) bir tarar. Her parti bir işlemdir:

1. `pg_try_advisory_xact_lock(<servisin adından türeyen anahtar>)`: alamayan pod turu atlar ve 50 ms sonra bir kez
   yeniden dener (tarama aralığını beklemez; yine meşgulse o anki sahibin son sorgusu olayı görür). Aynı anda bir pod gönderir;
   kilit işlemle biter, pod düşerse bağlantısıyla birlikte kendiliğinden bırakılır. Anahtar servis adından türer
   (`UUID v3("outbox:" + reservation.kafka.client-id)`): servisler aynı sunucuyu paylaşsa da birbirini beklemez.
2. En çok 100 bekleyen satır, `id` sırasıyla. Hepsi sırayla gönderilir, sonra onaylar beklenir: idempotent üretici
   (ADR-0073) aynı bölümün kayıtlarını verildiği sırayla yazar.
3. Onaylananlar `sent_at`. Ulaşılamazlıkta (bağlantı, zaman aşımı, devre açık; `KafkaPublishCircuit.isUnreachable`)
   satır bekler, tur biter, sonraki tarama yeniden dener. Gönderilemeyecek olay (yük okunamadı, kayıt servisi şemayı
   reddetti, kayıt çok büyük) kenara konur (`failed_at`, `error`, ERROR logu, metrik): arkasındakiler onu beklemez.
4. Parti boş değilse bir sonraki parti hemen: kilidi tutan, bekleyen kalmayana kadar gönderir; öbür pod'un o arada
   yazdıkları da gider. Parti boşsa beklemeye döner.

İlk sürümde 4. adım "parti doluysa" idi ve kilidi alamayan pod tarama aralığı kadar bekliyordu. İki pod'lu serviste bir
pod'un olayları, öbürü kilidi tutarken commit edilince, 1 s'lik taramayı bekledi: kind ölçümünde booking'in yayın
gecikmesinin p95'i 720 ms çıktı (payment ve inventory 250 ms). Kilit sahibinin boşalana kadar sürmesi ve kısa yeniden
deneme ikisini de kapatıyor (step-10 kır ve gör 11).

Gönderim, olayı yazan isteğin izinde yapılır: `JdbcOutbox` W3C `traceparent`'ı satıra yazar, yayınlayıcı onu bağlam
olarak açıp `send`'i çağırır. Üreticinin span'i isteğin çocuğu olur; tüketicinin izi istekten kopmaz (smoke'un iz
denetimleri değişmeden geçer).

### Teslim: en az bir kez

Satır Kafka onayından sonra işaretlenir. Onaydan sonra, işaretten önce düşen pod'un olayları yeniden gider. Ölçüm
sırasında daha sık bir durum da görüldü: dondurulan broker istekleri almıştı, üretici zaman aşımına düşünce yayınlayıcı
yeniden gönderdi (step-10 kır ve gör 5, `[a, b, a, b, c]`). Tüketiciler tekrarı zaten ayırıyor: booking, payment ve inventory
durum makinesiyle (ADR-0074), notification `event_id` ile (`processed_event`, ADR-0072). Olayın kimliği satırda
sabittir; yeniden gönderilen olay aynı `eventId`'yi taşır.

Kafka işlemleri (`transactional.id`) kullanılmıyor: gönderim ile `sent_at` güncellemesi yine iki ayrı sistemde kalırdı.
Bu yüzden ADR-0073'ün ertelediği `isolation.level` varsayılanında (`read_uncommitted`) kalır; işlemsiz üreticide
`read_committed`'ın etkisi yoktur.

### Sıra

Aynı anahtarın olayları yazıldıkları sırayla gider: tek etkin yayınlayıcı, `id` sırası, bölüm başına sıralı üretici.
İki uç durum yazılı:

* `id` yazılışta alınır, görünürlük commit'te: iki işlemin kimlikleri commit sırasının tersine olabilir. Aynı
  rezervasyonun iki işlemi bunu yapamaz; ikincisi satırın kilidini bekler (koşullu güncelleme), kimliğini birincinin
  commit'inden sonra alır. Farklı rezervasyonların olayları arasında sıra zaten yok.
* Tekrar teslimde bir olayın ikinci kopyası sonrakinden sonra gelebilir (`a, b, a`). Tüketici durum makinesi eski durumu
  uygulamaz (ADR-0074, tekrarlanan olay tablosu).

### inventory: olay satışla aynı işlemde değil

Satış onayı tutma türüne göre Redis'e dokunur ve kendi işlemini kurar (ADR-0033). Olay ayrı bir işlemde outbox'a yazılır
(`BookingSaleService`). Aradaki pencerede süreç ölürse satış yapılmış, olay yazılmamış olur. Tetik olan `CAPTURED`
mesajının offset'i commit edilmediği için Kafka onu yeniden getirir; satış onayı tekrarlanabilir (ADR-0042), sonuç bu kez
yazılır. booking ve payment'ta durum ile olay aynı işlemde.

### Temizlik

Gönderilen satır `sent_at` ile kalır, `reservation.outbox.retention` (7 gün) dolunca platformun Quartz işi
(`OutboxPurgeJob`, saatte bir, `@DisallowConcurrentExecution`) 1000'erlik partilerle siler. Kenara konan satır silinmez:
elle bakılır, `failed_at` ve `error` boşaltılınca yeniden gider. `error` nedeni yazar (ör. `RecordTooLargeException`);
KafkaTemplate'in sarmalayıcısı (`KafkaProducerException: Failed to send`) açılır (step-10 kır ve gör 6).

### Ayarlar ve metrikler

| Ayar (`reservation.outbox.*`) | Varsayılan | Neden |
|---|---|---|
| `poll-interval` | 1 s | Uyandırma kaçarsa en kötü gecikme (başka pod kilidi tutuyordu, Kafka kapalıydı, süreç çöktü) |
| `batch-size` | 100 | Bir işlemde gönderilen; tüketicinin `max.poll.records`'u ile aynı |
| `send-timeout` | 15 s | Partinin onay beklemesi; üreticinin `delivery.timeout.ms`'inden (10 s) uzun |
| `retention` | 7 d | Denetim ve elle yeniden gönderim için; Kafka'nın saklama süresiyle aynı mertebe |
| `purge-interval` | 1 h | Temizlik işinin aralığı |

Metrikler: `reservation.outbox.events{outbox.outcome=sent|failed}`, `reservation.outbox.pending`,
`reservation.outbox.oldest.age` (s; yayının gecikmesi, Kafka kapalıyken büyür). Smoke üç yayıncının `sent` sayacını ve
`failed`'ın yokluğunu denetler.

### Ölçüm

kind, 2026-12-22, test values (dört veritabanı servisi × 2 kopya), iz oranı 0,1; `BookingFlowSimulation` 15
rezervasyon/s, 20 s rampa + 60 s sabit (her koşuda 1060 rezervasyon), ADR-0074'ün koşularıyla aynı yük. Yayın
gecikmesi `sent_at - created_at` (olay satırının commit'i ile Kafka'nın onayı arası), koşunun zaman aralığındaki
satırlardan.

| Koşu | Hata | p95 tut / rez / öde (ms) | Sorgu / ödeme | Sorgu p95 (ms) | Yayın p50 / p95 (ms): booking, payment, inventory |
| --- | --- | --- | --- | --- | --- |
| step-09, sorgu 200 ms, ilk koşu | 0 | 51 / 101 / 58 | 1,02 (1080) | 32 | - |
| step-09, sorgu 200 ms | 0 | 21 / 39 / 29 | 1,00 (1060) | 13 | - |
| step-09, sorgu 25 ms | 0 | 29 / 53 / 35 | 1,84 (1947) | 16 | - |
| outbox, sorgu 200 ms, ilk koşu | 0 | 55 / 119 / 71 | 1,06 (1126) | 36 | 8 / 27, 7 / 17, 5 / 14 |
| outbox, sorgu 200 ms | 0 | 25 / 57 / 41 | 1,00 (1060) | 15 | 6 / 15, 4 / 9, 3 / 8 |
| outbox, sorgu 25 ms | 0 | 25 / 47 / 34 | 2,10 (2229) | 17 | 5 / 14, 4 / 7, 3 / 5 |

Okuma:

* Olay artık işlemde bir satır: rezervasyonun p95'i ısınmış koşuda 39'dan 57 ms'ye, ödemeninki 29'dan 41 ms'ye çıktı.
  Bedeli işlemdeki insert ve yayınlayıcının aynı havuzdan aldığı bağlantılar.
* Yayın gecikmesi p95 5-27 ms: uyandırma commit'ten hemen sonra çalışıyor, tarama (1 s) yalnızca emniyet. Zincirin üç
  adımı (booking → payment → inventory → booking) ortalama 12 ms daha uzun; 25 ms aralıkla ödeme başına sorgu 1,84'ten
  2,10'a çıktı. 200 ms'lik ilk sorgu yine yetişiyor (ısınmış koşuda her ödeme ilk sorguda `CONFIRMED`).
* Bekleyen ve kenara konan satır kalmadı; hiçbir rezervasyon `PAYING`'de takılmadı.
* İlk sürümde (kilidi meşgul bulan yayınlayıcı taramayı bekliyordu) booking'in yayın gecikmesi p95 720 ms, payment ve
  inventory'ninki 250 ms'ydi: iki pod'dan biri her olayda kilidi kaçırıp 1 s bekliyordu. Kilidi 20 ms arayla yeniden
  deneyen ara sürüm soğuk koşuda booking'in havuzunu tüketti (meşgul pod başına saniyede 50 boş işlem, 315 hata).
  Kilit sahibinin tablo boşalana kadar sürmesi ve tek bir 50 ms'lik yeniden deneme ikisini de çözdü (step-10 kır ve
  gör 11). Bu ilk koşular dolan diskle yapıldı (Postgres yoklamaları zaman aşımına düştü); sayıları yalnızca yönü
  gösterir, tabloda yok.
* Kafka donukken (`kill -STOP`, kind'da) rezervasyon ve ödeme isteği yine 2xx döndü, booking'in iki olayı tabloda
  bekledi; Kafka çözülünce 5 s içinde gittiler, rezervasyon sonucuna ulaştı. step-09'da aynı durumda istek
  `max.block.ms` kadar bekliyor, olay commit'ten sonra kayboluyordu.

### Sonuçlar

* İyi, çünkü durum ile olay birlikte commit edilir: broker kapalıyken istek beklemez (`max.block.ms` yok), olay
  kaybolmaz, broker dönünce sırayla gider.
* İyi, çünkü servis yalnızca `Outbox.add` çağırır; tablo, yayınlayıcı, temizlik ve metrikler platformda.
* İyi, çünkü ek altyapı yok: PostgreSQL ve var olan üretici.
* Kötü, çünkü her olay bir satır ve bir güncelleme daha: yazma yükü iki katına yakın, tablo 7 gün büyür.
* Kötü, çünkü teslim en az bir kez: tüketicinin tekrara dayanıklılığı artık zorunlu, yeni bir tüketici bunu unutursa
  yanlış çalışır.
* Kötü, çünkü veritabanı olan her serviste bir yayınlayıcı thread'i ve saniyede bir sorgu var; olay yayınlamayan
  notification'da da (tablo boş, sorgu kısmi indeksle).

### Doğrulama

* Birim: booking `BookingServiceTest` (yazma ve olay tek işlemde; olay işlem dışında yazılınca fake de
  `PLT-SYS-0004` verir; süre aşımı yarışı kaybedince olay yok; booking 85 test), payment 62, inventory 234,
  notification 40; platform 469.
* PIT (eşik 90): booking %97,8, payment %100, inventory %99,3, notification %100, platform %91,4.
* JaCoCo (platform, test + integrationTest, eşik %87): satır %94,1, dal %87,2.
* Entegrasyon:
  * Platform `OutboxRelayIT` (20 test; gerçek PostgreSQL, Kafka yerine `MockProducer`) şunları sınar: commit
    sonrası uyandırma, geri alma, işlem dışı ve okunamayan kimlik, sıra ve tek gönderim, dolu parti, Kafka yanıt
    vermezken bekleme, geçici hatada bekleyen kalma, red ve okunamayan satırda kenara koyma (`error` nedeni yazar),
    kilit, tek yeniden deneme ve taramayı bekleme, iz, durdurma, birikim metrikleri, temizlik.
  * Servis başına `OutboxIT` (`AbstractOutboxIT`, Testcontainers Kafka; booking, payment ve inventory 9'ar test)
    şunları sınar: Kafka donukken işlem commit edilir ve olay sonra gider, uygulama yayından önce durunca olay
    kaybolmaz, dört yayınlayıcı 30 olayı bir kez ve sırayla gönderir.
  * Sayılar: platform 143, booking 184, payment 169, inventory 285, notification 137, api-gateway 72.
* Sözleşme: üretici sözleşmeleri `SentMessages.outbox()` ile `Outbox.add`'i yakalar (booking 15, payment 7,
  inventory 17, notification 2).
* Mimari: ArchUnit (servis başına 29, platform 13), `ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN`. Platformun
  migration geçmişi beş serviste `ErrorMessageOverrideIT` ile denetlenir.
* Kır ve gör (step-10.md 1-14): kilit kalkınca 30 olay 120 kez gider; olay işlem dışında yazılınca 33 birim testi
  düşer; uyandırma kalkınca 3 booking testi ve platform sayacı düşer. Bulgular: `EOFException` ulaşılamama sayılıyordu,
  reddin nedeni `KafkaProducerException`'da kayboluyordu, iki pod'da olay taramayı bekliyordu (p95 720 ms), testler
  sıraya bağlıydı (`trace.id`), `start()`'ta yarış vardı.
* kind: yeni imajlarla smoke geçti ("olaylar outbox'tan gönderildi (üç servis), kenara konan yok"); Kafka dondurma
  deneyi ve ölçüm tablosu yukarıda. Ölçülen imajlarda `start()` düzeltmesi (kır ve gör 14) yoktu; yarış ölçülen
  davranışı değiştirmez. İz, e-posta ve Prometheus denetimleri CI'ın compose smoke'unda.

## Seçeneklerin Artı ve Eksileri

### Kendi yoklayan yayınlayıcımız (seçilen)

* İyi, çünkü ek altyapı yok; her parça (kilit, sıra, işaret, temizlik) kodda ve testte görünür.
* İyi, çünkü uyandırmayla gecikme commit'ten milisaniyeler sonra.
* Kötü, çünkü veritabanına sürekli sorgu ve tablo bakımı; kilit ve sıra mantığı bizim.

### Debezium CDC (Kafka Connect, outbox event router)

* İyi, çünkü WAL'dan okur: yoklama yok, gecikme düşük, commit sırası korunur; uygulamada yayınlayıcı kodu yok.
* Kötü, çünkü Kafka Connect kümesi, PostgreSQL'de mantıksal replikasyon (`wal_level=logical`, replikasyon yuvası) ve
  bağlayıcı yapılandırması; kind, compose ve CI'a yeni bileşen, yuva tüketilmezse WAL birikir.
* Kötü, çünkü Avro ve Apicurio dönüştürücüleri Connect tarafında yeniden kurulur; iz bağlamı başlıkla elle taşınır.

### Spring Modulith olay kaydı ve dışa aktarma

* İyi, çünkü az kod: `@Externalized` olaylar kayda yazılır, yeniden gönderim hazır.
* Kötü, çünkü kayıt Spring uygulama olayları üzerine kurulu: ADR-0043'teki port ve elle eşleme (ADR-0071) yapısına,
  Avro'ya ve topic anahtarına ayrıca uydurulur; sıra ve tek etkin yayınlayıcı garantisi yok.

### Kafka işlemi ile veritabanı işlemini zincirlemek

* İyi, çünkü tablo yok.
* Kötü, çünkü atomik değil: iki commit arasında çökme olayı ya kaybeder ya da yazılmamış durumun olayını bırakır.

### Commit sonrası uyandırma ve tarama (seçilen)

* İyi, çünkü normal yolda gecikme yok, kaçan uyandırmayı tarama yakalar.
* Kötü, çünkü uyandırma yalnızca işlemi yapan pod'da; kilit o an başkasındaysa olay tarama aralığı kadar bekleyebilir.

### Yalnızca tarama

* İyi, çünkü tek yol, en basit.
* Kötü, çünkü saga'nın her adımına tarama aralığı kadar gecikme eklenir (üç adımda ≈ 3 × aralık).

### PostgreSQL `LISTEN/NOTIFY`

* İyi, çünkü pod'lar arası uyandırma da olur.
* Kötü, çünkü dinleyen bağlantı havuz dışında sürekli açık tutulur; bildirim kaçabilir, tarama yine gerekir.

### Tek etkin yayınlayıcı, parti başına advisory lock (seçilen)

* İyi, çünkü sıra korunur, kilit işlemle biter; sahiplik, devir ve kalp atışı gerekmez.
* Kötü, çünkü yayın tek pod'un hızıyla sınırlı (ölçüm: bu yükte sorun değil).
* Kötü, çünkü kilidi alamayan pod'un olayı kilit sahibine ya da yeniden denemeye kalır; ikisi de olmasa tarama
  aralığı kadar bekler (ölçümde bulundu, kilit sahibi boşalana kadar sürer, kilidi bulamayan 50 ms sonra bir kez dener).

### Her pod `FOR UPDATE SKIP LOCKED`

* İyi, çünkü pod'lar paralel gönderir, verim artar.
* Kötü, çünkü aynı anahtarın olayları iki pod'dan aynı anda gidebilir: `CREATED`'dan önce `PAYMENT_REQUESTED`.

### Quartz cluster işi

* İyi, çünkü tek düğüm garantisi hazır (ADR-0044).
* Kötü, çünkü tetiklerin en kısa aralığı ve kurtarma mantığı saniye altı gecikmeye uygun değil; uyandırma yok.

### `sent_at` ve saklama süresi (seçilen)

* İyi, çünkü ne gönderildiği bir hafta veritabanında görünür, elle yeniden gönderim mümkün.
* Kötü, çünkü tablo büyür ve temizlik işi gerekir.

### Gönderince silmek

* İyi, çünkü tablo hep küçük, iş yok.
* Kötü, çünkü iz yalnızca Kafka'da; silme de bir yazma, kazanç küçük.

### Aylık partition'lar

* İyi, çünkü temizlik `drop partition`, WAL'sız.
* Kötü, çünkü saklama süresi bir aydan kısa olamaz; bu boyut için ADR-0052'nin bakım işi fazla.

### Avro ikili kodlaması, şemasız (seçilen)

* İyi, çünkü işlem kayıt servisine gitmez, yük küçük; şema sınıfta.
* Kötü, çünkü satır sınıfın adına bağlı: sınıf yeniden adlandırılırsa bekleyen satır okunamaz (kenara konur).

### Serializer'ın baytları

* İyi, çünkü yayınlayıcı baytı olduğu gibi gönderir.
* Kötü, çünkü serializer şemayı kayıt servisine yazar: işlem ağ bekler, kayıt servisi kapalıyken istek düşer.

### JSON

* İyi, çünkü satır okunur.
* Kötü, çünkü Avro'ya ikinci bir dönüşüm ve tür kaybı (tarih, ondalık).

## Ek Bilgiler

* Transactional Outbox: <https://microservices.io/patterns/data/transactional-outbox.html>; yoklayan yayınlayıcı:
  <https://microservices.io/patterns/data/polling-publisher.html>; işlem günlüğünü izleme:
  <https://microservices.io/patterns/data/transaction-log-tailing.html>
* Debezium outbox event router: <https://debezium.io/documentation/reference/stable/transformations/outbox-event-router.html>
* Spring Modulith olay kaydı: <https://docs.spring.io/spring-modulith/reference/events.html>
* PostgreSQL advisory lock: <https://www.postgresql.org/docs/current/explicit-locking.html#ADVISORY-LOCKS>,
  `pg_try_advisory_xact_lock`: <https://www.postgresql.org/docs/current/functions-admin.html#FUNCTIONS-ADVISORY-LOCKS>
* Kafka idempotent üretici ve teslim anlamı: <https://kafka.apache.org/documentation/#semantics>
* W3C Trace Context: <https://www.w3.org/TR/trace-context/>
* AWS'de: RDS for PostgreSQL advisory lock'ları ve kimlik sütunlarını aynen destekler; yayınlayıcı uygulamada olduğu için
  MSK'ye değişmeden bağlanır. CDC'ye geçilirse karşılığı MSK Connect üzerinde Debezium ve RDS'de mantıksal replikasyon.
* İlgili: ADR-0013 (platform), ADR-0033 (işlem ve Redis), ADR-0042 (satış onayı), ADR-0043 (uygulama olayları), ADR-0044
  (Quartz), ADR-0052 (göçler ve partition), ADR-0071 (elle eşleme), ADR-0072 (Kafka ve Avro), ADR-0073 (üretici
  ayarları), ADR-0074 (koreografi). Issue #12. Yeniden değerlendirme: yayın hızı tek pod'u aşarsa anahtar aralığına göre
  bölünmüş yayınlayıcılar ya da CDC; step-11 (orkestrasyonun komutları da outbox'tan).
