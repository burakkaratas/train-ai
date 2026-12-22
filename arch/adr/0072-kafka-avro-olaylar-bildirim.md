---
status: "accepted"
date: 2026-12-21
decision-makers: [proje ekibi]
---

# Rezervasyon olayları Kafka'da, Avro ile: tek düğüm KRaft, Apicurio Registry 3 (FULL_TRANSITIVE), şema sınıfları build-logic'te üretilir, evrim git geçmişine karşı denetlenir; tüketici hatası bloklayan yeniden deneme ve DLT; notification-service e-postayı kullanıcının dilinde gönderir

## Bağlam ve Problem

booking-service rezervasyonun durumunu değiştirir (açıldı, ödendi ve satıldı, satılamadı, süresi doldu); bunu
bugüne kadar kimseye söylemedi. notification-service boş bir iskeletti. Issue #10 iki şey istiyor: rezervasyon
olayları servisler arasında bir mesaj aracısından duyurulsun, notification-service bildirimi ayırma türüne göre
(slot, adet, aralık) ve kullanıcının dilinde göndersin. Issue #21 (Avro, eski step-08.3) aynı işin serileştirme
yarısıydı; olayın biçimi bir kez seçilir, iki kez değil: #21 bu adıma birleşti, karar tek ADR'de.

Sorular:

* Hangi aracı, nasıl kurulur (compose, kind, AWS)?
* Olay hangi biçimde yazılır, şeması nerede yaşar, evrimi nasıl denetlenir?
* Tüketici bir mesajı işleyemezse ne olur: tekrar mı denenir, atlanır mı, nereye konur?
* Üretici ile tüketici arasındaki sözleşme nasıl sınanır?
* Bildirim neyle gider, kullanıcının adresi ve dili nereden gelir?

## Karar Etkenleri

* Dağıtım sırası serbest (ADR-0068 canary): yeni üretici eski tüketiciyle, eski üretici yeni tüketiciyle bir süre
  birlikte çalışır. Olayın şeması iki yönde de okunabilir kalmalı.
* Olay kalıcı bir sözleşmedir: HTTP'de oasdiff'in yaptığını (ADR-0015) olay şemasında da bir denetim yapmalı, kırıcı
  değişiklik build'i düşürmeli.
* Tüketicinin hatası olayı kaybettirmemeli, okunamayan bir mesaj tüketiciyi durdurmamalı.
* Yayın işlemden sonra (ADR-0043): veritabanına yazılmamış durumun olayı çıkmaz. Kaybolmama garantisi (outbox) bu
  adımda değil, step-10'da; bu adımda yayın "en çok bir kez".
* Operatörsüz, yerelde ve CI'da hafif; AWS'de yönetilen karşılığı olan (ADR-0050, AWS notu).
* Lisans: Apache 2.0 ya da eşdeğeri; topluluk lisanslı (Confluent Community License) bileşen yok.
* Hexagonal yapı (ADR-0010): broker ve şema sınıfları adapter'da; domain ve uygulama yalnızca portu bilir.
* Kişisel veri (e-posta) loglara yazılmaz (ADR-0059).

## Değerlendirilen Seçenekler

Kararın parçaları ayrı ayrı değerlendirildi; seçilenler kullanıcıya soruldu ve onaylandı (2026-12-21).

1. **Aracı:** resmî `apache/kafka` imajı, tek düğüm KRaft, operatörsüz · Strimzi operatörü · Redpanda · Bitnami chart'ı.
2. **Serileştirme:** Apache Avro · JSON (Jackson, ADR-0071) · Protocol Buffers.
3. **Şema kayıt servisi:** Apicurio Registry 3 · Confluent Schema Registry · Karapace · kayıt servisi yok (şema
   sınıfta, başlıkta sürüm).
