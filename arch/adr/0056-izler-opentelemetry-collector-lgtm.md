---
status: "superseded by ADR-0061"
date: 2026-12-19
decision-makers: [proje ekibi]
---

# İzler Spring Boot'un OpenTelemetry starter'ıyla üretilir, OTLP ile tek bir Collector'a, oradan Grafana LGTM'e gider; örnekleme ebeveyne göre, oran ortam başına

## Bağlam ve Problem

step-01.17'den beri (ADR-0016) her isteğin bir `traceId`'si var. Micrometer Tracing'in OpenTelemetry köprüsü onu üretiyor,
W3C `traceparent` başlığıyla servisler arasında taşıyor, loglara (ADR-0018) ve hata yanıtına yazıyor. Ama izin kendisi hiçbir
yere gitmiyordu: exporter yoktu. "Ödeme neden 2 saniye sürdü?" sorusunun cevabı dört servisin loglarına dağılmıştı. Hangi
çağrının hangisini beklediği, sürenin veritabanında mı, Redis'te mi, ağda mı geçtiği görünmüyordu.

Sorular:

1. **İzi ne üretsin?** Spring Boot'un kendi yolu (Micrometer Observation ve OpenTelemetry SDK'sı), OpenTelemetry'nin Java
   ajanı ya da OpenTelemetry'nin Spring Boot starter'ı.
2. **Nereye gitsin?** Servisten doğrudan arka uca mı, araya bir Collector girsin mi?
3. **Arka uç ne olsun?** Yol haritası Grafana LGTM'i seçmişti (Tempo); step-06.5 ücretsiz APM'i ayrıca karşılaştıracak.
4. **Ne kadarı örneklensin?** Spring Boot'un varsayılanı yüzde 10. Öğretici ortamında her istek görünmeli; üretimde değil.
5. **Hangi span'ler?** HTTP sunucu ve istemci span'leri var. Veritabanı ve Redis?
6. **Nasıl doğrulanır?** Testte, compose'da ve Kubernetes'te.

## Karar Etkenleri

* **Tek iz:** gateway → booking → payment → inventory çağrısı tek `traceId` altında, ebeveyn-çocuk bağlarıyla.
* **Var olanı bozma:** ADR-0016'nın `traceId`'si (hata yanıtı) ve ADR-0018'in `trace.id`'si (log) aynı iz olarak kalır.
* **Platformdan gelir:** servis kodu ve servis build'i değişmez; ayar platform-starter'da, bağımlılık build-logic'te.
* **Arka uçtan bağımsız:** servisler yalnızca OTLP bilir; arka uç değişince (step-06.5) servisler değişmez.
* **Sonraki adımlarla uyum:** step-06.2'de loglar aynı Collector'dan geçer; step-06.9 (Leyden AOT cache) ve step-06.10
  (native image) bir bytecode ajanıyla zorlaşır.
* **Kişisel veri:** sorgu parametreleri, token'lar span'e yazılmaz.
* **Ölçülür:** testte bellekte, smoke'ta Tempo'nun API'sinden.

## Değerlendirilen Seçenekler

İzi üreten:

