# step-06.1: İzler, OpenTelemetry Collector ve Grafana LGTM

Karar: [ADR-0056](../adr/0056-izler-opentelemetry-collector-lgtm.md) · İlgili: [ADR-0016](../adr/0016-hata-modeli-problemdetail.md)
(traceId), [ADR-0018](../adr/0018-yapilandirilmis-json-loglama.md) (log) · Issue: #8

## Bu adımda ne yaptık?

* İzler artık bir yere gidiyor. Servisler OTLP/HTTP ile tek bir OpenTelemetry Collector'a gönderiyor, Collector Grafana
  LGTM'e (Tempo) iletiyor. compose'da ve kind'da aynı düzen.
* İzi Spring Boot'un kendi yolu üretiyor: `spring-boot-starter-opentelemetry` (Micrometer Observation, OpenTelemetry
  SDK'sı, OTLP exporter'ı). Ajan yok; servis kodu değişmedi. ADR-0016'nın `traceId`'si artık Tempo'da bir izin kimliği.
* Ayarlar platformda (`TracingDefaultsEnvironmentPostProcessor`): adres ortamdan (`OTEL_EXPORTER_OTLP_ENDPOINT`),
  örnekleme ebeveyne göre (`dev` ve `test` her istek, `prod` yüzde 10), kaynak öznitelikleri, metrik ve log dışa
  aktarımı kapalı.
