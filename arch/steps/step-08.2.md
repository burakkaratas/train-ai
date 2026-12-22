# step-08.2: Kafka ve Avro: rezervasyon olayları, şema kayıt servisi, notification-service

**Konu:** booking rezervasyonun her durum değişikliğini Kafka'ya Avro olayı olarak yayınlar; notification-service olayı
dinler ve kullanıcıya kendi dilinde e-posta gönderir. Olayın şeması bir sözleşmedir: kırıcı değişiklik build'de ve
kayıt servisinde yakalanır. **ADR:** [ADR-0072](../adr/0072-kafka-avro-olaylar-bildirim.md). **Issue:** #10 (#21,
Avro, bu adıma birleşti). **Önceki:** [step-08.1](step-08.1.md) (Jackson 3). **Sonraki:** [step-08.3](step-08.3.md) (bağlantı ve
istemci ince ayarı).

## Bu adımda ne yaptık?

Önce tarama: projede mesaj aracısı yoktu; notification-service boş bir iskeletti (veritabanı ve Redis bağlı, iş yok).
booking'in durum değişiklikleri (açıldı, ödendi, satılamadı, süresi doldu) yalnızca kendi tablosundaydı. Token'da
`email` ve `locale` vardı, `AuthenticatedUser` onları okumuyordu. ADR-0057'nin daralt adımı (sağlayıcı kimliği
zorunlu, geçiş işi ve uç noktası kalkar) bu adıma bırakılmıştı.

Kararlar (sekiz soru, hepsinde önerilen; Avro, eski step-08.3, aynı gün bu adıma birleşti):

* **Aracı:** resmî `apache/kafka` imajı, tek düğüm KRaft, operatörsüz; compose ve kind.
* **Biçim:** Avro; şema üreticide (`booking-service/src/main/avro/BookingEvent.avsc`).
* **Kayıt servisi:** Apicurio Registry 3, depolama PostgreSQL (`registry` şeması).
* **Uyumluluk:** FULL_TRANSITIVE; CI'da build-logic görevi git geçmişindeki her sürüme karşı denetler.
* **Sınıf üretimi:** build-logic'te kendi görevimiz (Avro'nun `SpecificCompiler`'ı).
* **Tüketici hatası:** bloklayan yeniden deneme, sonra DLT; okunamayan mesaj beklemeden DLT'ye.
* **Sözleşme testi:** Stubborn Contract messaging (HTTP sözleşmeleriyle aynı araç).
* **Bildirim:** e-posta, yerelde Mailpit; adres ve dil olayda.

Kod:

```
booking-service/src/main/avro/BookingEvent.avsc                       olayın şeması: tür enum'u (UNKNOWN varsayılan), ayırma birleşimi, decimal tutar, alıcı
infra/build-logic/.../AvroTasks.kt                                    GenerateAvroJava (SpecificCompiler), CheckAvroCompatibility (git geçmişi, iki yön)
infra/build-logic/.../reservation.kafka.gradle.kts                    eklenti: bağımlılıklar, sınıf üretimi, check'e bağlı denetim, sözleşmelerin şemaları
platform-starter/.../messaging/KafkaDefaultsEnvironmentPostProcessor  reservation.kafka.client-id -> adres, grup, serializer'lar, max.block.ms, log
platform-starter/.../messaging/ReservationKafkaAutoConfiguration      DefaultErrorHandler: üstel yeniden deneme, DLT (ham bayt ve Avro), Avro güveni,
                                                                    yayının devresi, üretici dinleyicisi içeriksiz
platform-starter/.../messaging/ReservationTopics, AvroEventTrust      topic ve DLT tanımı; com.reservation.events Avro'nun güvenilir paketi
platform-starter/.../messaging/KafkaPublishCircuit                 yayının devresi ("kafka"): broker yokken 2 s beklemek yerine düşer
platform-starter/.../tracing/ReservationTracingAutoConfiguration      Kafka izleri: üretici wrap, dinleyici RecordInterceptor
platform-starter/.../security/AuthenticatedUser                       email ve locale claim'leri
booking-service/.../adapter/out/messaging/KafkaBookingEvents          BookingEvents portu: yazmadan sonra, anahtar rezervasyon, devreden geçer,
                                                                    düşerse uyarı
booking-service/.../db/migration/V6__booking_provider_required_contact provider_id NOT NULL, contact_email, contact_locale, eski Quartz işi silinir
notification-service/.../adapter/in/messaging/BookingEventListener    @KafkaListener -> Notifications; UNKNOWN atlanır
notification-service/.../application/service/NotificationService      tekrar ayıklama (processed_event), önce gönder sonra işaretle
notification-service/.../adapter/out/mail/SmtpNoticeMailer            şablonlar messages_{tr,en}, tür ve ayırma türüne göre, tutar ve tarih dile göre
infra/compose.yaml, infra/helm/reservation-infra                      kafka, registry, mailpit
```

