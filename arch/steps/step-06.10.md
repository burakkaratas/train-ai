# step-06.10: Açılış: Project Leyden AOT cache, imaj alınırken eğitim koşusuyla

**Konu:** Servislerin açılış süresi. JDK 25'in Project Leyden parçaları (AOT cache: JEP 483, tek komutla kayıt: JEP 514,
metot profilleri: JEP 515) imaj alınırken bir eğitim koşusuyla doldurulur; uygulama altyapısız bir `training` profiliyle
bir kez açılır, context yenilenince çıkar, yüklenen ve bağlanan sınıflar cache'e yazılır. **ADR:**
[ADR-0067](../adr/0067-leyden-aot-cache-imajda-egitim.md). **Issue:** #58. **Önceki:** [step-06.9](step-06.9.md) (ZGC:
eğitim koşusu da bu GC ile). **Sonraki:** step-06.11 (native image ve CRaC; bu adımın cache'iyle karşılaştırma),
step-06.12 (kesintisiz dağıtım, #59).

## Bu adımda ne yaptık?

Önce tarama: imajda ne CDS arşivi ne AOT cache vardı; Spring Boot buildpack'i jar'ı olduğu gibi çalıştırıyordu
(`BP_JVM_AOTCACHE_ENABLED` varsayılan false). Açılış kind'da 12–17 s (ADR-0064, Serial ile). Buildpack belgesi doğrulandı:
eğitim koşusu `-XX:AOTCacheOutput` ile, cache launch katmanında, çalışma zamanında `-XX:AOTCache`; eğitimdeki
`JAVA_TOOL_OPTIONS` çalışma zamanındakiyle uyumlu olmalı.

Kararlar (önerilenlerle; ADR-0067):

* **Eğitim buildpack içinde:** build-logic `reservation.container-image` imaja `BP_JVM_AOTCACHE_ENABLED=true` ve
  `TRAINING_RUN_JAVA_TOOL_OPTIONS` verir. İkincisi eğitimdeki JVM'in bütün `JAVA_TOOL_OPTIONS`'ıdır: çalışma zamanının
  bayrakları (`runtimeJvmFlags`: Compact Object Headers, yerel erişim, kod önbelleği; `--enable-preview`) + `-XX:+UseZGC`
  + `-Dspring.profiles.active=training -Dspring.context.exit=onRefresh`.
* **`training` profili platformdan** (`ReservationProfiles.TRAINING`, `TrainingDefaultsEnvironmentPostProcessor`): Flyway
  kapalı; Hikari ilk bağlantıyı denemez; Hibernate sürücüden metadata okumaz (veritabanı türü açık PostgreSQL,
  `ddl-auto=none`; Spring Boot `spring.jpa.database` verilmezse türü anlamak için bağlanırdı); Quartz bellekte ve
  başlatılmaz (JDBC JobStore işleri kaydederken tabloya yazar; cluster ayarları eğitimde eklenmez); ısınma kapalı. Kaynak en yüksek öncelikte: eğitimde
  hiçbir ortam değişkeni bağlantı açtıramaz. Log, actuator ve belge profilsiz çalışmadaki gibi; yüklenen sınıf kümesi
  çalışma zamanınkine yakın kalsın diye. Servislerin kodu ve `application.yaml`'ı değişmedi.
* **ZGC ile eğitim:** G1 ile kaydedilen cache ZGC'de yüklenmez (`Unable to map shared spaces`: ZGC'de compressed oops yok);
  ZGC ile kaydedilen yüklenir ama heap arşivi ve AOT bağlı sınıflar olmadan. Kazanç daha küçük, karar ZGC (ADR-0066) kalır.
* **Spring AOT yok, eğitim yalnızca context yenilemesi, ADR-0051 ısınması kalır.** Gerekçeler ADR'de.
* **Açılışta durum satırı** (`AotCacheStatus`): dosya ve kip HotSpot'un `AOTCache`, `AOTMode` bayraklarından; eşleme
  Linux'ta `/proc/self/maps`'ten (`.aot`/`.jsa`). Cache verilmiş ama haritada yoksa WARN. JVM uymayan cache'i sessizce
  reddeder; bu satır olmadan fark edilmezdi.

| Dosya | Değişiklik |
|---|---|
| `platform-starter/.../profile/ReservationProfiles.java` | `TRAINING`, `KNOWN`'a eklendi, `isTraining` |
| `platform-starter/.../aot/TrainingDefaultsEnvironmentPostProcessor.java` (yeni) | eğitim koşusunun ayarları, en yüksek öncelikle; `spring.factories` kaydı |
| `platform-starter/.../aot/AotCacheStatus.java`, `ReservationAotAutoConfiguration.java` (yeni) | açılışta cache durumu; `AutoConfiguration.imports` kaydı |
| `platform-starter/src/test/.../aot/*Test.java` (yeni) | profil bilinir; ayarlar; servis ve ortam ezilir; başka profilde hiçbir şey; durum okunur |
| `infra/build-logic/.../reservation.container-image.gradle.kts` | `runtimeJvmFlags`, `BP_JVM_AOTCACHE_ENABLED`, `TRAINING_RUN_JAVA_TOOL_OPTIONS` |
| ADR-0067 (yeni); ADR-0045, 0049, 0051 güncelleme notu; `arch/adr/0000`; roadmap; `arch/testing.md`; `infra/k8s/README.md` | dokümanlar ve el kitabına cache denetimi |

## Öğrenilecekler

### Cache bir sözleşmedir: JDK, sınıf yolu, bayraklar

AOT cache sınıfları yüklenmiş, doğrulanmış ve bağlanmış hâlde saklar; bu hâl JDK sürümüne, sınıf yolundaki jar'lara (ad,
boyut, zaman damgası) ve nesne yerleşimini belirleyen JVM bayraklarına bağlıdır. Herhangi biri değişirse JVM cache'i
reddeder ve **sessizce** cache'siz açılır. Ölçümde `-XX:-UseCompactObjectHeaders` tek başına açılışı 3,4 s'den 12,6 s'ye
çıkardı. `-XX:AOTMode=on` reddi hataya çevirir (CI'da doğrulama için); platformun açılış satırı üretimde WARN verir.

### GC seçimi cache'in biçimini belirler

Cache başlığı `UseCompressedOops`, `UseCompressedClassPointers` ve `UseCompactObjectHeaders` değerlerini taşır. ZGC
compressed oops kullanmaz; G1 ile kaydedilen cache ZGC'de eşlenemez. ZGC kendi cache'ini okur ama JDK 25'te ZGC için
arşivlenmiş heap nesnesi yoktur: AOT bağlı sınıflar, tam modül grafiği ve arşivlenmiş `String`/`Integer` önbellekleri
düşer, kazanç yüzde 70'ten yüzde 40'a iner. "GC seç, sonra cache al" sırası bundan.

### Eğitim koşusu bir ortamdır, kod değil

Buildpack'in eğitim koşusu altyapısız bir konteynerde çalışır. Çözüm uygulamaya "eğitimdeyim" dalları koymak değil,
Spring'in kendi düğmelerini en yüksek öncelikle çevirmektir: Flyway `enabled`, Hikari `initialization-fail-timeout`,
Hibernate `allow_jdbc_metadata_access` ve açık lehçe, Quartz `job-store-type=memory`. Her düğme bir bağlantı açan noktayı
kapatır; sınıflar yine yüklenir ki cache çalışma zamanına benzesin. `spring.jpa.database` düğmesi sürpriz olandır: Spring
Boot veritabanının türünü anlamak için bağlantı açar.

### Spring Boot'un `spring.context.exit=onRefresh`'i

Context yenilenince (bean'ler kuruldu, Tomcat açıldı, `ApplicationRunner`'lar daha çalışmadı) JVM çıkar. Eğitim bu kadar
sürer; ısınma ve zamanlanmış işler buraya hiç gelmez. JEP 515'in metot profilleri bu koşuda neredeyse boştur; istek atan
eğitim buildpack'in dışında ayrı bir aşama ister (step-06.11'de karşılaştırılır).