* Sağlık yoklamaları ve bir işin içinde olmayan sorgular (Quartz'ın küme kaydı) iz üretmiyor: platformun iki
  `ObservationPredicate`'i onları gözlem açılmadan süzüyor.
* Veritabanı sorguları ve Redis komutları da span: JDBC için datasource-micrometer 2.3.1 (build-logic), Redis için Spring
  Boot'un Lettuce gözlemi. Sorgu metni temizlenir, parametreler yazılmaz.
* İz üç katta sınanıyor: her serviste bellekte (`TracingIT`), compose'da ve kind'da smoke betiğinde Tempo'nun API'sinden.
* Collector'ın yapılandırması tek dosya ve CI'da `validate` ile denetleniyor.

```text
platform-starter/build.gradle.kts                  spring-boot-starter-opentelemetry (köprü ve Boot modülünün yerine)
platform-starter/.../tracing/                      TracingDefaultsEnvironmentPostProcessor: adres, örnekleme, kaynak,
                                                   metrik ve log dışa aktarımı kapalı, JDBC ayarları;
                                                   ActuatorObservationPredicate: yoklamalar gözlenmez;
                                                   DetachedQueryObservationPredicate: ebeveynsiz sorgular gözlenmez
platform-starter/src/testFixtures/.../test/        AbstractTracingIT (her servis), AbstractDataTracingIT (veritabanlı),
                                                   TracingTestConfiguration (span'ler bellekte)
<servis>/src/integrationTest/.../TracingIT.java    tek satır
infra/build-logic/.../reservation.persistence      datasource-micrometer-spring-boot ve -opentelemetry (runtimeOnly)
infra/gradle/libs.versions.toml                    starter, opentelemetry-sdk-testing, datasource-micrometer 2.3.1
infra/otel/collector.yaml                          Collector: otlp alıcısı, memory_limiter, batch, otlphttp -> LGTM
infra/otel/validate.sh                             Collector'ın kendi doğrulaması; compose ve chart sürümü aynı mı
infra/compose.yaml                                 otel-collector (0.167.0), lgtm (0.44.0)
infra/compose.apps.yaml                            OTEL_EXPORTER_OTLP_ENDPOINT
infra/helm/reservation-infra/templates/otel.yaml   Collector ve LGTM (dev, test)
infra/helm/reservation*/values*.yaml               global.tracing: adres ve oran (prod 0.1)
infra/terraform/kind/                              Collector'ın yapılandırması file() ile, iki imaj önceden yüklenir
infra/smoke/smoke.sh                               ödemenin izi Tempo'da: dört servis, PostgreSQL, Redis
.github/workflows/ci.yml                           config işinde Collector doğrulaması; kind'da Tempo'ya port-forward
```

## Öğrenilecekler

### İz, span, bağlam

Bir **iz** (trace) bir isteğin bütün servislerdeki yolculuğu; kimliği 16 baytlık `traceId`. İz **span**'lerden oluşur:
her span bir iş (bir HTTP isteği, bir sorgu, bir Redis komutu), başlangıcı, süresi, öznitelikleri ve bir ebeveyni var.
Servisler arasında bağı **bağlam taşıma** (propagation) kurar: istemci isteğe W3C `traceparent` başlığını ekler, sunucu
onu okuyup kendi span'ini o ebeveynin altına açar.

```text
traceparent: 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01
             │  │                                │                └ bayraklar: 01 örneklenmiş, 00 değil
             │  │                                └ ebeveyn span (8 bayt)
             │  └ iz (16 bayt)
             └ sürüm
```

Proje bunu step-01.17'den beri yapıyordu: `traceId` loglarda ve hata yanıtında vardı. Eksik olan, span'lerin bir yere
yazılmasıydı (exporter).

### Kim üretiyor: starter, ajan, OTel starter

| | Spring Boot'un starter'ı (seçilen) | OpenTelemetry Java ajanı | OpenTelemetry'nin Spring starter'ı |
|---|---|---|---|
| Nasıl | Spring'in gözlemleri (Micrometer Observation) OTel SDK'sına köprülenir | `-javaagent`: bytecode açılışta değiştirilir | OTel'in kendi Spring enstrümantasyonu |
| Kod | yok (bağımlılık ve ayar platformda) | yok (komut satırı) | yok |
| JDBC, Redis | JDBC için ek kütüphane; Redis Spring Boot'ta | kendiliğinden | JDBC kendiliğinden |
| Mevcut köprü | aynı köprü | çakışır (iki enstrümantasyon) | yerini alır |
| Leyden, native | uyumlu | native'de yok | uyumlu |

Seçim projenin zaten kullandığı yolun devamı: Micrometer Tracing'in OpenTelemetry köprüsü HTTP, güvenlik ve Lettuce
gözlemlerini üretiyordu; starter yalnızca SDK'yı ve exporter'ı ekledi.

### Bir ortam değişkeni, üç sinyal

Spring Boot 4.2 OpenTelemetry'nin kendi ortam değişkenlerini okuyor
(`OpenTelemetryEnvironmentVariableEnvironmentPostProcessor`). `OTEL_EXPORTER_OTLP_ENDPOINT=http://otel-collector:4318`
verilince izin adresi `.../v1/traces` oluyor. Kaynağı okuyunca görülen: **aynı değişken metrik (`/v1/metrics`) ve log
(`/v1/logs`) adreslerini de dolduruyor**, starter da ikisinin exporter'ını getiriyor. Kapatılmasaydı servisler step-06.4
ve step-06.2'nin kararı verilmeden Collector'a metrik ve log itmeye başlardı; Collector'da onlar için boru hattı yok.
Platform ikisini açıkça kapatıyor. Adres verilmezse Spring Boot izin exporter'ını hiç kurmuyor: testlerde ve adresi olmayan
bir ortamda izler üretilir (log ve hata yanıtı `traceId` taşır), dışarı gitmez.

### Ebeveyne göre örnekleme

Her isteği saklamak üretimde pahalı; Spring Boot'un varsayılanı yüzde 10. Ama kararı her servis kendi verseydi bir iz
gateway'de olur, booking'de olmazdı. **Ebeveyne göre** örneklemede kararı zincirin ilk servisi verir ve `traceparent`'ın son
baytıyla aktarır; ötekiler ona uyar. `AbstractTracingIT.anUnsampledCallerIsNotSampled`: oran 1.0 iken bile `-00` ile
gelen istek için hiçbir span yazılmaz. `traceId` yine üretilir: log ve hata yanıtı onu taşır, Tempo'da karşılığı yoktur.

| Profil | Oran | Neden |
|---|---|---|
| `dev`, `test` | 1.0 | öğretici: her istek görünür; CI'daki iz doğrulaması rastlantıya kalmaz |
| profilsiz, `prod` | 0.1 | Helm `values-prod.yaml` açıkça yazar (`global.tracing.samplingProbability`) |

Hataları ve yavaş istekleri her zaman tutmak için kuyruk örneklemesi (Collector'da, iz bitince karar) step-06.5'te.

### Neden bir Collector?

Servis doğrudan Tempo'ya da gönderebilirdi. Araya giren Collector arka ucu servislerden ayırıyor: toplu gönderim, bellek
sınırı, yeniden deneme ve arka ucun adresi Collector'da. step-06.5'te APM aracı değişirse servisler değişmez; step-06.2'de
loglar aynı Collector'dan geçer. Yapılandırmanın tek kaynağı `infra/otel/collector.yaml`: compose bağlıyor, Helm
`--set-file` ile, Terraform `file()` ile okuyor.

### Span'ler kendiliğinden mi?

Spring'in gözlemleri: HTTP sunucu (`http get /api/v{version}/...`), HTTP istemci (`RestClient`; HTTP Interface ve Spring
Cloud Gateway'in vekil çağrısı), Spring Security (`security filterchain before`, `authenticate bearertoken`,
`authorize request`, `secured request`) ve Lettuce (her Redis komutu). JDBC Spring'de gözlenmiyor: datasource-micrometer
`DataSource`'u sarıyor. Bir servis çağrısının izi (`TracingIT`, inventory, `/relay` → `/conflict`; testin döktüğü
span'lerden, ebeveyn bağlarıyla):

```text
SERVER   http get /api/v{version}/test-service-calls/relay
  INTERNAL security filterchain before
    INTERNAL authenticate bearertoken
    INTERNAL authorize request
  INTERNAL secured request
    INTERNAL authorize method
    CLIENT   http get uri=/api/v1/test-service-calls/conflict      HTTP Interface; traceparent burada eklenir
      SERVER   http get /api/v{version}/test-service-calls/conflict
        INTERNAL security filterchain before
          INTERNAL authenticate bearertoken
          INTERNAL authorize request
        INTERNAL secured request
          INTERNAL authorize method
          CLIENT   hgetall                                         Redis
          CLIENT   get                                             Redis
          CLIENT   SELECT error_message                            hata kataloğu, PostgreSQL (ADR-0026)
          CLIENT   connection                                      bağlantı havuzu
          CLIENT   evalsha                                         Redis
          CLIENT   eval                                            Redis
        INTERNAL security filterchain after
  INTERNAL security filterchain after
```

Sorgu span'inin adı OpenTelemetry'nin sorgu özeti (`db.query.summary`): işlem ve tablo, değer yok.

İlk denemenin dersi: istemci span'i sunucu span'inin doğrudan çocuğu değil, arada Spring Security'nin "secured request"
span'i var. Test ebeveyni değil, atayı arıyor.

### Yoklamalar iz değil

Kubernetes her kopyanın `/actuator/health/readiness` ve `/liveness` uçlarını birkaç saniyede bir yokluyor, Docker'ın
healthcheck'i de öyle. Her yoklama bir iz olsaydı Tempo'da kullanıcı isteklerinin arasında yüzlerce yoklama izi olurdu.
İlk taslak Collector'da bir `filter` işlemcisiyle `uri` özniteliği `/actuator` ile başlayan span'leri atıyordu. Ama bir
yoklama tek span değil: inventory'de bir readiness yoklaması 7 span (sunucu, dört Spring Security, sağlık denetiminin iki
JDBC bağlantısı; "Kır ve gör"). Filtre yalnızca sunucu span'ini atınca öteki altısı ebeveynsiz kalır, Tempo'da kök span'i
olmayan yarım izler olurdu.

