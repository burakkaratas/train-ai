---
status: "accepted"
date: 2026-12-21
decision-makers: [proje ekibi]
---

# Açılış: Project Leyden AOT cache imaj alınırken buildpack'in eğitim koşusuyla, altyapısız `training` profili, Spring AOT yok, ısınma kalır

## Bağlam ve Problem

Servisler Java 25 ve Spring Boot 4.2 ile çalışır (ADR-0003), imaj Paketo buildpack'leriyle alınır (ADR-0049), pod'lar
768Mi'de Generational ZGC koşar (ADR-0066) ve readiness ısınmadan sonra gelir (ADR-0051). Açılış süresi kind'da
kopya başına 12–17 saniyedir (ADR-0064 ölçümü, Serial GC ile); bir rollout'ta her kopya bu süreyi bekler, startupProbe
60 × 5 s'ye göre ayarlıdır. Açılışın çoğu sınıf yükleme, bytecode doğrulama ve bağlama (linking) ile Spring'in bean
tanımlarını okumasıdır; JIT ısınması ayrı bir maliyettir.

Project Leyden'ın JDK 24/25'teki parçaları: **AOT cache** (JEP 483, JDK 24: sınıflar yüklenmiş ve bağlanmış hâlde
arşivlenir, CDS'in devamı), **tek komutla kayıt** (JEP 514, JDK 25: `-XX:AOTCacheOutput=…` ile eğitim koşusu ve cache
tek adımda) ve **metot profilleri** (JEP 515, JDK 25: eğitimdeki profil bilgisi cache'te, JIT daha erken ısınır). Cache
bir **eğitim koşusu** ister: uygulama bir kez açılır, JVM yüklenenleri yazar. Cache yalnızca aynı JDK, aynı sınıf yolu
(jar'lar ve zaman damgaları) ve uyumlu JVM bayraklarıyla yüklenir; uymayan cache sessizce reddedilir, uygulama cache'siz
açılır.

Sorular: eğitim koşusu nerede yapılsın (imaj alınırken buildpack içinde mi, ayrı bir aşamada mı); altyapısız build
konteynerinde uygulama nasıl açılsın; Spring AOT (`BP_SPRING_AOT_ENABLED`, GraalVM için üretilen bean tanımları) de
açılsın mı; eğitim ne kadar sürsün (yalnızca context yenilemesi mi, istek de atılsın mı); ADR-0051'in ısınması kalsın mı;
ZGC ile cache ne kadar işe yarıyor.

## Karar Etkenleri

* Açılış süresi (rollout, ölçeklenme, startupProbe) ve ilk isteklerin gecikmesi.
* Cache'in geçerliliği: eğitim koşusunun ve çalışma zamanının JDK'sı, sınıf yolu ve bayrakları aynı olmalı; imaj
  değiştikçe cache de yenilenmeli.
* Build konteynerinde PostgreSQL, Redis, Keycloak ve Collector yok; uygulama yine açılabilmeli.
* ADR-0066 ile GC ZGC; ZGC'nin AOT cache sınırları.
* Build süresi ve imaj boyutu; CI'da beş imaj.
* Uygulama kodu değişmemeli: eğitim koşusu bir ortam farkı olmalı, iş kodu bunu bilmemeli (ADR-0045).

## Değerlendirilen Seçenekler

* **Eğitim nerede:** (A) buildpack içinde, `BP_JVM_AOTCACHE_ENABLED=true` ile Spring Boot buildpack'i jar'ı açar, eğitim
  koşusunu yapar ve cache'i imajın launch katmanına koyar; (B) CI'da ayrı adım: imaj alınır, konteyner altyapıyla açılır,
  cache kopyalanıp ikinci bir imaj alınır (`BP_JVM_AOTCACHE_PATH`); (C) cache yok, yalnızca JDK'nın varsayılan CDS arşivi.
* **Altyapısız açılış:** (A) `training` profili platformdan: bağlantı açan her şey kapalı, sınıflar yine yüklenir;
  (B) Testcontainers benzeri geçici altyapı build sırasında; (C) `-Dspring.context.exit=onRefresh` ile yetinip bağlantı
  hatalarını yok saymak.
* **Spring AOT:** açık (bean tanımları derleme zamanında üretilir, `spring.aot.enabled=true`) ya da kapalı.
* **Eğitim derinliği:** yalnızca context yenilemesi (buildpack'in yolu) ya da istek de atılan uzun eğitim (JEP 515
  profilleri için).
* **ADR-0051 ısınması:** kalır ve etkisi ölçülür, ya da cache'le gereksizleşti diye kalkar.

## Karar

* **Eğitim buildpack içinde** (`BP_JVM_AOTCACHE_ENABLED=true`, build-logic `reservation.container-image`): cache imajın
  parçasıdır, imaj ve cache her zaman aynı JDK ve aynı sınıf yoluyla üretilir; CI'ın imaj işi dışında adım yok. Buildpack
  jar'ı `-Djarmode=tools extract` ile açar (sınıf yolu `runner.jar` + `lib/`), eğitim koşusunu `-XX:AOTCacheOutput` ile
  yapar, çalışma zamanında `-XX:AOTCache` verir (`BPL_JVM_AOTCACHE`).
* **`training` profili** (ADR-0045'in dördüncü adı; `ReservationProfiles.TRAINING`,
  `TrainingDefaultsEnvironmentPostProcessor`): Flyway kapalı (partition bakımı da onunla: `MonthlyPartitions` Flyway'in
  bağlantısını kullanır, Flyway yokken bean'i aranmaz; ikinci CI imaj işi booking'de düştü); Hikari ilk bağlantıyı denemez
  (`initialization-fail-timeout=-1`); Hibernate sürücüden metadata okumaz, veritabanı türü açıkça PostgreSQL
  (`spring.jpa.database`; lehçe ondan, açık `database-platform` Hibernate 7'de uyarı), `ddl-auto=none`; Quartz bellekte ve
  başlatılmaz, cluster ayarları eğitimde eklenmez (`SchedulingDefaultsEnvironmentPostProcessor` atlar: `RAMJobStore`
  `isClustered` setter'ı bulamayıp açılışı düşürdü, ilk CI imaj işi); ısınma kapalı. Kaynak en yüksek önceliktedir: eğitimde hiçbir ortam
  değişkeni bağlantı açtıramaz. Log biçimi, actuator ve belge profilsiz çalışmadaki gibi kalır; eğitimde yüklenen sınıf
  kümesi çalışma zamanındakine yakın olsun diye.
* **Eğitim bayrakları** `TRAINING_RUN_JAVA_TOOL_OPTIONS` ile: çalışma zamanının JVM bayrakları (`-XX:+UseCompactObjectHeaders`,
  `--enable-native-access=ALL-UNNAMED`, `-XX:ReservedCodeCacheSize=96M`, `--enable-preview`) + **`-XX:+UseZGC`** +
  `-Dspring.profiles.active=training -Dspring.context.exit=onRefresh`. Bu değişken eğitimdeki JVM'in bütün
  `JAVA_TOOL_OPTIONS`'ıdır; imajın `BPE_APPEND_JAVA_TOOL_OPTIONS`'ı eklenmez, bu yüzden aynı liste iki yerde durur
  (build-logic'te tek `runtimeJvmFlags` değişkeni).
* **GC ZGC ile eğitim:** ölçüm G1 ile kaydedilen cache'in ZGC'de hiç yüklenmediğini gösterdi (`Unable to map shared
  spaces`: ZGC compressed oops kullanmaz, cache başlığı `UseCompressedOops` ile uyuşmaz). ZGC ile kaydedilen cache ZGC'de
  yüklenir ama **arşivlenmiş heap nesneleri ve AOT bağlı sınıflar yok** (`Archived java heap is not supported: ZGC`,
  `Using AOT-linked classes: false`, `full module graph: disabled`): kazanç G1'inkinden küçüktür (aşağıda). ADR-0066'nın
  kararı değişmez; Leyden'ın kalan kısmı JDK'nın ZGC'yi desteklemesine bağlıdır.
* **Spring AOT açılmaz:** `META-INF/native-image` ister (GraalVM plugin'i), bean tanımlarını derleme zamanında dondurur
  (profil koşullu bean'ler, `@ConditionalOn…` çalışma zamanında değerlendirilemez), build süresini uzatır; buildpack
  `BP_SPRING_AOT_ENABLED` ile `TRAINING_RUN_JAVA_TOOL_OPTIONS`'ı birlikte reddeder. step-06.11'de (native image) yeniden
  bakılır.
* **Eğitim yalnızca context yenilemesi:** buildpack'in desteklediği tek yol; istek atan uzun eğitim JEP 515 profillerini
  doldurur ama altyapısız ortamda istek atılamaz. Ölçüm "bir istekle eğitim"in kazancını step-06.11'de karşılaştırmaya
  bırakır.
* **ADR-0051 ısınması kalır:** cache sınıf yükleme ve bağlamayı kısaltır, ilk isteğin yolunu (token, filtre zinciri,
  JIT) ısıtmaz; ikisinin birlikte etkisi kind'da ölçülür.
* **Açılışta durum satırı** (`AotCacheStatus`, `ReservationAotAutoConfiguration`): verilen dosya ve kip HotSpot'un
  `AOTCache` ve `AOTMode` bayraklarından; eşlenip eşlenmediği Linux'ta sürecin bellek haritasından (`/proc/self/maps`,
  `.aot`/`.jsa` dosyaları). "Arşiv eşli mi" bayrağı JDK 25'te yok: `UseSharedSpaces` kaldırıldı, ilk sürüm onu okuyordu
  ve CI'da düştü. Cache verilmiş ama haritada yoksa WARN. JVM reddi sessizdir; bu satır olmadan bir bayrak farkı aylarca
  fark edilmezdi.

### Ölçüm (api-gateway jar'ı, Temurin 25.0.5.1 konteyneri, 768m, `-XX:+UseCompactObjectHeaders --enable-preview`)

Yerel build ve smoke yapılmadı (kullanıcı kararı); deney ayrı bir Docker konteynerinde, çıkarılmış jar ve elle
`-XX:AOTCacheOutput` ile. "Açılış" Spring'in `Started … in` satırıdır.

| Koşu | GC | Açılış | Not |
|---|---|---|---|
| cache yok | G1 | 12,2–17,0 s | iki koşu |
| cache (G1 ile kayıt, 87,7 MB, kayıt 235 s) | G1 | 3,4–5,2 s | `full module graph: enabled`, AOT bağlı sınıflar var |
| aynı cache, heap 434 → 281 MB | G1 | 3,8 s | heap farkı kabul; cache başlığında 434M yazar |
| aynı cache, `-XX:-UseCompactObjectHeaders` | G1 | 12,6 s | reddedildi, uygulama cache'siz açıldı |
| G1 cache'i ZGC ile | ZGC | 10,9 s | `Unable to map shared spaces`, `Unable to use AOT cache` |
| cache yok | ZGC | 8,9 s | |
| cache (ZGC ile kayıt, 73,7 MB, kayıt 146 s) | ZGC | 5,2 s | heap arşivi yok, AOT bağlı sınıf yok, full module graph kapalı |

Eğitimde cache'e girmeyen Spring sınıfları (`ClassFileMetadataReader*`, çok sürümlü jar) ve doğrulaması başarısız
sayılıp atlanan sınıflar (`Preload Warning: Verification failed for …Log4J2LoggingSystem`, LDAP ve SAML configurer'ları)
sınıf yolunda olmayan bağımlılıklara dayanır; zararsız.

### Sonuçlar

* İyi, çünkü imajı alan herkes cache'i alır; CI'da ayrı adım, chart'ta ayar yok. Cache imajla doğar, imajla ölür.
* İyi, çünkü eğitim koşusu bir ortam farkıdır: iş kodu ve servislerin `application.yaml`'ı değişmedi.
* İyi, çünkü ZGC ile bile açılış yüzde 40 kısalır (8,9 → 5,2 s, konteynerde); G1 ile yüzde 70.
* Kötü, çünkü imaj alma süresi servis başına 2–4 dakika uzar (eğitim koşusu); imaj 70–90 MB büyür.
* Kötü, çünkü ZGC Leyden'ın heap arşivini ve AOT bağlı sınıflarını almaz; JDK'nın ZGC desteği gelince yeniden ölçülür.
* Kötü, çünkü çalışma zamanı bayrağı değişince (Helm `JAVA_TOOL_OPTIONS`'a yeni bir `-XX`) cache sessizce düşebilir; açılış
  satırı ve `-Xlog:aot` bunun için.
* Nötr: eğitimde Flyway ve JDBC JobStore sınıfları yüklenmez; bunlar çalışma zamanında eskisi gibi, cache dışından yüklenir.

### Doğrulama

* Birim: `TrainingDefaultsEnvironmentPostProcessorTest` (profil bilinir, ayarlar, öncelik, başka profilde hiçbir şey),
  `AotCacheStatusTest`.
* CI imaj işi: eğitim koşusu buildpack logunda (`Executing training run`, `AOTCacheOutput`), imajda
  `/workspace/aot-cache/application.aot`; smoke ve kind açılışı cache'le.
* kind'da açılış süresi, ilk isteklerin p99'u ve çalışma kümesi, cache'li ve cache'siz (`BPL_JVM_AOTCACHE` boş ya da
  `-Xshare:off`): ADR-0064'ün yoluyla, step-06.11'in karşılaştırma tabanı olarak.
* Kır ve gör: `JAVA_TOOL_OPTIONS`'a `-XX:-UseCompactObjectHeaders` ekleyince açılış satırı WARN, `-Xlog:aot` ret nedeni;
  eğitimde JDBC JobStore ayarlarıyla `RAMJobStore` (`No setter for property 'isClustered'`, imaj alınamaz); Flyway
  kapalıyken `Flyway` bean'i isteyen partition bakımı (booking: `required a bean of type 'org.flywaydb.core.Flyway'`).
* CI (599e32c) yeşil: build, beş imaj eğitim koşusuyla, config, kind (AOT cache'li imajlar; smoke geçti), load-tests, sonar.

## Seçeneklerin Artı ve Eksileri

### Eğitim buildpack içinde (seçilen)

* İyi, çünkü aynı JDK, aynı sınıf yolu, tek adım; Spring Boot ve Paketo'nun desteklediği yol.
* Kötü, çünkü build konteynerinde altyapı yok: eğitim yalnızca context yenilemesine kadar.

### Ayrı CI adımı, altyapıyla eğitim

* İyi, çünkü istek atılabilir, JEP 515 profilleri dolar.
* Kötü, çünkü iki imaj, cache'in JDK ve sınıf yolu eşleşmesini CI'ın koruması gerekir; CI süresi iki kat.

### `training` profili (seçilen)

* İyi, çünkü bağlantı açan ayarlar tek yerde, en yüksek öncelikte; sınıflar yine yüklenir.
* Kötü, çünkü dördüncü profil: ADR-0045'in "üç ad" sözü genişledi; `ProfileEnvironmentPostProcessor` tanımak zorunda.

### Bağlantı hatalarını yok saymak

* Kötü, çünkü Flyway, Hibernate'in şema denetimi ve Quartz JDBC store bağlantısızken uygulamayı açtırmaz; eğitim hiç bitmez.

### Spring AOT

* İyi, çünkü bean tanımları hazır gelir, açılış daha da kısalır (Spring'in ölçümü yüzde 15–20).
* Kötü, çünkü koşullu yapılandırma derleme zamanında dondurulur; profil değişince AOT çıktısı geçersiz; GraalVM plugin'i.

## Ek Bilgiler

* JEP 483 (AOT Class Loading & Linking): <https://openjdk.org/jeps/483>; JEP 514 (AOT Command-Line Ergonomics):
  <https://openjdk.org/jeps/514>; JEP 515 (AOT Method Profiling): <https://openjdk.org/jeps/515>.
* Paketo Spring Boot buildpack: `BP_JVM_AOTCACHE_ENABLED`, `BP_JVM_AOTCACHE_PATH`, `BPL_JVM_AOTCACHE`,
  `TRAINING_RUN_JAVA_TOOL_OPTIONS`, `BP_UNPACK_LAYOUT_ONLY`; "eğitimdeki `JAVA_TOOL_OPTIONS` çalışma zamanındakiyle uyumlu
  olmalı": <https://github.com/paketo-buildpacks/spring-boot>.
* Spring Boot, `-Dspring.context.exit=onRefresh` ve AOT cache / CDS: <https://docs.spring.io/spring-boot/reference/packaging/efficient.html>.
* HotSpot: `-Xlog:aot`, `-XX:AOTMode=on` (uymayan cache'te hata ver); `UseSharedSpaces` JDK 25'te yok (JDK-8350209),
  eşleme `/proc/self/maps`'ten.
* İlgili: ADR-0045 (profiller), ADR-0049 (imaj), ADR-0051 (ısınma), ADR-0064 (açılış ölçümü), ADR-0065 (`--enable-preview`
  her JVM'e), ADR-0066 (ZGC); step-06.11 native image ve CRaC karşılaştırması; issue #58.
* Yeniden değerlendirme: JDK'nın ZGC için arşivlenmiş heap desteği, Leyden'ın sonraki JEP'leri (AOT kod önbelleği), Spring
  Boot'un eğitim koşusunda istek atma desteği.

**Güncelleme (step-14.4):** `training` profili ClickHouse göçlerini de kapatır
(`reservation.clickhouse.migrations.enabled=false`, ADR-0080): reporting-service'in ilk CI imaj işinde göç
çalıştırıcısı build konteynerinde ClickHouse'a bağlanamayıp açılışı durdurdu.
