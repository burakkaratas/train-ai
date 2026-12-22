# step-10: Transactional Outbox: olay durumla aynı işlemde, kendi yayınlayıcımız

**Konu:** Servislerin olayları artık commit'ten sonra doğrudan Kafka'ya gitmiyor. Olay durumu yazan işlemin içinde
`outbox_event` tablosuna yazılıyor, platformun yayınlayıcısı commit'ten sonra gönderiyor. Böylece biri olup öbürünün
olmadığı durum kalmıyor. **ADR:** [ADR-0075](../adr/0075-transactional-outbox.md). **Issue:** #12. **Önceki:**
[step-09](step-09.md) (koreografi saga). **Sonraki:** step-11 (orkestrasyon saga).

## Bu adımda ne yaptık?

Önce tarama. Üç yayıncı (booking, payment, inventory) commit'ten sonra `KafkaTemplate.send` çağırıyordu ve sonucu
beklemiyordu (ADR-0072). Broker kapalıyken olay uyarı loguyla kayboluyordu. Kayıp ödeme isteğini süre aşımı işi
dakikalar sonra HTTP ile kapatıyordu (ADR-0074, emniyet ağı). booking ve payment'ta use case'lerin işlem sınırı yoktu:
her repository çağrısı kendi işlemindeydi. Önceden hazır olanlar:

* notification olayları `event_id` ile tekilleştiriyordu.
* Saga tüketicileri tekrarı durum makinesiyle ayırıyordu.
* Platformun kendi migration geçmişi (`platform_schema_history`) ve Quartz yardımcıları vardı.
* ADR-0043 "Modulith kaydı" sorusunu, ADR-0073 de `isolation.level`'ı bu adıma bırakmıştı.

Kararlar (bir soru turu, hepsinde önerilen):

* **Yayınlayıcı:** platformda kendi yoklayan yayınlayıcımız. Debezium CDC ve Spring Modulith ADR'de karşılaştırıldı.
* **Zamanlama:** commit'ten sonra yayınlayıcı uyandırılır, ayrıca 1 s'de bir tarar.
* **Birden çok pod:** tek etkin yayınlayıcı. Her parti `pg_try_advisory_xact_lock` alır, satırlar `id` sırasıyla gider.
* **Temizlik:** gönderilen satıra `sent_at` yazılır, 7 gün sonra Quartz işi partiler hâlinde siler.

Kod:

```
platform-starter .../persistence/migration/V4__create_outbox_event.sql    outbox_event, bekleyenlerin ve temizliğin kısmi indeksleri
platform-starter .../outbox/Outbox, JdbcOutbox                             add(topic, key, event): işlem şart (PLT-SYS-0004), Avro ikili, traceparent
platform-starter .../outbox/OutboxRelay                                    sanal thread; uyandırma + tarama, advisory lock, sıra, kenara koyma
platform-starter .../outbox/OutboxPurgeJob, OutboxMetrics, OutboxProperties temizlik işi, reservation.outbox.* metrikleri ve ayarları
platform-starter .../outbox/ReservationOutboxAutoConfiguration             veritabanı + Kafka olan serviste
platform-starter .../contract/SentMessages.outbox()                        üretici sözleşmeleri Outbox.add'i yakalar
platform-starter testFixtures AbstractOutboxIT, ReservationKafka.pause()   tutarlılık testleri, broker'ı dondurma
platform-starter integrationTest .../outbox/OutboxRelayIT                  gerçek PostgreSQL, Kafka yerine MockProducer: sıra, ret, kilit, temizlik
booking .../adapter/out/messaging/OutboxBookingEvents                      KafkaBookingEvents yerine
booking .../application/service/BookingService                             written(): yazma ve olay tek işlemde (TransactionOperations)
payment .../adapter/out/messaging/OutboxPaymentEvents, PaymentService      aynısı; olaysız yazmalar announce() ile kendi işleminde
inventory .../adapter/out/messaging/OutboxSaleEvents, BookingSaleService   olay satış onayından sonra ayrı işlemde
*/src/integrationTest/.../adapter/out/messaging/OutboxIT                   AbstractOutboxIT, servisin olayıyla
infra/smoke/smoke.sh                                                       reservation_outbox_events_total üç serviste, failed yok
```