Süzgeç bu yüzden kaynağında: Micrometer'ın `ObservationPredicate`'i bir gözlem açılmadan önce sorulur, `false` dönerse
gözlem hiç başlamaz. Platformun `ActuatorObservationPredicate`'i yolu üç yerden okur:

| Gözlem | Yol nereden |
|---|---|
| sunucu (`http.server.requests`) | gözlemin bağlamı (`ServerRequestObservationContext`): `RequestContextFilter`'dan önce açılır |
| aynı istekteki öteki gözlemler (güvenlik, Redis, JDBC) | iş parçacığının o anki isteği (`RequestContextHolder`) |
| istemci (`http.client.requests`) | çağrılan adres: açılıştaki ısınma kendi readiness ucunu çağırır (ADR-0051) |

Spring Boot'un `management.observations.enable.*` ayarı yetmez: gözlemin adına bakar (`http.server.requests`), yoluna değil.

Yoklamalar gidince aynı test booking'de bir gürültü daha yakaladı: ebeveynsiz bir JDBC `connection` span'i. Quartz
kümeli çalışıyor (ADR-0044); küme kaydı, tetik sorguları ve süre aşımı işinin sorguları hiçbir gözlemin içinde değil, her
biri tek span'lik bir iz oluyordu. İkinci süzgeç (`DetachedQueryObservationPredicate`) ebeveyni olmayan `jdbc.*`
gözlemlerini atar. Bunun güvenli olmasının nedeni Micrometer'ın sırası (`Observation.createNotStarted`):