Daraltma (ADR-0057): booking V6 ve payment V4 `provider_id`'yi zorunlu yapar (boş satır varsa göç sayısını söyleyip
durur). `ProviderBackfillJob`, payment'ın `provider-assignments` uç noktası, inventory istemcisinin etkinlik ve kaynak
sorguları ve onların sözleşmeleri kalktı.

Testler: platform (`KafkaDefaultsEnvironmentPostProcessorTest`, `ReservationTopicsTest`,
`ReservationKafkaAutoConfigurationTest`: hata işleyici, ham baytlı DLT üreticisi, Avro güveni, devre ve içeriksiz
dinleyici; `KafkaPublishCircuitTest`: ulaşılamama açar, şemanın reddi açmaz); booking
(`BookingEventMapperTest`, `BookingServiceTest`'te yayın ve yarışı kaybeden yayınlamaz, `BookingEventsIT` gerçek Kafka
ve Apicurio, `DataMigrationIT` V6); notification (`BookingEventEvolutionTest`, `BookingEventMapperTest`,
`BookingEventListenerTest`, `NotificationServiceTest`, `SmtpNoticeMailerTest`, `BookingNotificationIT`,
`UnsentNotificationIT`); mesaj sözleşmesi iki tarafta (booking `NotificationTest`, notification
`BookingEventsContractTest`); iki yeni mimari kural.

## Öğrenilecekler

### Okuyanın şeması, yazanın şeması

Avro mesajı alan adı taşımaz; bayt dizisini çözmek için yazanın şeması gerekir. Kayıt servisi bu yüzden var: serializer
şemayı kaydeder ve mesaja şemanın kimliğini yazar, deserializer kimlikten yazanın şemasını alır ve **kendi** (okuyanın)
şemasına çözer. İki şema farklıysa Avro'nun çözümleme kuralları devreye girer: okuyanda olup yazanda olmayan alan
varsayılanını alır, yazanda olup okuyanda olmayan alan atlanır, okuyanın tanımadığı enum değeri enum'un varsayılanı
olur. FULL_TRANSITIVE bu kuralların bütün sürüm çiftlerinde, iki yönde işlediğini garanti eder: hangi servis önce
dağıtılırsa dağıtılsın, DLT'de bekleyen eski mesaj da okunur. `BookingEventEvolutionTest` üç durumu sınar.

### Belirtim ne der, sezgi ne der

Kır ve gör'de `bookingId`'nin tipi `string`'den `bytes`'a çevrildi ve denetim **geçti**: Avro belirtimi `string` ile
`bytes`'ı birbirine yükseltilebilir sayar (aynı bayt dizisi). `string`'den `int`'e geçiş ise `TYPE_MISMATCH`. Uyumluluğu
sezgiyle değil, belirtimin çözümleme kurallarıyla düşünmek gerekir; denetim de onları uygular (Avro'nun
`SchemaCompatibility`'si, kayıt servisininkiyle aynı).

### Avro 1.12'nin sınıf denetimi

CVE-2024-47561'in düzeltmesi: Avro adı şemadan gelen bir sınıfı yüklemeden önce güvenilir listeye bakar; liste yalnızca
`java.lang` ve `java.math`. İlk koşuda hem yayın hem okuma `SecurityException: Forbidden
com.reservation.events.booking.BookingEvent` ile düştü. Platform (`AvroEventTrust`) yalnızca kendi olay paketini ekler;
sistem özelliğiyle (`org.apache.avro.SERIALIZABLE_PACKAGES`) de olurdu, ama o, sınıf ilk yüklendiğinde okunur ve
sıralamaya bağlıdır.

### Bloklayan yeniden deneme sırayı korur

Aynı rezervasyonun olayları aynı anahtarla aynı bölüme gider. Dinleyici hata verince Spring Kafka aynı mesajı yeniden
dener ve bölümün sonraki mesajları bekler: CONFIRMED, CREATED'dan önce işlenmez. Bloklamayan yeniden deneme
(`@RetryableTopic`) mesajı ayrı bir topic'e taşır ve sıra bozulur. Bedeli: denemeler sürerken bölüm bekler (en çok
yaklaşık 3,5 s).

### En az bir kez, iki kez değil