### Java özellikleri

* JEP 483 AOT Class Loading & Linking (JDK 24), JEP 514 AOT Command-Line Ergonomics (`-XX:AOTCacheOutput`, JDK 25), JEP 515
  AOT Method Profiling (JDK 25); `-XX:AOTCache`, `-XX:AOTMode=on|auto|off`, `-Xlog:aot`.
* CDS'in mirası: `-Xshare:off`, JDK'nın varsayılan arşivi (`classes.jsa`); `UseSharedSpaces` bayrağı JDK 25'te yok,
  eşleme sürecin bellek haritasından okunur.
* `com.sun.management.HotSpotDiagnosticMXBean#getVMOption`: JVM bayraklarını çalışma zamanında okumak; olmayan bayrak
  `IllegalArgumentException`.
* `/proc/self/maps`: sürecin eşlediği dosyalar (CDS/AOT arşivleri dahil).
* Spring Boot: `-Djarmode=tools extract` (buildpack'in açtığı düzen: `runner.jar` + `lib/`), `spring.context.exit`.

## Kendin dene

```bash
# 1. CI'ın aldığı imajda cache ve eğitim koşusunun izi (yerelde imaj almak: ./gradlew :api-gateway:bootBuildImage, eğitim 2–4 dk)
docker run --rm --entrypoint /layers/paketo-buildpacks_bellsoft-liberica/jre/bin/java reservation/api-gateway:latest -XX:AOTCache=/workspace/aot-cache/application.aot -XX:AOTMode=on -Xlog:aot -version | head -5

# 2. Çalışan pod'da durum satırı ve açılış süresi
kubectl logs -n reservation deploy/api-gateway | grep -E "AOT cache|Started .* in"

# 3. Ret nedeni: -Xlog:aot ile rollout; bir bayrağı değiştir ve WARN'ı gör
kubectl set env -n reservation deployment/api-gateway JAVA_TOOL_OPTIONS="-XX:+UseZGC -Xlog:aot -XX:-UseCompactObjectHeaders"
kubectl logs -n reservation deploy/api-gateway | grep -E "aot\]|AOT cache"
kubectl set env -n reservation deployment/api-gateway JAVA_TOOL_OPTIONS-     # chart'ın değeri için Helm/Terraform apply

# 4. Cache'siz açılışla karşılaştırma
kubectl set env -n reservation deployment/api-gateway BPL_JVM_AOTCACHE=
kubectl logs -n reservation deploy/api-gateway | grep -E "Started .* in"

# 5. Eğitim koşusunu elle, ayrı konteynerde (jar'ı açıp Temurin 25 ile; ADR-0067'nin ölçümü böyle yapıldı)
java -Djarmode=tools -jar api-gateway/build/libs/api-gateway-*.jar extract --destination /tmp/app
docker run --rm -m 768m -v /tmp/app:/work -w /work eclipse-temurin:25-jdk java --enable-preview -XX:+UseCompactObjectHeaders -XX:+UseZGC \
  -XX:AOTCacheOutput=/work/app.aot -Xlog:aot -Dspring.profiles.active=training -Dspring.context.exit=onRefresh -jar app.jar
docker run --rm -m 768m -v /tmp/app:/work -w /work eclipse-temurin:25-jdk java --enable-preview -XX:+UseCompactObjectHeaders -XX:+UseZGC \
  -XX:AOTCache=/work/app.aot -Xlog:aot -jar app.jar | grep -E "Started|full module|AOT-linked"
```

## Ölçüm

Kod: platform-starter'a iki sınıf ve iki test; servis kodu değişmedi. Yerel build ve smoke yapılmadı, imajlar CI'da
alınır. Konteyner ölçümü (gateway jar'ı, Temurin 25.0.5.1, 768m; ADR-0067'de tam tablo):

| Koşu | Açılış |
|---|---|
| G1, cache yok | 12,2–17,0 s |
| G1, cache (87,7 MB) | 3,4–5,2 s |
| G1, cache, heap 434 → 281 MB | 3,8 s (kabul edildi) |
| G1, cache, `-XX:-UseCompactObjectHeaders` | 12,6 s (reddedildi) |
| ZGC, G1'in cache'i | 10,9 s (`Unable to map shared spaces`) |
| ZGC, cache yok | 8,9 s |
| ZGC, cache (73,7 MB) | 5,2 s (heap arşivi yok) |

kind ölçümü (açılış, ilk isteklerin p99, çalışma kümesi; cache'li ve cache'siz) step-06.11'in karşılaştırma turunda,
ADR-0064'ün yoluyla.

CI (599e32c) yeşil: beş imaj eğitim koşusuyla alındı, kind işi cache'li imajlarla açıldı, smoke geçti.

## Kır ve gör

1. **Bir bayrak farkı.** `-XX:-UseCompactObjectHeaders` ile aynı cache: `[aot] The shared archive file's
   UseCompactObjectHeaders setting (1) does not equal the current setting (0)`, açılış 12,6 s, uygulama sağlıklı. Üretimde
   bunu yalnızca açılış satırının WARN'ı ve açılış süresi gösterir.
2. **G1 cache'i ZGC'de.** `Unable to map shared spaces` → `Unable to use AOT cache`; 10,9 s. Eğitim ve çalışma zamanı GC'si
   aynı olmalı; `TRAINING_RUN_JAVA_TOOL_OPTIONS`'taki `-XX:+UseZGC` bunun için.
3. **Heap farkı zararsız.** 434M ile kaydedilen cache 281M heap'le yüklendi (3,8 s); memory calculator'ın heap'i eğitimdekinden
   farklı olabilir.
4. **`-XX:AOTMode=on`.** Uymayan cache'te JVM açılmaz: `An error has occurred while processing the AOT cache`; CI ve "imajda
   cache var mı" denetimi için doğru kip, üretim için değil (bir bayrak farkı servisi düşürürdü).
5. **Olmayan bayrak.** İlk `AotCacheStatus` "arşiv eşli mi" için `UseSharedSpaces`'ı okudu; JDK 25'te bayrak yok
   (`getVMOption` `IllegalArgumentException`), test CI'da düştü (yerelde platform-starter'ın test görevi oluşturulamıyordu,
   test CI'ya bırakılmıştı). Çözüm bellek haritası; ders: bayrak adları sürümle gider, `-XX:+PrintFlagsFinal` ile doğrula.
6. **JDBC ayarlarıyla bellek deposu.** İlk imaj işi eğitimde düştü: `spring.quartz.job-store-type=memory` ile
   `RAMJobStore` seçildi ama ADR-0044'ün cluster ayarları (`org.quartz.jobStore.isClustered`, delegate) yine
   geliyordu; Quartz `No setter for property 'isClustered'` ile açılmadı, buildpack "error running build". Çözüm:
   zamanlayıcı varsayılanları eğitimde hiç eklenmez. Ders: "bağlantıyı kapat" bir anahtar değil, her bileşenin kendi
   bağlantı noktası.
7. **Flyway'e dayanan bean.** Booking'in imajı düştü: partition bakımı (`MonthlyPartitions`, ADR-0052) şema sahibinin
   bağlantısını `Flyway` bean'inden alır; eğitimde Flyway kapalı, bean yok, "required a bean of type
   'org.flywaydb.core.Flyway'". Çözüm: bakım ve günlük işi `spring.flyway.enabled`'a bağlı. Servis başına fark: gateway
   ve payment geçti, inventory Quartz'da, booking partition'da düştü; eğitim koşusu her serviste ayrı denenmeli.
8. **Eğitimde altyapı aramak.** `training` olmadan `-Dspring.context.exit=onRefresh` ile açılış: Flyway `Connection refused`
   ile düşer, eğitim bitmez; buildpack "training run failed" der. Profil düğmeleri bunun için.