4. **Uyumluluk kuralı:** FULL_TRANSITIVE · BACKWARD (Confluent'in varsayılanı) · FULL (yalnızca son sürüme karşı).
5. **CI'da evrim denetimi:** build-logic'te Gradle görevi, git geçmişindeki her sürüme karşı · yalnızca kayıt servisinin
   kuralı (çalışırken) · Confluent'in Maven/Gradle eklentisiyle kayıt servisine karşı.
6. **Sınıf üretimi:** build-logic'te kendi görevimiz (Avro `SpecificCompiler`) · `com.github.davidmc24.gradle.plugin.avro`
   · elle yazılmış sınıflar (`GenericRecord`).
7. **Tüketici hatası:** bloklayan yeniden deneme + DLT · bloklamayan yeniden deneme topic'leri (`@RetryableTopic`) ·
   yalnızca log.
8. **Sözleşme testi:** Stubborn Contract messaging (HTTP'deki ADR-0048 ile aynı araç) · Pact message · yalnızca
   entegrasyon testi.
9. **Bildirim:** e-posta, yerelde Mailpit; adres ve dil olayda · notification-service kullanıcıyı Keycloak'tan sorar ·
   SMS/push.

## Karar

**Aracı: tek düğüm Apache Kafka 4.4, KRaft.** compose'ta `kafka` servisi (iki dinleyici: host'taki bootRun için
`localhost:9092`, compose ağı için `kafka:19092`), kind'da `reservation-infra` chart'ında tek kopya Deployment
(`kafka:9092`, `Recreate`, emptyDir). ZooKeeper yok, operatör yok. Kendiliğinden topic açılmaz
(`auto.create.topics.enable=false`): yanlış yazılmış ad sessizce yeni topic olmaz; topic'i servis `NewTopic` bean'i
olarak verir (`ReservationTopics`: olay topic'i 3 bölüm, DLT 1 bölüm). Kalıcılık yok (compose ile aynı); kaybolmama
step-10'un işi.

**Olaylar Avro'da, şeması üreticide.** `booking-service/src/main/avro/BookingEvent.avsc`: kayıt `BookingEvent`
(`com.reservation.events.booking`), tür enum'u `BookingEventType` (`UNKNOWN` varsayılan: eski tüketici yeni türü
`UNKNOWN` okur ve atlar), ayırma üç kaydın birleşimi (`SlotAllocation`, `QuantityAllocation`, `RangeAllocation`;
ADR-0039'un üç türü), tutar `decimal(12,2)`, zamanlar `timestamp-millis`, alıcı (`email` isteğe bağlı, `locale`
varsayılan `tr`). Topic `booking.events`, anahtar `bookingId`: aynı rezervasyonun olayları aynı bölümde, sırayla.

**Kayıt servisi: Apicurio Registry 3.4, depolama PostgreSQL.** Üreticinin serializer'ı
(`io.apicurio.registry.serde.avro.AvroKafkaSerializer`) şemayı ilk yayında kaydeder, mesaja şemanın kimliğini yazar;
tüketicinin deserializer'ı yazanın şemasını kayıt servisinden alır ve üretilen sınıfa (okuyanın şeması) çözer.
Şemalar PostgreSQL'in `registry` şemasında, kendi rolüyle (ADR-0022'nin servis başına rol ve şema kuralı; bağlantı
havuzu 2-10, ADR-0064 bütçesine girer). compose'ta `http://localhost:8280/apis/registry/v3`, kind'da
`http://registry:8080/apis/registry/v3`; sağlık Quarkus'un yönetim portunda (9000, `/health/ready`). Serializer
iç içe adlı türleri (`Money`, `Recipient`, üç ayırma kaydı, tür enum'u) ayrı artifact olarak kaydeder, ana şema
(`booking.events-value`) onlara referans verir; uyumluluk kuralı her birine ayrı uygulanır. Mesajın başında 5 baytlık
önek: sıfır baytı ve 4 baytlık içerik kimliği.

**Uyumluluk: FULL_TRANSITIVE, iki yerde.** Kayıt servisinin genel kuralı
(`APICURIO_RULES_GLOBAL_COMPATIBILITY=FULL_TRANSITIVE`): yeni şema bütün eski sürümlerle iki yönde okunabilir
olmalı, yoksa kayıt 400 "Incompatible artifact" ile reddedilir ve yayın düşer. Aynı kural build'de:
`checkAvroCompatibility` (build-logic, `check`'e bağlı) servisin her `.avsc`'sini git geçmişindeki bütün sürümleriyle Avro'nun
`SchemaCompatibility.checkReaderWriterCompatibility`'siyle iki yönde karşılaştırır; uyumsuzsa build düşer ve
uyumsuzluğun yerini yazar. Sığ klonda görev düşer (sessizce atlamaz); CI'ın checkout'u tam geçmişle
(`fetch-depth: 0`). Kural: alan yalnızca varsayılanla eklenir, varsayılanı olan alan çıkarılabilir, enum'a değer
eklenebilir (varsayılanı var), tür değişmez.

**Sınıflar build-logic'te üretilir.** `reservation.kafka` eklentisi `generateAvroJava` görevini kurar (Avro'nun
`SpecificCompiler`'ı; `String` tipi, özel alanlar, setter yok, `BigDecimal`): üreticinin kendi şemaları ve tükettiği
üreticilerin şemaları (`reservationEvents { consumes("booking-service") }`, depo içinden, HTTP sözleşmelerindeki gibi
ADR-0048) `build/generated/sources/avro/main`'e. Üretilen sınıflar Checkstyle, Error Prone, JaCoCo ve ArchUnit'in
`com.reservation.<servis>` analizine girmez; javac'ın `serial` uyarısı üretilen sınıfta bastırılır.

**Avro'nun sınıf denetimi.** Avro 1.12 adı şemadan gelen sınıfı yüklemeden önce denetler (CVE-2024-47561'in
düzeltmesi, 1.11.4/1.12.0); varsayılan güvenilir liste yalnızca `java.lang` ve `java.math`. Platform
(`AvroEventTrust`, `ReservationKafkaAutoConfiguration` kurar) listeye yalnızca `com.reservation.events` paketini
ekler. Avro sürümü 1.12.2; Trivy ve dependency-check'ten geçer.

**Platformun Kafka varsayılanları.** Servis yalnızca `reservation.kafka.client-id` verir
(`KafkaDefaultsEnvironmentPostProcessor`, en düşük öncelik): adres, istemci adı ve tüketici grubu servisin adı,
anahtar metin, değer Avro, `earliest`, `ErrorHandlingDeserializer` (okunamayan mesaj tüketiciyi durdurmaz),
`max.block.ms=2000` (broker yokken yayın 60 s değil 2 s bekler), istemcinin açılıştaki ayar dökümü
(`AbstractConfig`, INFO) yazılmaz. Boot'un üretici dinleyicisi (`LoggingProducerListener`) gönderim hatasında
mesajın kendisini de ERROR'a yazardı, olayla birlikte alıcının e-postasını; platform içeriği kapatır
(`setIncludeContents(false)`, ADR-0018), anahtar, topic ve hata kalır. Ortam değişkenleri (`SPRING_KAFKA_BOOTSTRAP_SERVERS`,
`SPRING_KAFKA_PROPERTIES_APICURIO_REGISTRY_URL`) her zaman üstün; Helm bunları `global.kafka.*`'dan yazar. İzler
OpenTelemetry'nin Kafka enstrümantasyonuyla (ADR-0061): üretici `KafkaTelemetry.wrap`, dinleyici `RecordInterceptor`;
yayının izi tüketicinin işine bağlanır.

**Tüketici hatası: bloklayan yeniden deneme, sonra DLT.** Platformun `DefaultErrorHandler`'ı: dinleyici hata
fırlatırsa aynı mesaj üstel beklemeyle yeniden denenir (`reservation.kafka.retry.*`: 3 deneme, 500 ms, ×2, en çok
5 s); bölümün sonraki mesajları bekler, sıra bozulmaz. Denemeler biterse mesaj `<topic>.DLT`'ye yazılır (başlıklarda
hata, asıl topic, bölüm, offset), offset ilerler. Okunamayan mesaj (`DeserializationException`) yeniden denenmez,
ham baytlarıyla beklemeden DLT'ye. Yeniden deneme işi tekrarlar: tüketici olayın kimliğini saklar
(`processed_event`, 8 gün), aynı olay ikinci kez e-posta göndermez. Sıra: önce gönder, sonra işaretle; işaretleme
düşerse e-posta bir kez daha gidebilir (en az bir kez), hiç gitmemesinden iyidir.