Yeniden deneme işi tekrarlar; booking'in olayı da (ileride outbox ile) iki kez gelebilir. Tüketici olayın kimliğini
saklar (`processed_event`), aynı kimlik ikinci kez e-posta göndermez. Sıra önce gönder, sonra işaretle: işaretleme düşerse
e-posta bir kez daha gider; tersi olsaydı hiç gitmeyebilirdi.

### Java özellikleri

* **Pattern matching for switch** (JEP 441): birleşimin üç kaydı (`case SlotAllocation slot -> ...`), tür enum'unun
  eksiksiz `switch`'i (yeni değer derleyiciyi düşürür).
* **Unnamed variables** (JEP 456): `CompletableFuture<?> _ = kafka.send(...)`, `(_, failure) -> ...`.
* **Sealed** (JEP 409): notification'ın `Allocation`'ı.

## Kendin dene

```bash
# 1. Birim, entegrasyon ve sözleşme testleri
cd notification-service && ./gradlew test integrationTest contractTest
cd booking-service && ./gradlew test --tests '*BookingEventMapperTest' integrationTest --tests '*BookingEventsIT' contractTest

# 2. compose: altyapı ve bir rezervasyon; e-posta Mailpit'te
# Var olan bir veritabanında (veri klasörü eski, init betikleri bir daha koşmaz) kayıt servisinin rolü bir kez elle,
# kayıt servisi açılmadan önce: yoksa "password authentication failed for user registry" ile çıkar ve --wait düşer.
docker compose -f infra/compose.yaml up -d --wait postgres
docker compose -f infra/compose.yaml exec postgres psql -U postgres -d reservation -c \
  "CREATE ROLE registry LOGIN PASSWORD 'registry'; GRANT CONNECT ON DATABASE reservation TO registry;
   CREATE SCHEMA registry AUTHORIZATION registry; ALTER ROLE registry SET search_path = registry;"
docker compose -f infra/compose.yaml up -d --wait
infra/smoke/smoke.sh                                   # ayse'nin rezervasyonu: CREATED, CONFIRMED
open http://localhost:8025                             # iki Türkçe e-posta

# 3. Olaylar ve şema
docker compose -f infra/compose.yaml exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list
curl -s localhost:8280/apis/registry/v3/groups/default/artifacts | jq '.artifacts[].artifactId'

# 4. Kırıcı şema değişikliği build'i düşürür (şema commit'lenmiş olmalı: denetim git geçmişine karşı)
#    BookingEvent.avsc'ye varsayılansız alan ekle, sonra:
cd booking-service && ./gradlew checkAvroCompatibility
```

## Ölçüm

Tablo ADR-0072'de (deneyler compose'ta; kind'da smoke). Özet:

* Olay Kafka'da 280 B (5 B önek + Avro), aynı olay JSON'da 551 B; Avro yazmada yaklaşık iki, okumada beş kat hızlı
  (olay başına 1–2 µs).
* Kafka kapalıyken rezervasyon 201 ama her istek 2 s bekliyordu (`max.block.ms`); devreyle ilk üç istekten sonra
  50–63 ms. Olay yine kayıp: outbox step-10'da.