* **Spring Boot'un starter'ı** (`spring-boot-starter-opentelemetry`; Micrometer Observation, OpenTelemetry SDK'sı, OTLP)
* **OpenTelemetry Java ajanı** 2.34.0 (`-javaagent`, bytecode enstrümantasyonu)
* **OpenTelemetry'nin Spring Boot starter'ı** (`io.opentelemetry.instrumentation:opentelemetry-spring-boot-starter`)

Yol:

* **Servis → Collector → arka uç**
* **Servis → arka uç** (LGTM imajının içindeki Collector'a doğrudan)

Örnekleme:

* **Ebeveyne göre oran** (`parent-based-trace-id-ratio`), oran ortam başına
* **Collector'da kuyruk örneklemesi** (`tail_sampling`; servisler her şeyi gönderir)

## Karar

Seçilen: **Spring Boot'un starter'ı**, **Collector'lı yol**, **ebeveyne göre oran**. Gerekçe: proje zaten Micrometer
Tracing'in OpenTelemetry köprüsünü kullanıyor; starter ona yalnızca SDK'yı ve exporter'ı ekliyor. Kod değişmiyor,
`traceId`'ler aynı kalıyor, ajan yok. Collector arka ucu servislerden ayırıyor ve step-06.2'de logları da taşıyacak.

### 1. Bağımlılık ve ayarlar platformda

| Ne | Nerede | Değer |
|---|---|---|
| `spring-boot-starter-opentelemetry` | platform-starter (`api`) | eski iki bağımlılığın (köprü ve Boot modülü) yerine |
| Adres | ortamdan: `OTEL_EXPORTER_OTLP_ENDPOINT` | compose ve Helm `http://otel-collector:4318`; `dev`'de varsayılan `http://localhost:4318` |
| Örnekleme | `TracingDefaultsEnvironmentPostProcessor` | `dev`, `test`: 1.0; profilsiz, `prod`: 0.1; Helm values ezebilir |
| Kaynak öznitelikleri | aynı | `service.name` (Boot), `service.namespace=reservation`, `deployment.environment.name` (profil) |
| Metrik ve log dışa aktarımı | aynı | kapalı: step-06.4 ve step-06.2'nin kararı |
| JDBC span'leri | build-logic `reservation.persistence` | `datasource-micrometer-spring-boot` ve `-opentelemetry` 2.3.1 |
| Redis span'leri | Spring Boot | `LettuceObservationAutoConfiguration`, ek bağımlılık yok |
| Actuator istekleri | `ReservationTracingAutoConfiguration` | gözlenmez (`ActuatorObservationPredicate`); `reservation.tracing.actuator=true` açar |
| Ebeveynsiz sorgular | aynı | gözlenmez (`DetachedQueryObservationPredicate`); `reservation.tracing.detached-queries=true` açar |

Spring Boot 4.2 OpenTelemetry'nin kendi ortam değişkenlerini okuyor (`OpenTelemetryEnvironmentVariableEnvironmentPostProcessor`):
`OTEL_EXPORTER_OTLP_ENDPOINT`'e `/v1/traces` ekleyip izin adresini kuruyor. Kaynağı okununca bir tuzak çıktı: **aynı değişken
metrik (`/v1/metrics`) ve log (`/v1/logs`) adreslerini de dolduruyor** ve starter ikisinin exporter'ını da getiriyor.
Platform ikisini açıkça kapatıyor (`management.otlp.metrics.export.enabled=false`,
`management.logging.export.otlp.enabled=false`). Adres verilmezse Spring Boot exporter'ı hiç kurmuyor
(`OtlpTracingConfigurations`, `@ConditionalOnProperty`): testlerde ve adresi olmayan bir ortamda izler üretilir, dışarı
gitmez.

### 2. Örnekleme ebeveyne göre

Kararı zincirin ilk servisi verir; ötekiler `traceparent`'ın son baytını (`-01` örneklenmiş, `-00` değil) izler. Bir iz ya
bütün servislerde vardır ya hiçbirinde. Örneklenmeyen istekte de `traceId` üretilir: log ve hata yanıtı onu taşır, Tempo'da
karşılığı yoktur. Üretimde yüzde 10, öğretici ortamında (`dev`, `test`) her istek. Kuyruk örneklemesi (hataları ve yavaşları
her zaman tutmak) step-06.5'te APM ile birlikte ele alınır: Collector'ın belleği ve iki aşamalı kurulum gerektirir.

### 3. Collector ve LGTM

Servisler OTLP/HTTP ile tek bir OpenTelemetry Collector'a (contrib 0.167.0) gönderir. Collector'ın boru hattı:
`memory_limiter` (konteyner belleğinin yüzdesi), `batch`, `otlphttp` ile Grafana LGTM'e (0.44.0, Tempo). Yapılandırma tek
dosyada (`infra/otel/collector.yaml`): compose onu bağlar, Helm `--set-file` ile okur (Terraform `file()`), CI
`validate` ile denetler (`infra/otel/validate.sh`). LGTM yalnızca dev ve test için; üretimde arka uç ayrı kurulur (step-06.5).

* **Yoklamalar iz değil:** Kubernetes'in ve Docker'ın `/actuator/health` yoklamaları her birkaç saniyede bir iz
  üretirdi. İlk taslakta Collector'da bir `filter` sunucu span'ini atıyordu; ama aynı istekte Spring Security'nin,
  Redis'in ve JDBC'nin (sağlık denetimleri) span'leri de açılıyor, ebeveynsiz kalıp yarım iz oluyorlardı. Süzgeç bu yüzden
  serviste, gözlem açılmadan önce: platformun `ObservationPredicate`'i (`ActuatorObservationPredicate`) actuator
  isteğinin bütün ağacını gözlemden çıkarır. Spring Boot'un `management.observations.enable.*` ayarı gözlemin adına
  bakar, yoluna değil. Bir yoklamanın izi gerekirse `reservation.tracing.actuator=true`.
* **Bir işin içinde olmayan sorgu iz değil:** booking'de `probesAreNotTraced` ebeveynsiz bir JDBC `connection` span'i
  yakaladı. Quartz kümeli çalışıyor (ADR-0044): küme kaydı, tetik sorguları ve işlerin sorguları bir gözlemin içinde
  değil, her biri tek span'lik ayrı bir iz olurdu. `DetachedQueryObservationPredicate` ebeveyni olmayan `jdbc.*`
  gözlemlerini süzer; Micrometer ebeveyni süzgeçten önce bağlama yazdığı için istek içindeki sorgular yine span. Bedeli:
  Quartz işlerinin sorguları şimdilik izde yok; iş kendi gözlemini açarsa görünür (ayrı bir karar). Açmak:
  `reservation.tracing.detached-queries=true`.
* **Grafana'da giriş yok:** otel-lgtm imajı anonim girişi Admin rolüyle açar. compose'da portlar yalnızca
  `127.0.0.1`'e açılır, kind'da Service `ClusterIP` (`port-forward`). Keycloak ile giriş step-06.2'de.
* **Salt okunur kök yok (LGTM):** imajın `/data` dışında nereye yazdığı belgelenmemiş; Trivy'nin KSV-0014 bulgusu süreli bir
  istisna (`infra/trivy/trivyignore.yaml`, 2027-03-31). Collector salt okunur kökle çalışır.
* **LGTM root olmadan:** imaj uid 10001 ve 0 grubuyla, veri `/data`'da (emptyDir) açılır. Tempo 3.1.2'nin live-store'u
  ve backend-scheduler'ı varsayılan olarak `/var/tempo`'ya yazar, imajın Tempo yapılandırması bu yolları taşımaz: ilk kind
  kurulumunda Tempo açılışta çıktı, pod `CrashLoopBackOff`'a düştü (compose'da root olduğu için görünmedi). `/var/tempo`
  ayrı bir emptyDir; Tempo'nun logu açık (`ENABLE_LOGS_TEMPO`).

### 4. Span'ler

| Span | Kaynak | Öznitelikler |
|---|---|---|
| HTTP sunucu | Spring MVC'nin gözlemi | `uri` (şablon), `method`, `status`, `outcome` |
| HTTP istemci | `RestClient` (HTTP Interface, Spring Cloud Gateway'in vekil çağrısı) | `client.name`, `uri` |
| Güvenlik | Spring Security'nin gözlemi | `security filterchain`, `authenticate bearertoken`, `authorize` |
| JDBC | datasource-micrometer | `db.system.name=postgresql`, `db.query.text` (temizlenmiş), bağlantı span'i |
| Redis | Lettuce'un gözlemi | komut adı (`get`, `hgetall`, `evalsha`), `db.system=redis` |

**Sorgu metni temizlenir, parametre değerleri yazılmaz.** İlk denemede `datasource-micrometer-opentelemetry` yoktu (Spring
Boot modülünde `optional`): span kütüphanenin kendi adlarıyla çıktı ve `select 'secret'` sorgusu span'e olduğu gibi yazıldı.
Modül eklenince sorgu OpenTelemetry'nin kuralıyla temizlendi (`'secret'` → `?`). `ResultSet`'in her satırı ayrı bir olay
değil (`jdbc.includes=connection,query`).

### 5. Doğrulama üç katta

| Kat | Ne | Nasıl |
|---|---|---|
| Test (her servis) | `AbstractTracingIT`; veritabanı olanlarda `AbstractDataTracingIT` | span'ler bellekte (`InMemorySpanExporter`); servis kendini HTTP Interface ile çağırır |
| compose | smoke | ödeme bilinen bir `traceparent`'la gider; iz Tempo'nun API'sinden okunur |
| kind | smoke | aynı betik, Tempo'ya `port-forward` |

`AbstractTracingIT`'in sınadıkları: kullanıcı isteği, servis çağrısı ve karşı tarafın sunucu span'i tek iz; karşı tarafın
ebeveyni istemci span'i; hata yanıtındaki `traceId` iz; çağıranın izi sürer; örneklenmemiş çağıranın izi örneklenmez (oran
1.0 olsa da); kaynak öznitelikleri; sağlık yoklaması iz üretmez, kök span'lerin hepsi kullanıcı isteğinin.
`AbstractDataTracingIT` buna sorgu span'ini (değer yok) ve Redis komut span'ini ekler.
İkiye bölünmesinin nedeni gateway: veritabanı ve Redis'i yok, `RedisConnectionFactory` türü sınıf yolunda olmadığından tek
sınıflı fixture JUnit'in test keşfinde `NoClassDefFoundError` verdi.

### Sonuçlar

* İyi, çünkü servis kodu değişmedi; bağımlılık bir satır, ayarlar platformda. Beş servis aynı anda izlenir.
* İyi, çünkü ADR-0016'nın ve ADR-0018'in `traceId`'si artık Tempo'da bir izin kimliği: hata yanıtındaki değerle iz bulunur.
* İyi, çünkü arka uç Collector'ın arkasında: step-06.5'te başka bir APM'e geçmek bir exporter satırı.
* İyi, çünkü sorgu metni ve parametreler span'e kişisel veri taşımaz.
* Kötü, çünkü her istekte Spring Security'nin altı yedi span'i var; iz kalabalık. Şimdilik bırakıldı (JWT doğrulamasının
  süresi görünür); gürültü step-06.5'te APM'in gözüyle yeniden değerlendirilir.
* Kötü, çünkü ajanın kapsadığı bazı kütüphaneler (ör. Quartz'ın iş çalıştırması) kendiliğinden span üretmez; işlerin
  sorguları da ebeveynsiz olduğu için süzülür. İşler şimdilik izde görünmez.
* Kötü, çünkü OTLP exporter'ı servisin belleğinde bir kuyruk tutar; Collector kapalıyken izler bir süre bekler, sonra düşer.

### Doğrulama

* `TracingIT` beş serviste geçti: gateway 5 test, veritabanlı dört servis 8 test. `TracingDefaultsEnvironmentPostProcessorTest`,
  `ActuatorObservationPredicateTest` ve `DetachedQueryObservationPredicateTest` geçti.
* Süzgeç kapalıyken (`reservation.tracing.actuator=true`) bir readiness yoklaması 7 span'lik bir iz üretti (sunucu, dört
  Spring Security, iki JDBC bağlantısı); `probesAreNotTraced` düştü. Açıkken 0 span.
* İkinci süzgeç kapalıyken (`reservation.tracing.detached-queries=true`) gözlemsiz sorgu iki kök `connection` span'i
  üretti, `aQueryOutsideAnObservationIsNotASpan` düştü. Süzgecin ilk hâli yalnızca `null` ebeveyne bakıyordu: sorgu span'i
  kök kaldı, çünkü datasource-micrometer, o an bir gözlem yoksa, sorgunun ebeveynini bağlantının (süzülmüş, Noop) gözlemi yapıyor.
* Gönderen B3, alan W3C: üç test düştü, karşı tarafın sunucu span'i ayrı bir izde.
* Collector'a ulaşılamazken (`localhost:1`): yedi test geçti, tek `ERROR` satırı (`HttpExporter`).
* Koşul raporu: OTLP iz exporter'ı kuruldu; log exporter'ı kurulmadı (`management.logging.export.otlp.enabled is false`).
* `datasource-micrometer-opentelemetry` olmadan sorgu metni olduğu gibi span'e yazıldı (`jdbc.query[0]=select 'secret' ...`).
* Collector'ın `validate`'i ve compose ile kind'daki Tempo denetimi CI'da (yerel ağ imajları indiremedi).
* CI (5cb17c0) yeşil: kalite kapısı, build, imaj, Collector `validate`'i, Trivy. Ödemenin izi Tempo'da tek iz, dört servis,
  PostgreSQL ve Redis span'leri; compose'da ve kind'da aynı: 75 span (gateway 7, booking 26, inventory 23, payment 19).
  İlk kind kurulumunda LGTM açılmadı (root olmayan Tempo, `/var/tempo`); düzeltmeden sonra geçti.

## Seçeneklerin Artıları ve Eksileri

### Spring Boot'un starter'ı (seçilen)

[Spring Boot: Tracing](https://docs.spring.io/spring-boot/4.2/reference/actuator/tracing.html),
[Observability](https://docs.spring.io/spring-boot/4.2/reference/actuator/observability.html),
[OpenTelemetry with Spring Boot (Spring blog)](https://spring.io/blog/2025/11/18/opentelemetry-with-spring-boot/)

* İyi, çünkü projenin kullandığı köprünün devamı: Micrometer Observation zaten HTTP, güvenlik ve Lettuce gözlemlerini üretiyor.
* İyi, çünkü ajan yok: açılış ve imaj değişmez, Leyden ve native image ile uyumlu.
* İyi, çünkü aynı gözlem hem iz hem metrik (step-06.4).
* Kötü, çünkü JDBC için ayrı bir kütüphane gerekir (datasource-micrometer); kapsama ajanınkinden dar.

### OpenTelemetry Java ajanı

[Java agent](https://opentelemetry.io/docs/zero-code/java/agent/),
[Desteklenen kütüphaneler](https://opentelemetry.io/docs/zero-code/java/agent/supported-libraries/),
[Sürümler](https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases) (2.34.0, 2026-11-18)

* İyi, çünkü kodsuz ve en geniş kapsam: JDBC, Lettuce, HikariCP, Quartz kendiliğinden.
* Kötü, çünkü imaja ve komut satırına bir ajan girer (`JAVA_TOOL_OPTIONS`); bytecode her açılışta değiştirilir.
* Kötü, çünkü Micrometer Tracing'le birlikte iki ayrı enstrümantasyon olur: ya köprü kaldırılır (ADR-0016'nın kodu
  değişir) ya span'ler çift üretilir.
* Kötü, çünkü native image ile çalışmaz; Leyden'in AOT cache'iyle ilişkisi ayrıca ölçülmeli (step-06.9).

### OpenTelemetry'nin Spring Boot starter'ı

[Spring Boot starter](https://opentelemetry.io/docs/zero-code/java/spring-boot-starter/)

* İyi, çünkü ajansız ve OpenTelemetry'nin kendi enstrümantasyonu (JDBC dahil).
* Kötü, çünkü Micrometer Tracing'in yerini alır; Spring'in gözlemleriyle ikinci bir yol olur.
* Kötü, çünkü bağımlılıklarının bir kısmı hâlâ `alpha` sürüm ekiyle; Spring ekibi ajanı kullanamayanlara öneriyor.

### Servis → Collector → arka uç (seçilen)

[OpenTelemetry Collector](https://opentelemetry.io/docs/collector/),
[Collector sürümleri](https://github.com/open-telemetry/opentelemetry-collector-releases/releases) (0.167.0, 2026-12-11)

* İyi, çünkü arka uç ve yapılandırması (toplu gönderim, bellek sınırı, yeniden deneme) servislerden ayrı.
* İyi, çünkü step-06.2'de logları da aynı Collector taşır; Kubernetes'e aynen geçer.
* Kötü, çünkü bir bileşen daha: sürümü, yapılandırması, kaynakları.

### Servis → arka uç

[grafana/otel-lgtm](https://github.com/grafana/docker-otel-lgtm) (0.44.0, 2026-12-18)

* İyi, çünkü en basit kurulum: LGTM imajının içinde zaten bir Collector var.
* Kötü, çünkü o Collector'ın yapılandırması bizde değil; log taşıma adımında ayrı bir Collector yine gerekir.

### Ebeveyne göre oran (seçilen)

[Sampling](https://opentelemetry.io/docs/concepts/sampling/), [W3C Trace Context](https://www.w3.org/TR/trace-context/)

* İyi, çünkü yarım iz olmaz: karar bir kez, ilk serviste.
* İyi, çünkü servis tarafında ucuz; Collector'a giden veri oranla azalır.
* Kötü, çünkü hatalı ve yavaş isteklerin çoğu da örneklenmez.

### Collector'da kuyruk örneklemesi

[tail_sampling processor](https://github.com/open-telemetry/opentelemetry-collector-contrib/tree/main/processor/tailsamplingprocessor)

* İyi, çünkü hataları ve yavaş izleri her zaman tutar.
* Kötü, çünkü bütün span'ler ağdan geçer ve iz tamamlanana kadar Collector'ın belleğinde bekler; birden çok Collector
  kopyasında izin aynı kopyaya gitmesi gerekir (yük dengeleyici exporter). step-06.5'te.

## Ek Bilgiler

* **Güncelleme (2026-12-20, [ADR-0061](0061-opentelemetry-sdk-micrometer-kaldirma.md)):** izi üreten katman değişti. Micrometer
  projeden çıktı; izler OpenTelemetry SDK'sı ve kütüphane enstrümantasyonuyla (Spring MVC, RestClient, JDBC, Lettuce,
  Quartz) platformda elle bağlanır. Bu ADR'nin 1. ve 4. bölümleri (starter, datasource-micrometer, Lettuce gözlemi,
  güvenlik span'leri, iki `ObservationPredicate` ve `reservation.tracing.*` anahtarları) geçerliliğini yitirdi; 2, 3 ve 5
  (ebeveyne göre örnekleme, Collector ve LGTM, üç katlı doğrulama) sürer. Yoklama ve ebeveynsiz sorgu süzgeci artık
  `ReservationSampler`'da; Quartz işleri izde.
* İlgili: ADR-0016 (traceId, hata yanıtı), ADR-0018 (log), ADR-0041 (HTTP Interface), ADR-0045 (profiller),
  ADR-0049 (imaj ve smoke), ADR-0050 (Helm ve kind), ADR-0054 (Terraform).
* Sonraki: step-06.2 (loglar Collector'dan Loki'ye), step-06.4 (metrikler), step-06.5 (APM, kuyruk örneklemesi).
* Kaynak kod: `OpenTelemetryEnvironmentVariableEnvironmentPostProcessor`, `OtlpTracingConfigurations`
  (spring-boot 4.2.0), [datasource-micrometer](https://github.com/jdbc-observations/datasource-micrometer) (2.3.1, 2026-11-18).