**Yayın işlemden sonra, port arkasında.** `BookingEvents.publish` (giden port), adapter `KafkaBookingEvents`. booking'in
yazmaları tek ifadelik, işlemsiz (ADR-0046): port yazma döndükten, yani satır commit edildikten sonra çağrılır;
durum değişmediyse (yarış, `update` false) olay yok. Yayın beklenmez (`send` asenkron); düşerse uyarı logu
("Booking event not published, it is lost"), isteğin yanıtı değişmez. Gönderim platformun devresinden geçer
(`KafkaPublishCircuit`, devre adı `kafka`; kayıt, log ve sayaçlar HTTP ve Redis devreleriyle ortak, ADR-0069,
ADR-0070; ayar `reservation.kafka.circuit-breaker.*`, varsayılanlar aynı): broker'a ulaşılamazken her gönderim
`max.block.ms` kadar (2 s) isteği tutardı; devre açılınca gönderim ağa çıkmadan düşer. Düşüş yalnızca ulaşılamama
(Kafka'nın yeniden denenebilir hataları, kayıt servisine G/Ç hatası); şemanın reddi başarı sayılır. Devre ölçümden
sonra eklendi (aşağıda; kullanıcı seçti; seçenekler: devre, `max.block.ms`'yi düşürmek, yalnızca belgelemek;
ADR-0070'teki Redis kararının aynısı). Bir yazma işleme girerse yayın ADR-0043'ün
`@TransactionalEventListener(AFTER_COMMIT)` dinleyicisine taşınır; kaybolmama outbox ile (step-10).

**Bildirim: e-posta, adres ve dil olayda.** booking rezervasyonu açarken token'daki `email` ve `locale` claim'lerini
(`AuthenticatedUser`, platform) rezervasyona yazar (`contact_email`, `contact_locale`; V6); olay taşır.
notification-service sormak için Keycloak'a ya da booking'e gitmez: olay kendine yeter, bildirim rezervasyon anındaki
adrese gider. E-posta Spring Mail ile (yerelde ve kind'da Mailpit, dışarı posta gitmez); şablonlar
`notifications/messages_{tr,en}.properties`, tür ve ayırma türüne göre (`notice.<TÜR>.subject`,
`notice.<TÜR>.<AYIRMA>.body`); tutar ve tarih dile göre biçimlenir, saat dilimi `notification.mail.zone`
(Europe/Istanbul). Desteklenmeyen dil Türkçe'ye düşer. E-postası olmayan kullanıcıya bildirim yok (log). E-posta
adresi loga ve `toString`'e maskeli girer.

**Sağlayıcı kimliği zorunlu (ADR-0057'nin daraltması).** Olay `providerId`'yi her zaman taşır; booking ve payment'ta
kolon `NOT NULL` (booking V6, payment V4: boş satır varsa göç düşer), geçiş işi (`ProviderBackfillJob`) ve
payment'ın `provider-assignments` uç noktası kalktı (oasdiff: bilinçli kırıcı değişiklik, tek istemcisi booking'in
silinen işiydi).

**Mimari kurallar (ADR-0010).** `KAFKA_LISTENERS_ARE_INBOUND_ADAPTERS`: `@KafkaListener` yalnızca `adapter.in.messaging`'de.
`MESSAGING_STAYS_IN_ITS_ADAPTERS`: Spring Kafka, kafka-clients ve üretilen olay sınıfları (`com.reservation.events`)
yalnızca `adapter.in.messaging` ve `adapter.out.messaging`'de; domain ve uygulama olayın biçimini bilmez, eşleme
adapter'da elle (ADR-0071'in kuralı).

### Ölçüm

compose'ta, 2026-12-21, Windows 11 + Docker Desktop; aynı gün kind'da (Terraform, üç düğüm) smoke da geçti: iki e-posta,
beş servis tek izde. kind her imajı üç düğüme ayrı yükler: Kafka, kayıt servisi ve beş servis imajıyla kurulum
yaklaşık 16 GB disk tüketti (990 s).

| Ölçüm | Sonuç |
| --- | --- |
| Olayın boyutu (Kafka günlüğü, `kafka-dump-log.sh`) | anahtar 36 B, değer 280 B (5 B önek + 275 B Avro), tek başlık `traceparent`; tek kayıtlık parti 454 B |
| Aynı olay JSON'da (Jackson, aynı alanlar) | 551 B: Avro'nun yarısı UUID dizeleri (7 × 36 B) |
| Yazma / okuma, olay başına (ısınmış, 2. ve 3. tur) | Avro 1,1–2,1 µs / 1,1–1,2 µs; JSON 2,3–3,7 µs / 5,9–6,2 µs |
| Rezervasyon, Kafka açık | 201, 56–87 ms |
| Rezervasyon, Kafka kapalı, devre yok | 201, her istek 2,06–2,18 s (`max.block.ms`); olay kayıp, uyarı logu |
| Rezervasyon, Kafka kapalı, devre var | ilk üç istek 2,06–2,07 s, devre açıldı (son pencerenin %50'si), sonrakiler 50–63 ms |
| Kafka geri geldi | 10 s sonra yarı açık, iki gönderimle kapalı; e-postalar yeniden gidiyor |
| Mailpit kapalı | üç yeniden deneme (aralar 3,0 s ve 4,8 s: bekleme + SMTP'nin bağlantı denemesi), dördüncü düşüşte DLT'ye; DLT başlığında `MailSendException` / `UnknownHostException: mailpit`; sonraki olaylar işlenmeye devam |
| Uyumsuz şema (varsayılansız alan) kayıt servisine | 400 "Incompatible artifact ... [channel at /fields/10]"; varsayılanlı aynı alan 200 (sürüm 2, kuru deneme) |
| Smoke'un ödeme izi | beş servis tek izde: `booking.events publish` (PRODUCER, booking) ve `booking.events process` (CONSUMER, notification); span'ler api-gateway 2, booking 14, inventory 12, notification 3, payment 7 |
| Kişisel veri | Kafka kapalıyken booking'in, Mailpit kapalıyken notification'ın logunda e-posta adresi yok (devre ve dinleyici düzeltmesinden önce Boot'un dinleyicisi olayı adresiyle ERROR'a yazıyordu) |

### Sonuçlar

* İyi, çünkü olay şeması bir sözleşme oldu: kırıcı değişiklik commit'te (build) ve yayında (kayıt servisi) iki kez
  yakalanır; dağıtım sırası serbest kalır.
* İyi, çünkü tüketicinin hatası olayı kaybettirmez (DLT), okunamayan mesaj tüketiciyi durdurmaz.
* İyi, çünkü bildirim için notification-service başka servise gitmez; booking kapalıyken de bildirim gider.
* Kötü, çünkü yayın "en çok bir kez": broker kapalıyken olay kaybolur (uyarı logu var), outbox'a kadar (step-10).
  Devre yalnızca bekleyişi kısaltır: açılana dek (pencerenin yarısı) istekler 2 s bekler.
* Kötü, çünkü Kafka'nın verisi emptyDir'de: pod yeniden açılınca topic'ler gider, servisler onları yalnızca açılışta
  verir. Kafka'yı yeniden başlatan booking ve notification'ı da yeniden başlatır; arada olaylar kaybolur (kind'da
  ölçüldü). Kalıcı birim ya da yönetilen Kafka (AWS'de MSK) bunu kaldırır.
* Kötü, çünkü bir altyapı bileşeni daha (kayıt servisi) ve onun veritabanı rolü; mevcut veritabanında rol elle açılır
  (hazırlık betiği yalnızca boş veri klasöründe çalışır).
* Kötü, çünkü Avro mesajı insan okuyamaz; incelemek için kayıt servisi ve Avro'yu bilen bir araç gerekir.

### Doğrulama

* Birim: platform (`KafkaDefaultsEnvironmentPostProcessorTest`, `ReservationTopicsTest`,
  `ReservationKafkaAutoConfigurationTest`: devre, dinleyicinin içeriği, Avro'nun güvendiği paket; `KafkaPublishCircuitTest`),
  booking (`BookingEventMapperTest`), notification (`BookingEventMapperTest`, `BookingEventEvolutionTest`: eski olay yeni
  okuyanla, yeni olay eski okuyanla, varsayılansız alan uyumsuz; `BookingNoticeTest`, `BookingEventListenerTest`,
  `ProcessedEventPurgeJobTest`).
* Entegrasyon (Testcontainers: Kafka, Apicurio, PostgreSQL, Mailpit): `BookingEventsIT` (ödenen rezervasyon önce
  CREATED sonra CONFIRMED, şema ilk olayda AVRO artifact olarak kayıtlı), `DataMigrationIT` (booking V6: dolu satırlar
  sağlayıcısını korur, sağlayıcısız satır göçü durdurur), `BookingNotificationIT` (olay → kullanıcının dilinde e-posta,
  aynı olay bir kez, okunamayan mesaj DLT'ye ve dinleyici sürer), `UnsentNotificationIT` (SMTP yok: yeniden deneme,
  sonra DLT, nedeni başlıkta).
* Mesaj sözleşmesi (Stubborn Contract, ADR-0048): booking üretici testi (`NotificationTest`, iki sözleşme), notification
  tüketici testi (`BookingEventsContractTest`, `StubTrigger`). Sınır: Stubborn'un Avro birleşimi ilk uyan dalı seçer ve
  fazla alanları yok sayar; `QuantityAllocation` sözleşmesi `SlotAllocation` olurdu, sözleşmeler slot ve aralıkla.
* Mimari: `KAFKA_LISTENERS_ARE_INBOUND_ADAPTERS`, `MESSAGING_STAYS_IN_ITS_ADAPTERS` (her serviste 29 kural).
* Şema denetimi: `checkAvroCompatibility` varsayılansız alanda ve `string → int`'te düştü, varsayılanlı alanda, enum
  değerinde ve `string → bytes`'ta geçti (kır ve gör, step-08.2).
* Uçtan uca: smoke (compose ve kind, CI): ayşe'ye iki Türkçe e-posta (alındı, onaylandı) Mailpit'te, beş servis tek izde.
* CI (579ce22) yeşil: build (platform, beş servis, mimari kurallar, load-tests), imajlar, config (Helm, Trivy),
  terraform, kind (smoke), sonar. Önceki koşularda Sonar'ın kalite kapısı (Helm'de ephemeral-storage, S6870/S6897),
  Trivy'nin `KSV-0014`'ü (Kafka'nın yazılabilir kökü) ve Dependabot'un açıklı geçişlileri (lz4-java, snappy-java,
  Jackson 2) düzeltildi; Maven Central'ın 429'u yeniden koşuyla geçti.

## Seçeneklerin Artı ve Eksileri

### Aracı: resmî `apache/kafka`, tek düğüm KRaft (seçilen)

<https://hub.docker.com/r/apache/kafka>, <https://kafka.apache.org/documentation/#kraft>

* İyi, çünkü Apache'nin kendi imajı; ZooKeeper yok (Kafka 4'te kaldırıldı), tek konteyner.
* İyi, çünkü AWS'de Amazon MSK aynı protokol: yalnızca adres değişir.
* Kötü, çünkü tek düğüm: kopyalama ve bölüm liderliği yerelde sınanmaz.

### Strimzi operatörü

<https://strimzi.io/>

* İyi, çünkü Kubernetes'te üretim düzeyi (KRaft, kullanıcılar, topic'ler CRD).
* Kötü, çünkü bir operatör daha (CRD'ler, webhook); compose'ta karşılığı yok, ADR-0050'nin operatörsüz kuralına aykırı.

### Redpanda

<https://docs.redpanda.com/>

* İyi, çünkü tek ikili, JVM yok, hızlı açılış; Kafka protokolü ve yerleşik şema kayıt servisi.
* Kötü, çünkü BSL lisansı; AWS'deki yönetilen karşılığı MSK değil, kurs Kafka'nın kendisini öğretir.

### Bitnami chart'ı

* Kötü, çünkü Bitnami'nin ücretsiz imajları 2025'te geri çekildi; sürüm sabitlemesi belirsiz.

### Serileştirme: Avro (seçilen)

<https://avro.apache.org/docs/1.12.0/specification/>

* İyi, çünkü şema mesajdan ayrı, okuyanın ve yazanın şeması ayrı: evrim kuralları belirtimin parçası (varsayılan, birleşim,
  enum varsayılanı).
* İyi, çünkü mesaj küçük (alan adları yok); kayıt servisleri en çok Avro'yu destekler.
* Kötü, çünkü mesaj okunamaz; kod üretimi bir build adımı ister.

### JSON (Jackson, ADR-0071)

* İyi, çünkü okunur, araç gerektirmez; platformun mapper'ı hazır.
* Kötü, çünkü şema yok: evrim kuralı yalnızca "toleranslı okuyucu"; kırıcı değişikliği hiçbir şey yakalamaz. Mesaj
  büyük (ölçüm).

### Protocol Buffers

<https://protobuf.dev/programming-guides/proto3/>

* İyi, çünkü küçük ve hızlı, alan numaralarıyla evrim.
* Kötü, çünkü `protoc` ikilisi ve eklentisi; Kafka ekosisteminde Avro kadar yaygın değil, birleşim (`oneof`) ve
  varsayılanlar proto3'te farklı anlamda.

### Kayıt servisi: Apicurio Registry 3 (seçilen)

<https://www.apicur.io/registry/docs/apicurio-registry/3.0.x/index.html>

* İyi, çünkü Apache 2.0, tek konteyner, operatörsüz; depolama PostgreSQL (ayrı bir Kafka topic'i değil); Confluent uyumlu
  API (ccompat) de var.
* İyi, çünkü kural motoru (geçerlilik, uyumluluk) sunucuda: kural dışı şema 400 "Incompatible artifact" ve farkın yeri (`channel at /fields/10`).
* Kötü, çünkü serde istemcisi kalabalık (kiota, CEL, JSONata, v2 SDK'sı geliyor); ortam değişkeni adları belgede dağınık
  (yanlış adla kural sessizce uygulanmaz, ölçümde görüldü).

### Confluent Schema Registry

<https://docs.confluent.io/platform/current/schema-registry/index.html>

* İyi, çünkü en yaygın; serde'si sade.
* Kötü, çünkü Confluent Community License (Apache değil); şemaları bir Kafka topic'inde tutar (`_schemas`), kalıcılık
  Kafka'ya bağlanır.

### Karapace

<https://github.com/Aiven-Open/karapace>

* İyi, çünkü Apache 2.0, Confluent API'si.
* Kötü, çünkü Python, şemalar yine Kafka topic'inde; daha küçük topluluk.

### Kayıt servisi yok (şema sınıfta)

* İyi, çünkü bileşen yok.
* Kötü, çünkü okuyucu yazanın şemasını bilemez: evrim yalnızca iki tarafın aynı sürümüyle çalışır; dağıtım sırası
  serbest kalmaz.

### Uyumluluk: FULL_TRANSITIVE (seçilen)

<https://www.apicur.io/registry/docs/apicurio-registry/3.0.x/getting-started/assembly-rule-reference.html>

* İyi, çünkü yeni şema bütün eski sürümlerle iki yönde okunur: hangi servis önce dağıtılırsa dağıtılsın, DLT'deki eski
  mesaj da okunur.
* Kötü, çünkü en sıkısı: zorunlu alan hiç eklenemez (ancak yeni bir olay türüyle, yeni bir topic'le).

### BACKWARD

* İyi, çünkü Confluent'in varsayılanı; tüketici önce dağıtılırsa yeter.
* Kötü, çünkü üretici önce dağıtılırsa eski tüketici yeni mesajı okuyamayabilir; canary'de sıra garanti değil.

### FULL (yalnızca son sürüm)

* Kötü, çünkü iki adımlık değişiklik (v1 → v2 → v3) v1'le uyumsuz kalabilir; topic'te v1 mesajı hâlâ durabilir.

### CI denetimi: Gradle görevi, git geçmişine karşı (seçilen)

* İyi, çünkü kayıt servisi gerekmez, build'in içinde, oasdiff'in (ADR-0015) olay karşılığı; kural kayıt servisininkiyle
  aynı (Avro'nun `SchemaCompatibility`'si).
* Kötü, çünkü sığ klonda çalışmaz (CI tam geçmiş çeker); git geçmişindeki her sürüm sayılır, hiç yayınlanmamış ara
  sürüm de.

### Yalnızca kayıt servisinin kuralı

* Kötü, çünkü kırıcı değişiklik ancak çalışırken, ilk yayında görülür: merge'den sonra, üretimde.

### Confluent'in eklentisiyle kayıt servisine karşı

* Kötü, çünkü CI'da erişilebilir bir kayıt servisi ister; Confluent'e özgü API.

### Sınıf üretimi: kendi görevimiz (seçilen)

<https://avro.apache.org/docs/1.12.0/api/java/org/apache/avro/compiler/specific/SpecificCompiler.html>

* İyi, çünkü üçüncü taraf eklenti yok: Avro'nun kendi derleyicisi, configuration cache ve build cache uyumlu, 100
  satır.
* Kötü, çünkü bakım bizde (Avro'nun derleyici API'si değişirse).

### `davidmc24` Gradle eklentisi

<https://github.com/davidmc24/gradle-avro-plugin>

* Kötü, çünkü depo arşivlendi (2023); yeni Gradle sürümlerinde configuration cache sorunları.

### Elle sınıf / `GenericRecord`

* Kötü, çünkü alan adları dizgi: derleyici yanlış adı ya da türü yakalamaz.

### Tüketici hatası: bloklayan yeniden deneme + DLT (seçilen)

<https://docs.spring.io/spring-kafka/reference/kafka/annotation-error-handling.html>

* İyi, çünkü sıra korunur (aynı rezervasyonun olayları sırayla); geçici hata (SMTP kısa süre kapalı) birkaç saniyede
  geçer; kalıcı hata DLT'de incelenir.
* Kötü, çünkü denemeler sürerken bölüm bekler (en çok ~3,5 s).

### Bloklamayan yeniden deneme topic'leri (`@RetryableTopic`)

<https://docs.spring.io/spring-kafka/reference/retrytopic.html>

* İyi, çünkü bölüm beklemez, uzun beklemeli deneme mümkün.
* Kötü, çünkü sıra bozulur (CONFIRMED, CREATED'dan önce işlenebilir); deneme başına ek topic'ler.

### Yalnızca log

* Kötü, çünkü olay kaybolur.

### Sözleşme testi: Stubborn Contract messaging (seçilen)

<https://github.com/stubborn-sh/stubborn-contract>

* İyi, çünkü HTTP sözleşmeleriyle aynı araç ve aynı akış (ADR-0048): sözleşme üreticide, tüketici depo içinden alır;
  Avro gövdesi şemayla doğrulanır.
* Kötü, çünkü küçük bir projenin (SCC'nin devamı) mesajlaşma modülü.

### Pact message

<https://docs.pact.io/getting_started/how_pact_works#non-http-testing-message-pact>

* Kötü, çünkü ikinci bir araç ve broker'ı; projede HTTP sözleşmeleri Stubborn'da.

### Bildirim: e-posta, Mailpit, adres ve dil olayda (seçilen)

<https://mailpit.axllent.org/docs/>

* İyi, çünkü olay kendine yeter: notification-service başka servise bağlanmaz; Mailpit gönderileni arayüzde ve API'de
  gösterir (entegrasyon testi API'den okur).
* Kötü, çünkü kişisel veri olayda ve booking'in tablosunda; kullanıcı adresini değiştirirse eski rezervasyonun
  bildirimi eski adrese gider.

### Kullanıcıyı Keycloak'tan sormak

* Kötü, çünkü her bildirimde servis hesabıyla Keycloak'ın yönetim API'sine çağrı; Keycloak kapalıyken bildirim yok.

## Ek Bilgiler

**Güncelleme (2026-12-22, [ADR-0073](0073-baglanti-ve-istemci-ayarlari.md)):** üretici ve tüketici ayarları platforma
girdi: `acks=all` ve idempotent üretici açıkça, `linger.ms` 5, lz4, `delivery.timeout.ms` 10 s (`request.timeout.ms` 5 s);
tüketici `max.poll.records` 100, `max.poll.interval.ms` 600 s (yeniden deneme toplamına göre), dinleyici eşzamanlılığı
bölüm sayısı (3). Bu ADR'nin kararları değişmedi.

**Güncelleme (2026-12-22, [ADR-0074](0074-saga-koreografi.md)):** olaylar servisler arası işi de taşıyor (koreografi
saga): yeni topic'ler `payment.events` ve `inventory.events` (üreticileri açar), `BookingEvent`'e `PAYMENT_REQUESTED` ve
varsayılanı `null` olan `payment` alanı (FULL_TRANSITIVE içinde). `<topic>.DLT` artık birden çok grubun (`booking.events.DLT`:
payment, inventory, notification); kayıtlar `kafka_dlt-original-consumer-group` başlığıyla ayrılır. Saga tüketicileri
tekrarı `processed_event` yerine durum geçişiyle karşılar. Platformun Kafka test özelleştiricisi Testcontainers'ın Kafka
modülü sınıf yolunda yoksa bağlanmaz (`@WebMvcTest` dilimleri).

**Güncelleme (2026-12-22, [ADR-0075](0075-transactional-outbox.md)):** yayın artık "en çok bir kez" değil, en az bir kez:
olay durumu yazan işlemde `outbox_event` tablosuna yazılır, platformun yayınlayıcısı (`OutboxRelay`) commit'ten sonra
gönderir. Broker kapalıyken istek beklemez ve olay kaybolmaz; yayın devresi (`KafkaPublishCircuit`) yayınlayıcının
gönderimlerini korur. Tekrar teslim tüketicilerin var olan tekrar korumasıyla (`processed_event`, durum geçişi) karşılanır.
Topic'ler, şemalar ve eşleme değişmedi.

* Apache Kafka KRaft: <https://kafka.apache.org/documentation/#kraft>; Docker imajı:
  <https://github.com/apache/kafka/blob/trunk/docker/examples/README.md>
* Spring Kafka hata işleme ve DLT: <https://docs.spring.io/spring-kafka/reference/kafka/annotation-error-handling.html>
* Spring Boot Kafka: <https://docs.spring.io/spring-boot/reference/messaging/kafka.html>
* Avro belirtimi (şema çözümleme, evrim): <https://avro.apache.org/docs/1.12.0/specification/#schema-resolution>
* CVE-2024-47561 (Avro Java SDK, şema ayrıştırma): <https://nvd.nist.gov/vuln/detail/CVE-2024-47561>
* Apicurio Registry 3 yapılandırma: <https://www.apicur.io/registry/docs/apicurio-registry/3.0.x/getting-started/assembly-configuring-the-registry.html>
* OpenTelemetry Kafka enstrümantasyonu: <https://github.com/open-telemetry/opentelemetry-java-instrumentation/tree/main/instrumentation/kafka>
* AWS'de: Amazon MSK (Kafka; KRaft, IAM kimlik doğrulaması), şema kayıt servisi için iki yol: Apicurio EKS'te ve
  depolaması RDS PostgreSQL'de (bu ADR'nin aynısı) ya da AWS Glue Schema Registry (Avro, uyumluluk kuralları var,
  serde'si farklı: `software.amazon.glue:schema-registry-serde`). E-posta Amazon SES (SMTP arayüzü: `spring.mail.*`
  yalnızca adres ve kimlik). step-05.13'ün Terraform'u.
* Issue #10 (#21 birleşti); ilgili ADR'ler: 0010 (hexagonal, ArchUnit), 0015 (oasdiff), 0022 (rol ve şema), 0039
  (ayırma türleri), 0043 (uygulama olayları), 0046 (rezervasyon), 0048 (sözleşme testi), 0050 (Helm, kind), 0057
  (sağlayıcı kimliği), 0059 (log), 0061 (OpenTelemetry), 0064 (bağlantı bütçesi), 0068 (canary), 0071 (JSON).