```java
Context context = contextSupplier.get();
context.setParentFromCurrentObservation(registry);           // önce ebeveyn
if (!registry.observationConfig().isObservationEnabled(name, context)) {   // sonra süzgeç
    return NoopButScopeHandlingObservation.INSTANCE;
}
```

İsteğin içindeki sorgunun ebeveyni vardır, süzülmez. Süzülmüş bir gözlem de ebeveyn sayılmaz (`Observation.isNoop()`):
o an bir gözlem yoksa datasource-micrometer sorgunun ebeveynini bağlantının gözlemi yapıyor, bağlantı süzülünce o gözlem Noop. Bedeli: Quartz
işlerinin sorguları şimdilik izde yok.

### Sorgu metni ve kişisel veri

İlk denemede JDBC span'i `query` adıyla ve `jdbc.query[0]=select 'secret' as value` özniteliğiyle çıktı: sorgu olduğu gibi.
datasource-micrometer'ın OpenTelemetry modülü Spring Boot modülünde `optional`, kendiliğinden gelmiyor. Eklenince span
OpenTelemetry'nin veritabanı kurallarına geçti (`db.system.name=postgresql`, `db.query.text`) ve sorgudaki değer temizlendi.
Uygulamanın sorguları zaten parametreli (`?`); parametre değerleri hiçbir koşulda yazılmıyor
(`jdbc.datasource-proxy.include-parameter-values=false`).

## Java özellikleri

