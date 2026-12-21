---
status: "accepted"
date: 2026-12-18
decision-makers: [proje ekibi]
---

# Ortam profilleri: `dev`, `test`, `prod`; profilsiz çalışma üretim kadar sıkı, profiller yalnızca gevşetir ya da daraltır

## Bağlam ve Problem

Bugün tek profil var: `local`. Geliştirici makinesinde `bootRun` onu varsayılan yapar (`infra/build-logic`,
`spring.profiles.default=local`). Platformun üç ayar işlemcisi ona bakar:

* log: `local`'de okunur satır, değilse ECS JSON (ADR-0018);
* PostgreSQL ve Redis parolası: yalnızca `local`'de compose'daki varsayılan, değilse ayar zorunlu
  (`PersistenceDefaultsEnvironmentPostProcessor`, `RedisDefaultsEnvironmentPostProcessor`).

Bu, "profil unutulursa üretimdeki gibi sıkı" ilkesini kurdu. Ama ortamlar arasındaki öbür farkların yeri yok:

* API belgesi ve Swagger UI üretimde kapalı olmalı (ADR-0015; issue #6).
* Ortak test ortamında (CI'daki smoke ve uçtan uca testler, step-05.9 ve step-13) belge açık, loglar JSON, parolalar
  ortamdan gelir.
* Actuator uçları, ayrıntılı hata yanıtı, log düzeyi ortama göre değişir.
* Konteyner imajı (step-05.9) hangi ortamda çalıştığını bir yerden almalı.

Soru: ortam farkları nerede ve nasıl tanımlanır, sırlar nereden gelir?

## Karar Etkenleri

* Profilsiz çalışma güvenli: profil unutulursa üretim kadar sıkı olunur (bugünkü ilke korunur).
* Sırlar hiçbir profil dosyasında yok; ortamdan gelir (ortam değişkeni ya da bağlanan dosya).
* Platform kuralı: profilin anlamı platformda tek yerde; servisler kendi `application-<profil>.yaml`'ını yalnızca
  kendine özgü fark için yazar.
* Gateway de aynı profilleri kullanır (veritabanı ayarları olmadan).
* Aynı imaj her ortamda: ortam derleme zamanında değil, çalışırken seçilir.

## Değerlendirilen Seçenekler

* **Ortam profilleri** (`dev`, `test`, `prod`), farkları platformun ayar işlemcileri ve servisin
  `application-<profil>.yaml`'ı taşır
* **Yetenek profilleri ve gruplar** (`json-logs`, `docs`, `strict-secrets` ...; `prod` bunları toplayan bir
  `spring.profiles.group`)
* **Profilsiz, yalnızca ortam değişkenleri** (twelve-factor; her fark bir değişken)
* **Merkezi yapılandırma sunucusu** (Spring Cloud Config) ya da Kubernetes ConfigMap ve `configtree:`

## Karar

**Üç ortam profili**, bugünkü ilkenin üstüne. Anlamları platformda tek tabloda (`ReservationProfiles`):

| | profilsiz, `prod` | `test` | `dev` |
|---|---|---|---|
| log | ECS JSON | ECS JSON | okunur satır |
| PostgreSQL, Redis parolası; servis istemcisinin gizli anahtarı | ortamdan, zorunlu | ortamdan, zorunlu | compose'daki (rolün, kullanıcının, istemcinin adı) |
| API belgesi, Swagger UI | kapalı: token'sız 401, token'la 404 | açık | açık |
| actuator | `health`, `info` | `health`, `info` | ayrıca `metrics`, `loggers`, `env`, `configprops`, `quartz`, `scheduledtasks` (token'la) |

1. **Profilsiz = `prod`.** Profil unutulursa sistem gevşemez. `prod` bunu açıkça seçer.
2. **`dev`, `local`'in yeni adı; geçiş bir kerede.** `bootRun`'un varsayılanı `dev` (build-logic). `local` kalktı: onunla
   açılan servis, bilinmeyen profil gibi açılmaz. Tek kullanıcılı bir öğreticide iki adı bir süre taşımaya değmedi.
3. **`test`**: ortak test ortamı (CI'daki imaj, smoke ve uçtan uca testler, step-05.9 ve step-13). JUnit testleri ortam
   profili kullanmaz: bağlantılarını ve parolalarını Testcontainers, gizli anahtarı test Keycloak'ı verir; belgeyi
   sınayan testler belgeyi açıkça açar (`springdoc.api-docs.enabled=true`).
4. **Farklar platformun ayar işlemcilerinde**, en düşük öncelikte (servisin ayarı ve ortam değişkeni her zaman üstün):
   log, veritabanı, Redis, servis çağrısı ve API belgesi işlemcileri profile bakar; actuator'ın açık uçları yeni
   `ManagementDefaultsEnvironmentPostProcessor`'dan gelir (servislerin `exposure.include` satırları kalktı).
   Servis yalnızca kendine özgü farkı `application-<profil>.yaml`'a yazar; bugün hiçbir servisin böyle bir dosyası yok.
5. **Sırlar ortamdan**: ortam değişkeni ya da bağlanan dosya. Platform `/run/secrets` klasörünü
   (`reservation.secrets.directory`) Spring Boot'un `ConfigTreePropertySource`'uyla okur: dosyanın adı ayarın adı
   (`/run/secrets/spring.datasource.password`). Öncelik: ortam değişkeni, dosya, `application.yaml`. Önerideki
   `spring.config.import=optional:configtree:...` her servisin yaml'ına yazılırdı; işlemci aynı kaynağı tek yerden ekler.
6. **Yapılandırmada sır yok**: mimari kural `configurationHoldsNoSecrets` her servisin `application.yaml`'ında ve
   `application-<profil>.yaml`'larında anahtarı `password`, `secret`, `credentials`, `private-key`, `api-key` olan ve
   değeri `${...}` olmayan satır arar.
7. **Bilinmeyen profil adı servisi açmaz** (`ProfileEnvironmentPostProcessor`): `prd`, `production`, `local`
   `PLT-SYS-0003 [spring.profiles.active, prd]` ile durur. Varsayılan profil de denetlenir (`spring.profiles.default`).
8. **`dev`'de actuator** geliştirmeye yarayan uçları açar; hepsi token ister. `heapdump` ve `threaddump` açılmaz:
   belleğin dökümü sırları ve kişisel verileri taşır.

### Neden

* *Yetenek profilleri* esnek ama öğrenciye ve işletmeye "prod hangi yetenekler?" sorusunu açar; grup yine bir ortam
  adı ister. Ortam profilinin içi platformda bir tablo olarak okunur.
* *Yalnızca ortam değişkenleri* sırlar için doğru (ve öyle kullanılır), ama her ortam farkını tek tek değişken yapmak
  "test ortamı nedir"i tek yerde söylemez.
* *Yapılandırma sunucusu* yeni bir servis ve ağ bağımlılığı getirir; konteyner ve Kubernetes'e geçince `configtree:`
  bugünkü düzenle aynı yere bağlanır.

## Sonuçlar

* İyi: ortam farkları tek tabloda; imaj aynı, ortam çalışırken seçilir.
* İyi: profil unutulursa ya da yanlış yazılırsa sistem gevşemez.
* İyi: yapılandırma dosyasına yazılan bir parola build'i kırar.
* Kötü: `local` → `dev` bir kerede: eski komutlar (`--spring.profiles.active=local`) servisi açmaz; önceki adımların
  belgeleri o adımın komutlarıyla kalır.
* Kötü: profil sayısı arttıkça işlemcilerin dalları artar; her profil için bağlam testi gerekir (her serviste
  `ProdProfileIT` ve `DevProfileIT`).
* Kötü: servisin gizli anahtarı verilmezse servis yine açılır; yalnızca başka servise çağrısı başarısız olur.
  Parolalardan farklı olarak açılışta denetlenmez: çağrı yapmayan servisin anahtara ihtiyacı yok.
* Kötü: mimari kural satır satır okur, YAML ayrıştırmaz. Çok satırlı ya da başka biçimde yazılmış bir sır kaçabilir;
  amaç kazara yazılanı yakalamak.

## Doğrulama

Ölçüldü (2026-12-18, Spring Boot 4.2.0, PostgreSQL ve Redis Testcontainers, Keycloak 26.8.2):

| Ne | Sonuç |
|---|---|
| platform-starter testleri | 202 birim + 84 IT (step-05.6: 177 + 84), hepsi geçti; `ProfileEnvironmentPostProcessorTest` 12, `ManagementDefaultsEnvironmentPostProcessorTest` 5, `ServiceClientDefaultsEnvironmentPostProcessorTest` 4, `OpenApiDefaultsEnvironmentPostProcessorTest` profil başına 4 |
| `ProdProfileIT` ve `DevProfileIT` (beş projede) | `prod`: `/v3/api-docs`, `/swagger-ui.html`, `/swagger-ui/index.html` token'sız 401, token'la 404; `health` ve `info` token'sız 200; `metrics`, `loggers`, `env`, `heapdump` token'la 404. `dev`: belge token'sız 200; `metrics`, `loggers`, `env`, `configprops` token'sız 401, token'la 200; `heapdump`, `threaddump` 404 |
| Servis testleri | inventory 245 + 214, booking 85 + 112, payment 69 + 104, notification 29 + 84, gateway 29 + 47 (her birinde +1 birim: `configurationHoldsNoSecrets`; +16 IT: iki profil testi) |
| PIT | inventory 264/265 (satır 693/699), booking 47/47 (129/130), payment 23/23 (87/88), platform 53/55 (119/122); değişmedi |
| OpenAPI sözleşmesi | değişmedi (sözleşme testleri belgeyi açıkça açarak geçti) |
| Göçler | değişmedi, yeni göç yok |
| Canlı: `--spring.profiles.active=prd` | inventory açılmadı: `PLT-SYS-0003 [spring.profiles.active, prd]` |
| Canlı: profilsiz, parola yok | açılmadı: "The server requested SCRAM-based authentication, but no password was provided" |
| Canlı: profilsiz, parolalar dosyada (`--reservation.secrets.directory`, üç dosya) | açıldı; log JSON; `/v3/api-docs` ve `/swagger-ui.html` token'sız 401, token'la 404; `/actuator/metrics` 401 ve 404; `health` 200 |
| Canlı: `./gradlew bootRun` | `No active profile set, falling back to 1 default profile: "dev"`; okunur log; belge 200; `metrics`, `loggers`, `quartz`, `scheduledtasks` token'la 200 (`quartz/triggers`: `expired-hold-purge`, `idempotent-request-purge`); `heapdump` 404 |

Kır ve gör:

| Bozma | Sonuç |
|---|---|
| inventory'ye `application-dev.yaml`, içinde `spring.datasource.password: inventory` | `ArchitectureTest.configurationHoldsNoSecrets` düştü: `application-dev.yaml:3: password` |
| Aynı dosyada değer `${INVENTORY_DB_PASSWORD}` | geçti: yer tutucu sır değil |
| Belge her profilde açık | `ProdProfileIT` düştü: token'sız `/v3/api-docs` 200, `/swagger-ui.html` 302 |
| Servis istemcisinin gizli anahtarı her profilde | `ServiceClientDefaultsEnvironmentPostProcessorTest`'in profilsiz, `prod` ve `test` testleri düştü |

Geliştirme sırasında bulunanlar:

| Sorun | Düzeltme |
|---|---|
| Servislerin `application.yaml`'ındaki `management.endpoints.web.exposure.include: health,info` platformun varsayılanını ezerdi; `dev`'de de iki uç kalırdı | satırlar kalktı, açık uçlar platformdan |
| Servis istemcisinin gizli anahtarı (istemcinin adı) her ortamda varsayılandı, yalnızca yerelde değil | yalnızca `dev`'de; testlere test Keycloak'ı verir (`ReservationKeycloak.registerIssuer`) |
| Sözleşme ve belge testleri profilsiz çalışıyor, belge artık kapalı | `AbstractOpenApiContractIT`, `OpenApiDocumentationIT`, `ApiDocsAggregationIT` belgeyi açıkça açar |
| Spring'in "profil yok" adı (`default`) `AbstractEnvironment`'te korumalı bir sabit | platform kendi sabitini tutar; açıkça `default` seçmek de reddedilir |

## Seçeneklerin Artı ve Eksileri

### Ortam profilleri

* İyi: bilinen kalıp; ortamın anlamı tek yerde.
* Kötü: ortam sayısı arttıkça (ör. `staging`) profil ve işlemci dalı artar.

### Yetenek profilleri ve gruplar

* İyi: ince ayar; bir yetenek tek başına açılıp kapanır.
* Kötü: kombinasyonlar test edilmeli; ortamın anlamı gruba dağılır.

### Yalnızca ortam değişkenleri

* İyi: twelve-factor; dağıtım aracı ne olursa olsun çalışır.
* Kötü: ortamın tanımı dağıtım betiklerine dağılır; varsayılanların tablosu yok.

### Yapılandırma sunucusu, ConfigMap ve `configtree:`

* İyi: yapılandırma koddan ayrı sürümlenir; sırlar dosya olarak bağlanır.
* Kötü: yapılandırma sunucusu yeni bir servis ve açılışta ağ bağımlılığı; yerelde ek kurulum.

## Daha Fazla Bilgi

* Spring Boot, profiller ve profil grupları: <https://docs.spring.io/spring-boot/reference/features/profiles.html>
* Spring Boot, dış yapılandırma ve `configtree:`:
  <https://docs.spring.io/spring-boot/reference/features/external-config.html#features.external-config.files.configtree>
* Spring Boot, actuator uçlarının açılması:
  <https://docs.spring.io/spring-boot/reference/actuator/endpoints.html#actuator.endpoints.exposing>
* Kubernetes, sırların dosya olarak bağlanması:
  <https://kubernetes.io/docs/tasks/inject-data-application/distribute-credentials-secure/>
* The Twelve-Factor App, yapılandırma: <https://12factor.net/config>
* Spring Cloud Config: <https://docs.spring.io/spring-cloud-config/reference/>
* İlgili: ADR-0015 (API belgesi), ADR-0018 (JSON log), ADR-0022 (PostgreSQL), ADR-0029 (Redis); issue #6
  (belge üretimde kapalı), step-05.9 (konteyner imajı).
* **Güncelleme (2026-12-21, [ADR-0067](0067-leyden-aot-cache-imajda-egitim.md)):** dördüncü ad `training`: bir ortam değil,
  imaj alınırken AOT cache eğitim koşusunun biçimi. Altyapıya bağlanan ayarlar en yüksek öncelikle kapanır
  (`TrainingDefaultsEnvironmentPostProcessor`), geri kalan her şey profilsiz çalışmadaki gibi (JSON log, belge kapalı,
  actuator `health,info`). Çalışma zamanında verilmez; verilirse servis altyapısız açılır ve ilk sorguda hata verir.