* Mailpit kapalıyken olay üç kez yeniden denendi, sonra DLT'ye düştü; başlıkta nedeni (`UnknownHostException:
  mailpit`).
* Smoke'un ödeme izi beş serviste: booking'in `booking.events publish` span'i, notification'ın `booking.events
  process` span'i aynı izin altında.

CI (579ce22) yeşil: kind işi smoke'u geçti (üç düzeltme commit'inden sonra; kır ve gör 11 ve ADR-0072 Doğrulama).

## Kır ve gör

1. **Varsayılansız alan.** Şemanın commit'lenmiş sürümüne `{"name":"channel","type":"string"}` eklendi:
   `checkAvroCompatibility` düştü: `BookingEvent.avsc (<commit> sürümüne karşı, yeni şema eski olayı okuyamaz):
   READER_FIELD_MISSING_DEFAULT_VALUE /fields/10 channel`. Aynı alan `"default": "email"` ile geçti; enum'a `CANCELLED`
   eklemek de geçti (enum'un varsayılanı var).
2. **Tür değişikliği.** `bookingId`: `string` → `bytes` **geçti** (Avro'da yükseltilebilir), `string` → `int` düştü:
   `TYPE_MISMATCH /fields/3/type reader type: INT not compatible with writer type: STRING`.
3. **Avro'nun sınıf denetimi.** Güvenilir paket eklenmeden ilk koşu: notification'ın üç Kafka testi yayında
   `SecurityException: Forbidden com.reservation.events.booking.BookingEvent! This class is not trusted to be included
   in Avro schemas` ile düştü.
4. **İstemcinin ayar dökümü.** Kafka istemcisi açılışta bütün ayarlarını yüz satırlık tek bir INFO kaydında yazar;
   `StructuredLoggingIT` (log şeması, ADR-0059) bu satırda düştü. Platform `AbstractConfig`'i WARN'a çeker.
5. **Kayıt servisinin ortam değişkeni.** Apicurio'nun genel uyumluluk kuralı `APICURIO_RULES_GLOBAL_COMPATIBILITY`;
   ilk denemedeki yanlış adla (`APICURIO_RULES_DEFAULT_GLOBAL_COMPATIBILITY`) kural **sessizce** uygulanmadı:
   varsayılansız alan eklenmiş sürüm kabul edildi. Doğru adla 400 "Incompatible artifact" (Apicurio 3 kural
   ihlalinde 409 değil 400 döner); bilinmeyen ad için uyarı yok.
6. **Error Prone'un yanlış alarmları.** Aynı Gradle koşusunda `spotlessApply` ile derleme birlikte çalışınca spotless
   dosyayı derleme sırasında yeniden yazdı; Error Prone yorumları diskten okuduğu için `NotJavadoc` doğru Javadoc'a
   "yorum" dedi, `ParameterName` `IndexOutOfBoundsException` ile çöktü. `spotlessApply` ayrı koşunca ikisi de geçti.
7. **Kafka kapalı.** `docker stop reservation-kafka-1`, altı rezervasyon: hepsi 201, her biri 2,06–2,18 s; booking'in
   logunda altı "Booking event not published, it is lost". Sonra platforma yayının devresi eklendi
   (`KafkaPublishCircuit`): aynı deneyde ilk üç istek 2 s, devre açıldı ("kafka devresi açıldı: ... 10000 ms
   reddedilecek"), sonrakiler 50–63 ms. Kafka açılınca 10 s sonra yarı açık, iki gönderimle kapalı.
8. **Logda kişisel veri.** Aynı deneyde Boot'un `LoggingProducerListener`'ı her düşen gönderimde ERROR satırına
   olayın kendisini yazdı: `payload='{"eventId": ..., "recipient": {"email": "ayse@reservation.test", ...}}'`. Platform
   dinleyicinin içeriğini kapattı; satırda artık yalnızca anahtar, topic ve hata (`Topic booking.events not present in
   metadata after 2000 ms.`).
9. **Mailpit kapalı.** `docker stop reservation-mailpit-1`, bir rezervasyon: notification üç kez "Record in retry and
   not yet recovered", dördüncü düşüşte `booking.events.DLT`'nin offset'i 0 → 1; başlıklar
   `kafka_dlt-exception-cause-fqcn: org.springframework.mail.MailSendException`, iletide `UnknownHostException:
   mailpit`. Mailpit açılınca sonraki olaylar e-posta oldu; DLT'deki olay kendiliğinden yeniden işlenmez.
10. **Eski veri klasörü.** compose'un PostgreSQL birimi bu adımdan önce açılmıştı: kayıt servisi "password
    authentication failed for user registry" ile çıktı, `up --wait` düştü. "Kendin dene"deki SQL, kayıt servisi
    açılmadan önce bir kez.
11. **Yazılabilir kök dosya sistemi.** Kafka kapsayıcısı ilk sürümde yazılabilir kökle açıldı (başlatma betiği
    yapılandırmayı `/opt/kafka/config`'e yazar); CI'daki Trivy `KSV-0014` ile düştü. Kök salt okunur olunca betiğin
    yazdığı üç yer ayrı emptyDir oldu: `/opt/kafka/config` (son yapılandırma), `/opt/kafka/logs` (GC logu), `/tmp`
    (günlük klasörü).
12. **Kafka pod'u yeniden oluştu.** Bu değişikliği kind'a uygulayınca pod yeniden açıldı; emptyDir boş geldi, topic'ler
    gitti (`kafka-topics.sh --list`: yalnızca `__consumer_offsets`). Topic'i servisler yalnızca açılışta verir
    (`NewTopic`), kendiliğinden topic açılmaz: booking'in her rezervasyonunda "Topic booking.events not present in
    metadata after 2000 ms." ve "Booking event not published, it is lost", smoke'ta Mailpit'e e-posta gelmedi.
    booking ve notification yeniden başlatılınca (`kubectl rollout restart`) iki topic geri geldi, smoke geçti.
    Kalıcı Kafka (birim ya da yönetilen servis) ve outbox gelene dek Kafka'yı yeniden başlatan, iki servisi de
    yeniden başlatır.