* **Adsız değişken** `_` ([JEP 456](https://openjdk.org/jeps/456), Java 22): kullanılmayan bir değişkenin adı yok.
  `Collectors.toMap(..., (first, _) -> first)` birleştirme fonksiyonunda ikinci değer kullanılmıyor. Testte önce
  `try (Tracer.SpanInScope ignored = ...)` yazılmıştı; derleyici `-Xlint:try` uyarısı verdi (`-Werror`), adsız değişkenle
  uyarı yok.
* **`switch`'te desen eşleme** ([JEP 441](https://openjdk.org/jeps/441), Java 21) ve **`instanceof` deseni**
  ([JEP 394](https://openjdk.org/jeps/394), Java 16): `ActuatorObservationPredicate` gözlemin bağlamını türüne göre ayırır
  (`case ServerRequestObservationContext server ->`, `case ClientRequestObservationContext client ->`, `default`);
  o anki istek `RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes` ile alınır.
  Ziyaretçi ya da `if`-`cast` zinciri yok.
* **Sıralı koleksiyonlar** ([JEP 431](https://openjdk.org/jeps/431), Java 21): `List.getFirst()`.

## Kendin dene

```bash
# Altyapı: Collector ve LGTM da açılır
docker compose -f infra/compose.yaml up -d

# Servis host'ta, dev profili: izler localhost:4318'e
cd inventory-service && ./gradlew bootRun

# Bir istek; hata yanıtındaki traceId ile iz
curl -s localhost:8081/api/v1/events/xyz | jq -r .traceId
curl -s -H 'Accept: application/json' localhost:3200/api/traces/<traceId> | jq '[.. | objects | select(.key? == "service.name") | .value.stringValue] | unique'
open http://localhost:3000        # Grafana: Explore -> Tempo -> traceId

# İz testleri (bellekte)
cd booking-service && ./gradlew integrationTest --tests '*TracingIT'

# Collector'ın yapılandırması
infra/otel/validate.sh
```

## Ölçüm

Bellekte (`TracingIT`, her serviste, yerel makinede):

| Servis | Test | Sonuç |
|---|---|---|
| api-gateway | 5 (`AbstractTracingIT`) | geçti |
| inventory, booking, payment, notification | 8 (`AbstractDataTracingIT`) | geçti |

| Ne | Değer |
|---|---|
| Bir readiness yoklamasının izi (süzgeç kapalıyken) | 7 span: sunucu, 4 Spring Security, 2 JDBC bağlantısı |
| Aynı yoklama, süzgeç açık | 0 span |
| Collector'a ulaşılamazken (`localhost:1`), 7 test boyunca | 7/7 geçti; 1 `ERROR` satırı (`HttpExporter`, OpenTelemetry tekrarları kısar) |
| Log exporter'ı | kurulmadı (koşul raporu: `management.logging.export.otlp.enabled is false`) |

Tempo'da, ödemenin izi (smoke, CI; compose ve kind aynı sonucu verdi):

| Servis | Span |
|---|---|
| api-gateway | 7 |
| booking-service | 26 |
| inventory-service | 23 |
| payment-service | 19 |
| toplam, tek iz | 75 |

```text
Ödemenin izi (http://localhost:3200, 073d5c0bc44155daafdc99ddd73847ee)
  ok  tek iz dört serviste
  ok  PostgreSQL sorguları izde
  ok  Redis komutları izde
  ok  dört sunucu span'i
  span'ler: api-gateway=7 booking-service=26 inventory-service=23 payment-service=19
```

CI (5cb17c0): 18 iş başarılı, 2 iş yalnızca PR'da çalışır. İlk iki koşu düştü: önce Sonar (bir testin doğrulaması
yardımcı metodun içindeydi, `java:S2699`), sonra kind (aşağıda: root olmayan Tempo).

**Yerel ağ notu:** Bu makinede Docker imaj çekimi saniyede 60 KB civarındaydı. Collector (97 MB) ve otel-lgtm
(971 MB) imajları indirilemedi. Collector'ın `validate`'i, compose'daki ve kind'daki Tempo denetimi bu yüzden ilk kez CI'da
çalıştı.

## Kır ve gör

### Exporter bean olunca span'ler iki kez

İlk taslakta testin `InMemorySpanExporter`'ı bir bean'di. Her span iki kez kaydedildi: Spring Boot bütün `SpanExporter`
bean'lerini kendi `BatchSpanProcessor`'ına da veriyor, test de kendi `SimpleSpanProcessor`'ını ekliyordu. Şimdi bean
olan yalnızca işlemci; exporter onun içinde (`TracingTestConfiguration.RecordedSpans`).

### Redis komutu ayrı bir iz

Testte Redis komutu `tracer.nextSpan()` ile açılan bir span'in içinde çalıştı; komutun span'i başka bir `traceId`'yle
geldi. Lettuce'un gözlemi (`LettuceObservationAutoConfiguration`) o anki **gözleme** bağlanır, çıplak bir span'e değil.
Gerçek istekte o gözlem sunucu gözlemi; test de işi bir `Observation`'ın içinde yapıyor (`inSpan`).

### Sorgu metni olduğu gibi

`datasource-micrometer-opentelemetry` yokken:

```text
CLIENT query span=... {jdbc.query[0]=select 'secret' as value, jdbc.datasource.name=inventory, ...}
```

Eklenince `db.system.name=postgresql` ve temizlenmiş `db.query.text` (değer `?`). `aQueryIsASpan` hiçbir özniteliğin `secret`
içermediğini sınar.

### İstemci span'inin ebeveyni

`aServiceCallIsOneTrace` önce "istemci span'inin ebeveyni sunucu span'i" diye yazılmıştı ve düştü: ebeveyn Spring
Security'nin "secured request" span'i. Test şimdi atalara bakıyor.

### Gateway'de `NoClassDefFoundError`

Tek bir `AbstractTracingIT` hem servis çağrısını hem Redis'i sınıyordu. Gateway'de Redis yok; JUnit test sınıfını
tararken alanın türü (`RedisConnectionFactory`) yüklenemedi:

```text
java.lang.NoClassDefFoundError: org/springframework/data/redis/connection/RedisConnectionFactory
```

Çözüm iki sınıf: `AbstractTracingIT` (her servis), `AbstractDataTracingIT` (veritabanı ve Redis olanlar).

### Süzgeç kapalı: yoklama bir iz

```bash
RESERVATION_TRACING_ACTUATOR=true ./gradlew --no-daemon integrationTest --tests '*TracingIT' --rerun
```

```text
TracingIT > probesAreNotTraced() FAILED
SERVER   http get /actuator/health/**   parent=0000000000000000 {uri=/actuator/health/**, status=200}
INTERNAL security filterchain before ...
INTERNAL authorize request ...
INTERNAL secured request ...
CLIENT   connection {jdbc.datasource.name=inventory}     sağlık denetimi
CLIENT   connection {jdbc.datasource.name=inventory}
INTERNAL security filterchain after ...
```

Collector'da yalnızca sunucu span'i atılsaydı geriye ebeveyni olmayan altı span kalırdı.

### İkinci süzgeç kapalı: Quartz'ın sorgusu bir iz

```bash
cd booking-service
RESERVATION_TRACING_DETACHED_QUERIES=true ./gradlew --no-daemon integrationTest --tests '*TracingIT' --rerun
```

```text
TracingIT > aQueryOutsideAnObservationIsNotASpan() FAILED
Expecting no elements of: [... name=connection, kind=CLIENT, parent=0000000000000000 ...]
```

Belirlenimci olsun diye test sorguyu kendisi, gözlemsiz çalıştırır. İlk yakalama rastlantıydı: Quartz'ın sorgusu
`probesAreNotTraced`'in penceresine bir kez denk geldi, süzgeç kapalı ikinci çalıştırmada gelmedi (7/7 geçti).

İlk süzgeç yalnızca `getParentObservation() == null`'a bakıyordu ve yarım kaldı: bağlantı span'i gitti, sorgu span'i
(`SELECT`) kök olarak kaldı. o an bir gözlem yoksa datasource-micrometer sorgunun ebeveynini kendisi veriyor (bağlantının gözlemi); bağlantı
süzülünce o gözlem `null` değil, Noop. Süzgeç şimdi Noop ebeveyni de ebeveyn saymıyor (`Observation.isNoop()`).

### Gönderen B3, alan W3C

```bash
MANAGEMENT_TRACING_PROPAGATION_PRODUCE=B3 MANAGEMENT_TRACING_PROPAGATION_CONSUME=W3C \
  ./gradlew --no-daemon integrationTest --tests '*TracingIT' --rerun
```

Yedi testten üçü düştü (`aServiceCallIsOneTrace`, `probesAreNotTraced`, `anUnsampledCallerIsNotSampled`): istemci
`b3` başlığını yazdı, karşı taraf `traceparent` aradı, bulamadı, yeni bir iz başlattı. `/conflict`'in sunucu span'i başka
bir izde. Dışarıdan W3C ile gelen isteği sınayan `theCallersTraceContinues` geçti. Ders: başlık biçimi bütün
servislerde aynı olmalı. Bu yüzden ayar platformda.

### Collector kapalı

```bash
OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:1 MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_SCHEDULEDELAY=100ms \
  ./gradlew --no-daemon integrationTest --tests '*TracingIT' --rerun
```

```text
tests="7" failures="0"
{"log":{"level":"ERROR","logger":"io.opentelemetry.exporter.otlp.internal.HttpExporter"},
 "message":"Failed to connect to localhost/[0:0:0:0:0:0:0:1]:1", "stack_trace":"java.net.ConnectException: ..."}
```

İstekler etkilenmedi; izler kayboldu, log tek satır. Varsayılan gönderim aralığıyla (5 saniye) hata satırı test bitmeden
yazılmamıştı. Kısa aralıkla yazıldı. Ortam değişkeni Gradle daemon'ına değil test JVM'ine geçsin diye `--no-daemon`.

### LGTM kind'da açılmadı: root olmayan Tempo

İlk CI koşusunda compose smoke'u geçti, kind'da `reservation-infra` release'i zaman aşımına uğradı:

```text
pod/lgtm-...   0/1   CrashLoopBackOff   6
[lgtm] Otelcol is up and running. Startup time: 1 seconds
[lgtm] Error: Tempo exited before the stack became ready.
[lgtm] Re-run with ENABLE_LOGS_TEMPO=true (or ENABLE_LOGS_ALL=true) to see its output.
```

Fark güvenlik bağlamındaydı. compose'da imaj root (imajda `User` yok), kind'da uid 10001 ve 0 grubu; imajın belgesindeki
gibi `/data` yazılabilir (emptyDir). Tempo'nun yapılandırması (`docker/tempo-config.yaml`) WAL'ı ve blokları `/data/tempo`'ya
koyuyor. Ama Tempo 3.1.2'nin kaynağında başka varsayılanlar da var:

```text
modules/livestore/config.go         /var/tempo/live-store/traces, /var/tempo/live-store/shutdown-marker
modules/backendscheduler/config.go  /var/tempo   (local-work-path)
```

Root `/var/tempo`'yu oluşturabiliyor, uid 10001 oluşturamıyor. Düzeltme `/var/tempo` için ayrı bir emptyDir. Bir dahaki
sefere kör kalınmasın diye Tempo'nun logu da açık (`ENABLE_LOGS_TEMPO=true`). Ders: imajın "root olmadan çalışır" notu
bileşenlerin bütün varsayılan yollarını kapsamıyor; root olmayan kurulum gerçekten çalıştırılmadan bilinmez. Hata yerelde görülemedi: imaj
indirilemiyordu, kind ilk kez CI'da kuruldu.

### Yan bulgu: kesinti testi SIGPIPE

Bu adımın ilk push'undan önce ana dalda kind işi `Kesinti testi` adımında 141 ile düşüyordu:
`kubectl get pods ... | head -1`, `pipefail` altında, `head` erken çıkınca `kubectl` SIGPIPE alıyordu (iki kopya
listelendiğinde). Ad artık boru olmadan alınıyor (`-o jsonpath='{.items[0].metadata.name}'`).