## Öğrenilecekler

### Dağıtık işlem yerine tek veritabanı işlemi

Durum ile olayı aynı anda yazmanın iki yolu var: veritabanı ile broker arasında dağıtık işlem (2PC) ya da olayı
veritabanına yazıp sonra taşımak. Kafka XA desteklemiyor, 2PC zaten iki sistemi birbirine kilitliyor. Outbox ikinci
yolu seçiyor. İstek yalnızca kendi veritabanına yazıyor ve olay "bir gün gidecek" garantisini aynı commit'ten alıyor.
Broker kapalıyken istek beklemiyor; step-09'da her istek `max.block.ms` (2 s) bekliyordu.

### İşlem sınırı yalnızca yazma ve olayın çevresinde

`BookingService.written(write, announce)` yazma tutarsa olayı yazıyor ve ikisini bir işlemde commit ediyor. Teklif
almak (inventory) ve sağlayıcıyı beklemek (payment) işlemin dışında kalıyor: bağlantı ağ beklenirken tutulmuyor
(ADR-0033). Yazma tutmazsa (yarışı başkası kazandı) olay da yazılmıyor. `Outbox.add` işlem yoksa reddediyor; bu
kuralı birim testlerindeki olay fake'i de uyguluyor.

### "En az bir kez" ve tekrarı göze almak

Yayınlayıcı satırı Kafka onayından sonra işaretliyor. İkisi arasında düşen pod'un olayı yeniden gidiyor. Kafka'nın
idempotent üreticisi yalnızca kendi yeniden denemelerindeki tekrarı önler; zaman aşımından sonra gönderilen kayıt
yenidir. Bu yüzden her tüketici tekrara dayanıklı olmalı. Projede bu zaten vardı (durum makinesi, `processed_event`).
Outbox onu zorunlu kıldı.

### Tek etkin yayınlayıcı ve sıra

Satırlar `id` sırasıyla okunup aynı sırayla gönderiliyor. İki pod aynı anda gönderseydi aynı rezervasyonun
`PAYMENT_REQUESTED`'ı `CREATED`'ından önce gidebilirdi. Bu yüzden her parti işlem düzeyinde bir advisory lock alıyor.
Kilit işlemle bitiyor; pod düşerse PostgreSQL bağlantıyla birlikte bırakıyor. Sahiplik tablosu, kalp atışı ya da devir
mantığı gerekmiyor.

Tek kilidin bir bedeli var: kilidi alamayan pod'un olayı kendisi gönderemiyor. Bu yüzden kilidi tutan, bekleyen
kalmayana kadar gönderiyor (öbür pod'un yazdıkları da); kilidi bulamayan 50 ms sonra bir kez yeniden deniyor. Yine
meşgulse dönmüyor: o anki sahibin son sorgusu onun olayını görüyor. İlk sürüm bunu
yapmıyordu, ölçüm buldu (kır ve gör 11).

### İz başka thread'de sürer

Yayın, isteğin thread'inde değil, yayınlayıcının sanal thread'inde ve sonra oluyor. İz bağlamı taşınmasaydı tüketicinin
izi istekten kopardı ve smoke'un "tek izde dört servis" denetimi düşerdi. `JdbcOutbox` W3C `traceparent`'ı satıra
yazıyor. Yayınlayıcı onu bağlam olarak açıp `send`'i çağırıyor; üreticinin span'i isteğin çocuğu oluyor.

### Java özellikleri

* Sanal thread (JEP 444): yayınlayıcının döngüsü `Thread.ofVirtual()`. Beklerken (`Semaphore.tryAcquire`, Kafka
  onayı) taşıyıcı thread'i tutmuyor.
* İsimsiz değişken (JEP 456): `transactions.execute(_ -> relayBatch())`, `try (Scope _ = parent.makeCurrent())`.
* Kayıt (record): `Pending`, `Round`; Error Prone dizi bileşenli kaydı reddetti (`ArrayRecordComponent`), yük satırı
  eşlerken çözülüyor.

## Kendin dene

```bash
# 1. Birim ve sözleşme testleri (sırayla, platform-starter önce)
(cd platform-starter && ./gradlew test)
(cd booking-service && ./gradlew test contractTest)
(cd payment-service && ./gradlew test contractTest)
(cd inventory-service && ./gradlew test contractTest)

# 2. Tutarlılık testleri (Docker): platformda yayınlayıcının kuralları, her yayıncıda AbstractOutboxIT
(cd platform-starter && ./gradlew integrationTest --tests '*OutboxRelayIT')
(cd booking-service && ./gradlew integrationTest --tests '*OutboxIT')
(cd payment-service && ./gradlew integrationTest --tests '*OutboxIT')
(cd inventory-service && ./gradlew integrationTest --tests '*OutboxIT')

# 3. Sistemde (kind): Kafka'yı dondur, rezervasyon aç, olay tabloda beklesin, Kafka'yı çöz, olay gitsin.
#    scale --replicas=0 değil: Kafka'nın diski emptyDir, pod silinince topic'ler de gider.
node=$(kubectl -n reservation get pods -o wide | awk '/^kafka-/{print $7}')
pid=$(docker exec "$node" pgrep -f 'kafka\.Kafka')
docker exec "$node" kill -STOP "$pid"
LOKI_URL= infra/smoke/smoke.sh   # rezervasyon ve ödeme isteği 2xx; sonuç 30 s'de gelmez, smoke düşer
kubectl -n reservation exec statefulset/postgres -- psql -U postgres -d reservation \
  -c "select event_type, created_at from booking.outbox_event where sent_at is null and failed_at is null"
#   iki satır: rezervasyonun açılışı ve ödeme isteği
docker exec "$node" kill -CONT "$pid"
#   birkaç saniyede aynı sorgu boş; rezervasyon PENDING_PAYMENT ve INSUFFICIENT_FUNDS (smoke'un ilk kartı reddedilir)

# 4. Metrikler (Grafana, Prometheus)
#   reservation_outbox_pending, reservation_outbox_oldest_age_seconds, reservation_outbox_events_total{outbox_outcome}
```

## Ölçüm

Tablo ADR-0075'te. Özet: kind, 15 rezervasyon/s, hata 0, bekleyen ve kenara konan satır yok. Yayın gecikmesi
(`sent_at - created_at`) p95 5-27 ms. İşlemdeki ek satırın bedeli: ısınmış koşuda rezervasyonun p95'i 39'dan 57 ms'ye,
ödemeninki 29'dan 41 ms'ye çıktı. Zincir ortalama 12 ms uzadı; 25 ms aralıkla ödeme başına sorgu 1,84'ten 2,10'a. İlk
sürümde yayın gecikmesi p95 720 ms'ydi (kır ve gör 11).

Kafka donukken rezervasyon ve ödeme isteği 2xx döndü, olaylar tabloda bekledi ve Kafka çözülünce 5 s içinde gitti.

Karşılaştırma step-09'un aynı yükteki koşuları; kind'a bu adımın dört servis imajı yüklendi (gateway değişmedi).
Koşular: `-Ploadtest.rate=15 -Ploadtest.seconds=60 -Ploadtest.rampSeconds=20`, son koşuda `-Ploadtest.pollMillis=25`.

## Kır ve gör

1. **Kilit kalkarsa.** `OutboxRelay.relayBatch`'te `pg_try_advisory_xact_lock`'ın sonucu yok sayıldı. booking
   `OutboxIT.concurrentRelaysPublishEachEventOnceInOrder` düştü: dört yayınlayıcı 30 olayı 120 kez gönderdi. Kilitsiz
   `select` her birine aynı bekleyenleri gösteriyor. Platformun `OutboxRelayIT.aRelaySkipsWhileAnotherHoldsTheLock`'u da
   düştü: kilit başka bir bağlantıdayken olay gitti.
2. **Olay işlemin dışında yazılırsa.** `BookingService.written` yazmayı işlemde yaptı, olayı commit'ten sonra çağırdı
   (step-09'daki sıra). `BookingServiceTest`'te 33 test "olay işlem dışında yazıldı" ile düştü. Fake'in kuralı gerçek
   `JdbcOutbox`'ınkiyle aynı (`PLT-SYS-0004`), servisin her yayın yolu birim testinde kapsanıyor.
3. **Commit sonrası uyandırma kalkarsa.** `JdbcOutbox`'ın `afterCommit`'i yayınlayıcıyı uyandırmadı. Testlerde tarama
   1 saat, olay yalnızca uyandırmayla gidiyor. booking `OutboxIT`'te üç test düştü (commit'ten hemen sonra, broker
   dönünce sıra, iz: 30 s içinde olay yok); platformda uyandırma sayacı 0 kaldı. Üretimde tarama 1 s: olay kaybolmaz,
   gecikir. Uyandırma o gecikmeyi alıyor.
4. **Okunamayan yük ulaşılamazlık sanılıyordu (bulgu).** İlk sürümde yük gönderirken çözülüyordu. Boş yükün
   `EOFException`'ı bir `IOException`: `KafkaPublishCircuit.isUnreachable` onu "Kafka'ya ulaşılamadı" saydı. Satır
   kenara konmadı, bekledi ve arkasındakileri durdurdu. Şimdi yük satır eşlenirken çözülüyor; okunamayan satır
   gönderilmeden kenara konuyor.
5. **Donan broker'da tekrar (bulgu).** `eventsWaitWhileKafkaIsDownAndFollowInOrderWhenItIsBack` ilk sürümünde tam
   eşitlik bekliyordu, `[a, b, a, b, c]` geldi. Broker dondurulunca (`docker pause`) gönderimler zaman aşımına düştü,
   satırlar bekledi. Broker dönünce üreticinin tamponundaki eski kayıtlar da yazıldı, yayınlayıcı aynılarını yeniden
   gönderdi. En az bir kez teslim budur: test sırayı tekrarsız denetliyor, tekrarı tüketici ayırıyor.
6. **Reddin nedeni kayboluyordu (bulgu).** Platformun `OutboxRelayIT`'si Kafka'nın reddettiği olayın `error` sütununda
   `RecordTooLargeException` arıyordu. Sütunda KafkaTemplate'in sarmalayıcısı vardı: `KafkaProducerException: Failed
   to send`. Satıra bakan nedeni göremezdi. Yayınlayıcı artık sarmalayıcıyı açıp nedeni yazıyor.
7. **Platformun kapsam kapısı (bulgu).** Outbox kodu yalnızca servislerin `OutboxIT`'sinde çalışıyordu. Platformun
   JaCoCo kapısı satırda %84'e düştü (eşik %87). Platforma `OutboxRelayIT` yazıldı: gerçek PostgreSQL, Kafka yerine
   `MockProducer` (onay, zaman aşımı ve ret testin elinde). Satır %94,1, dal %87,05.
8. **Yalnızca platformun exception'ları.** İlk sürüm `IllegalStateException`, `IllegalArgumentException`,
   `UncheckedIOException` ve bekleyiş kesilince yeni bir `TimeoutException` atıyordu: ArchUnit
   `ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN` dokuz ihlal saydı (ADR-0016). Şimdi `PLT-SYS-0004` (işlem yok) ve
   `PLT-SYS-0005` (okunamayan olay); kesilen bekleyiş `InterruptedException`'ın kendisi, ulaşılamaz sayılır.
9. **Platform migration'ının geçmişi.** `AbstractErrorMessageOverrideIT.platformMigrationsHaveTheirOwnHistory` beş
   serviste düştü: platformun geçmişinde 4. satır (outbox) var. Liste güncellendi. Tabloyu notification da alıyor,
   orada yayınlayıcı boşta döner.
10. **Zamanlamaya bağlı test (bulgu, adımla ilgisiz).** `ServiceClientResilienceIT.anUnreadableBodyIsNotRetried` tam
    `check`'te üç koşunun ikisinde düştü, tek başına beş koşuda geçti. WireMock testle aynı JVM'de: yüklü koşuda yanıt
    500 ms'lik okuma süresini aştı ve platformun yeniden denemesi ikinci isteği gönderdi. Okuma süresi 1 s, yavaş yanıt
    testinin gecikmesi 3 s.
11. **İki pod'da olay taramayı bekliyordu (bulgu, ölçümde).** kind'da yayın gecikmesinin (`sent_at - created_at`) p95'i
    booking'de 720 ms, payment ve inventory'de 250 ms çıktı; commit sonrası uyandırmayla birkaç ms olmalıydı. Neden: iki
    pod'lu serviste bir pod kilidi tutarken öbürünün uyandırması kilidi bulamıyor, o pod 1 s'lik taramaya dönüyordu;
    kilit sahibi de yalnızca partisini (parti doluysa devamını) gönderiyordu. Şimdi kilidi tutan bekleyen kalmayana kadar
    sürüyor, kilidi bulamayan 50 ms sonra bir kez deniyor. `OutboxRelayIT.aRelayThatFindsTheLockBusyRetriesOnce` bunu
    denetler: yeniden deneme kaldırılınca olay gitmedi (tarama testte 1 saat). İlk düzeltme 20 ms'de bir, kilit
    bulunana kadar deniyordu; meşgul pod saniyede 50 işlem açıyordu, bir kez yetiyor.
12. **Süre aşımı yarışı kaybedince olay (PIT).** booking'de bir mutant sağ kaldı: süre aşımının koşullu güncellemesi
    "hep tuttu" sayılınca da testler geçiyordu. Yarışı kaybeden süre aşımının olay yazmadığını denetleyen test yoktu;
    `Expire.aConcurrentWriterBeatsTheExpiry` eklendi.
13. **Sıraya bağlı test (bulgu, tam check'te).** Platformun tam `check`'inde `AccessLogIT` ve `StructuredLoggingIT`
    düştü: satırda `trace.id` yoktu, tek başlarına geçiyorlardı. `trace.id`'yi MDC'ye `TraceMdcContextStorage` yazar,
    `ContextStorage.addWrapper` ile; sarmalayıcı yalnızca JVM'de bağlamın ilk kullanımından önce takılırsa tutar.
    Spring'siz `OutboxRelayIT` aynı JVM'de önce koşup `makeCurrent` çağırınca saklayıcı sarmalayıcısız kuruluyordu. Geçici
    bir `ClassOrderer` OutboxRelayIT'i öne alınca iki test her seferinde düştü. `OutboxRelayIT`'in `@BeforeAll`'ı artık
    uygulamanın yaptığını yapıyor (`TraceMdcContextStorageInstaller.install()`); aynı sırayla 26 test geçti. Uygulamada
    kurucu ilk bean'den önce çalışır, servisler etkilenmez.
14. **Meşgul kilit testi yük altında boşa geçiyordu (bulgu, JaCoCo).** Tam `check`'te dal kapsamı %86,7'ye düştü (eşik
    %87). Açıkta kalan üç dal yeniden denemenin dallarıydı (`lockBusy && !retried`). Test kilidi 25 ms sonra
    bırakıyordu; yük altında relay'in ilk denemesi bundan sonraya kalınca kilit boş bulundu, test yeniden denemeyi hiç
    sınamadan geçti. Test artık relay'in kilidi meşgul bulmasını bekliyor (`lockBusy()`). Yeni
    `aRelayThatStillFindsTheLockBusyWaitsForTheScan`: yeniden deneme de meşgul bulunca ikinciyi yapmaz, olay taramayla
    gider. Kırıldı: `retried` hep `false` kalınca (her 50 ms deneme) olay 138 ms'de gitti, test 300 ms bekliyordu ve
    düştü. Yeniden deneme kalkınca ilk test düştü. İnceleme bir yarış daha buldu: `start()` thread'i alana yazmadan
    başlatıyordu. Sanal thread atamadan önce koşarsa `worker == self` tutmaz, yayınlayıcı hiç dönmeden durur. Thread
    artık önce alana yazılıyor, sonra başlıyor.
