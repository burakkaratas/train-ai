# 🎟️ Reservation: Spring Boot 4 Mikroservis Öğreticisi

Etkinlik ve bilet rezervasyonu alanında, adım adım ilerleyen, interaktif bir öğretici proje.

Her adım küçük **tek bir karar** içerir ve bir git tag'i ile işaretlenir (`step-01.1`, `step-01.2`, ...).
Her kararın gerekçesi, değerlendirilen alternatifler ve kaynaklar ile birlikte bir **ADR** olarak yazılır.

## Nereden başlamalı?

| Doküman | İçerik |
|---|---|
| [arch/README.md](arch/README.md) | Mimari dokümanların giriş noktası |
| [arch/roadmap.md](arch/roadmap.md) | Tüm adımların yol haritası |
| [arch/services.md](arch/services.md) | Servisler, sorumlulukları ve port haritası |
| [arch/testing.md](arch/testing.md) | Test stratejisi ve test türleri |
| [arch/adr/0000-proje-ilkeleri-ve-indeks.md](arch/adr/0000-proje-ilkeleri-ve-indeks.md) | Proje ilkeleri ve mimari karar kayıtları (ADR) indeksi |
| [arch/steps/](arch/steps/) | Her adımın anlatımı ve deneme komutları |
| [arch/ai/](arch/ai/README.md) | Çalışma yöntemleri ve Konsey ("konseye sor") |

## Build

Gereken: JDK 25 ve Docker. Gradle kurulumu gerekmez, wrapper kendini indirir. Docker, integration testlerinin
başlattığı Keycloak container'ı için gerekir (Testcontainers, [ADR-0013](arch/adr/0013-jwt-dogrulama-gateway-ve-her-servis.md)).

```bash
./gradlew buildAll                 # kökten: tüm servisler (test, format ve stil denetimi dahil)
./gradlew formatAll                # kökten: tüm servislerin kodunu formatla (Spotless)
./gradlew --continue dependencyCheckAll  # kökten: bağımlılıklardaki bilinen açıklar (ilk çalıştırma NVD'yi indirir, uzun sürer)
cd inventory-service && ./gradlew build  # tek bir servis, tamamen bağımsız
cd inventory-service && ./gradlew updateOpenApi  # API bilerek değiştiyse sözleşme dosyasını (src/main/openapi) yeniden yaz
```

Uygulamayı yerelde çalıştırmak için altyapı (Keycloak, servislerin PostgreSQL'i ve Redis'i; ileride Kafka) compose ile açılır. Compose dosyası
`infra/` altında ([ADR-0039](arch/adr/0039-altyapi-klasoru.md)); komutlar kökten `-f` ile:

```bash
docker compose -f infra/compose.yaml up -d --wait   # altyapıyı başlat ve hazır olmasını bekle
docker compose -f infra/compose.yaml down           # durdur (veriler kalır); -v ile veriler de silinir
```

| Bileşen | Adres | Giriş |
|---|---|---|
| Keycloak yönetim konsolu | http://localhost:8180/admin | `admin` / `admin` |
| PostgreSQL (servisler) | `localhost:5432`, veritabanı `reservation` | servis başına şema ve iki rol, parola = rolün adı: uygulama `inventory`, `booking`, `payment`, `notification` (yalnızca veri); şemanın sahibi `inventory_owner`, `booking_owner`, ... (Flyway); yönetici `postgres` / `postgres` ([ADR-0022](arch/adr/0022-postgresql-servis-basina-sema.md), [ADR-0023](arch/adr/0023-sema-gocleri-flyway.md)) |
| Redis (servisler) | `localhost:6379` | servis başına ACL kullanıcısı, parola = kullanıcının adı: `inventory`, `booking`, `payment`, `notification` (yalnızca kendi öneki: `inventory:*`); bakım `admin` / `admin`. `docker compose -f infra/compose.yaml exec redis redis-cli --user event --pass event` ([ADR-0029](arch/adr/0029-redis-servis-basina-acl.md)) |
| Zamanlanmış işler (Quartz) | her servisin şemasında `qrtz_*` tabloları | kopyalar cluster: `select instance_name, last_checkin_time from booking.qrtz_scheduler_state;` bekleyen tetikler `select trigger_name, next_fire_time from booking.qrtz_triggers;` ([ADR-0044](arch/adr/0044-zamanlanmis-isler-quartz-cluster.md)) |
| Kafka | `localhost:9092` (host), `kafka:19092` (compose ağı) | tek düğüm KRaft, kendiliğinden topic yok; rezervasyon olayları `booking.events`, okunamayan ya da işlenemeyen mesaj `booking.events.DLT`. `docker compose -f infra/compose.yaml exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list` ([ADR-0072](arch/adr/0072-kafka-avro-olaylar-bildirim.md)) |
| Şema kayıt servisi (Apicurio Registry 3) | http://localhost:8280/apis/registry/v3 | Avro şemaları, uyumluluk FULL_TRANSITIVE; `curl -s localhost:8280/apis/registry/v3/groups/default/artifacts` ([ADR-0072](arch/adr/0072-kafka-avro-olaylar-bildirim.md)) |
| E-postalar (Mailpit) | http://localhost:8025 (arayüz), SMTP `localhost:1025` | notification-service'in gönderdiği her e-posta burada; dışarı posta gitmez ([ADR-0072](arch/adr/0072-kafka-avro-olaylar-bildirim.md)) |
| Test kullanıcıları (`reservation` realm) | `ayse`, `john`, `orhan`, `zeynep`, `ada` | parola `test`; roller: ayse ve john müşteri, orhan ve zeynep sağlayıcı, ada yönetici ([ADR-0012](arch/adr/0012-kimlik-saglayici-keycloak-oidc.md)) |
| Servis istemcileri (`reservation` realm) | `inventory-service`, `booking-service`, `payment-service`, `notification-service`, `api-gateway` | client credentials, gizli anahtar istemcinin adı (yalnızca `dev` profilinde); rol `SERVICE` ([ADR-0041](arch/adr/0041-servisler-arasi-cagri.md)) |
| Ortam profili | `bootRun`: `dev`; jar: `java -jar build/libs/<servis>.jar --spring.profiles.active=dev` | `dev`: okunur log, yukarıdaki parolalar, API belgesi, actuator'da `metrics`, `loggers`, `env`, `configprops`, `quartz`, `scheduledtasks` (token'la). Profilsiz çalışma `prod` kadar sıkı: JSON log, parolalar ortamdan ya da `/run/secrets/<ayar>` dosyasından, belge kapalı, actuator'da yalnızca `health` ve `info`. Başka bir profil adı servisi açmaz ([ADR-0045](arch/adr/0045-ortam-profilleri.md)) |
| API | http://localhost:8080/api/v1/... (gateway) | `Authorization: Bearer <token>`; token alma: [step-01.14](arch/steps/step-01.14.md#kendin-dene) |
| API belgesi (Swagger UI) | http://localhost:8080/swagger-ui.html (gateway, tüm servisler), http://localhost:8081/swagger-ui.html (tek servis) | yalnızca `dev` ve `test` profilinde; **Authorize** → Keycloak girişi ([ADR-0015](arch/adr/0015-api-belgesi-openapi-springdoc.md), [step-01.16](arch/steps/step-01.16.md#kendin-dene)) |

Servislerin ortak parçaları. Kodu servislerde çalışan `platform-starter` kökte; build, test ve yerel ortam araçları
`infra/` altında ([ADR-0039](arch/adr/0039-altyapi-klasoru.md)):

| Klasör | İçerik |
|---|---|
| `platform-starter/` | Ortak auto-configuration: JWT doğrulama, roller ve `AuthenticatedUser` ([ADR-0014](arch/adr/0014-yetkilendirme-rol-ve-sahiplik.md)); OpenAPI belgesi ([ADR-0015](arch/adr/0015-api-belgesi-openapi-springdoc.md)); hata modeli, ProblemDetail ve traceId ([ADR-0016](arch/adr/0016-hata-modeli-problemdetail.md)); dil seçimi ve iki dilli hata kataloğu ([ADR-0017](arch/adr/0017-i18n-hata-mesajlari.md)); ECS JSON log biçimi, satırda `trace.id`, `user.id`, `errorCode` ([ADR-0018](arch/adr/0018-yapilandirilmis-json-loglama.md)); izler OpenTelemetry SDK'sı ve kütüphane enstrümantasyonuyla (HTTP, JDBC, Redis, Quartz), örnekleme ve yoklama süzgeci `ReservationSampler`, iz kimliği MDC'ye; Micrometer yok ([ADR-0061](arch/adr/0061-opentelemetry-sdk-micrometer-kaldirma.md)); loglama standardı: olay adları (`LogEvents`, `SecurityEvent`), hassas anahtar maskesi, gateway'in erişim satırı ([ADR-0060](arch/adr/0060-loglama-standardi.md)); hata mesajlarını deploy etmeden değiştirme, veritabanı katmanı ve yönetici API'si ([ADR-0026](arch/adr/0026-hata-katalogu-veritabani-katmani.md)) ve servis belleğindeki önbelleği ([ADR-0027](arch/adr/0027-hata-katalogu-onbellek.md)), Redis'teki paylaşılan kopyası ve değişiklik duyurusu ([ADR-0030](arch/adr/0030-hata-katalogu-redis-l2-ve-pubsub.md)); eşzamanlı değişiklik: `ETag` ve `If-Match`, 412 ve 409, satır kilidi bekleme sınırı ([ADR-0028](arch/adr/0028-eszamanlilik-satir-kilidi-ve-surum.md)); Redis bağlantısı ve anahtar öneki ([ADR-0029](arch/adr/0029-redis-servis-basina-acl.md)); servisler arası çağrı: servisin kendi token'ı, HTTP Interface, `SERVICE` rolü ([ADR-0041](arch/adr/0041-servisler-arasi-cagri.md)); dayanıklılık: ulaşılamama ve 503'te yeniden deneme (Spring Framework 7 `RetryTemplate`), karşı servis başına devre kesici (Resilience4j çekirdeği), açıkken 503 + `Retry-After` ([ADR-0069](arch/adr/0069-dayaniklilik-yeniden-deneme-devre-kesici.md)); Redis devre kesicisi: platformun `StringRedisTemplate`'i her komutu devreden geçirir, Redis kapalıyken komut süresi beklenmez ([ADR-0070](arch/adr/0070-redis-devre-kesici.md)); JSON politikası: tür katı, alan esnek, beş serviste aynı `JsonMapper` ([ADR-0071](arch/adr/0071-jackson-3-json-politikasi-cok-bicimli-govde.md)); Kafka varsayılanları (`reservation.kafka.client-id`), tüketici hatasında yeniden deneme ve DLT, topic tanımları, Avro'nun sınıf denetimi, Kafka izleri, yayının devre kesicisi, gönderim hatasının logunda mesaj yok ([ADR-0072](arch/adr/0072-kafka-avro-olaylar-bildirim.md)); reddedilen isteklerin logu, Spring Security olaylarından ([ADR-0043](arch/adr/0043-uygulama-olaylari.md)); veritabanı bağlantısı, Flyway ve JPA varsayılanları ([ADR-0022](arch/adr/0022-postgresql-servis-basina-sema.md), [ADR-0023](arch/adr/0023-sema-gocleri-flyway.md), [ADR-0024](arch/adr/0024-kalicilik-jpa-hibernate.md)); testler için Keycloak, PostgreSQL, SQL sayacı ve sorgu planı ([ADR-0025](arch/adr/0025-sorgular-plan-ve-sorgu-sayisi.md)) ve ortak testler ([ADR-0013](arch/adr/0013-jwt-dogrulama-gateway-ve-her-servis.md)); sözleşme testlerinin yardımcıları, Testcontainers'sız ayrı bir feature (`contractTestFixtures`, [ADR-0048](arch/adr/0048-sozlesme-testi.md)) |
| `infra/build-logic/` | Ortak build ayarları, convention plugin'ler ([ADR-0007](arch/adr/0007-ortak-build-mantigi-build-logic-convention-plugin.md)): önizleme özellikleri bütün JVM'lerde (`--enable-preview`, [ADR-0065](arch/adr/0065-onizleme-ozellikleri-ve-modern-java.md)), kod stili, Error Prone, test kapsamı alt eşiği ([ADR-0019](arch/adr/0019-test-kapsami-jacoco.md)), mutasyon testi eşiği (PIT, [ADR-0028](arch/adr/0028-eszamanlilik-satir-kilidi-ve-surum.md)), bağımlılık taraması ([ADR-0021](arch/adr/0021-dependency-security.md)), bağımlılık kilidi (`reservation.dependency-locking`, her build'in kökünde `gradle.lockfile`, [ADR-0058](arch/adr/0058-bagimlilik-kilitleme.md)), veritabanı olan servis (`reservation.persistence`: JPA ve Flyway, [ADR-0022](arch/adr/0022-postgresql-servis-basina-sema.md), [ADR-0023](arch/adr/0023-sema-gocleri-flyway.md), [ADR-0024](arch/adr/0024-kalicilik-jpa-hibernate.md)), Redis kullanan servis (`reservation.redis`, [ADR-0029](arch/adr/0029-redis-servis-basina-acl.md)), servisler arası HTTP sözleşme testi (`reservation.contract-test`: Stubborn Contract, `./gradlew contractTest`, Docker'sız, [ADR-0048](arch/adr/0048-sozlesme-testi.md)), olay yayınlayan ya da dinleyen servis (`reservation.kafka`: Avro şemalarından sınıflar `generateAvroJava`, şema evrimi `checkAvroCompatibility` git geçmişine karşı, mesaj sözleşmeleri, [ADR-0072](arch/adr/0072-kafka-avro-olaylar-bildirim.md)) |
| `infra/architecture-rules/` | Ortak ArchUnit kuralları, sadece testlerde ([ADR-0010](arch/adr/0010-hexagonal-paket-yapisi-ve-archunit.md)) |
| `infra/load-tests/` | Yük testleri, Gatling ([ADR-0033](arch/adr/0033-yuk-testi-gatling.md)): çalışan servise istek atar; `docker compose -f infra/compose.yaml up -d`, servisin `bootRun`'u, sonra `infra/load-tests` içinde `./gradlew gatlingRun --simulation com.reservation.loadtest.inventory.SameSlotHoldSimulation` |
| `infra/keycloak/` | Keycloak realm dosyası: roller, client'lar, test kullanıcıları |
| `infra/postgres/` | Servislerin veritabanı hazırlığı: tek veritabanı, servis başına şema, şemanın sahibi ve uygulamanın rolü ([ADR-0022](arch/adr/0022-postgresql-servis-basina-sema.md), [ADR-0023](arch/adr/0023-sema-gocleri-flyway.md)); compose ve testler aynı betiği çalıştırır. Tabloları her servisin `src/main/resources/db/migration/` göçleri açar |
| `infra/redis/` | Servislerin Redis'i: servis başına ACL kullanıcısı ve anahtar öneki, bellek dolunca anahtar atılmaz, kalıcılık yok ([ADR-0029](arch/adr/0029-redis-servis-basina-acl.md)); compose ve testler aynı betiği çalıştırır |
| `infra/gradle/` | Sürüm kataloğu `libs.versions.toml` ([ADR-0004](arch/adr/0004-surum-yonetimi-version-catalog-ve-bom.md)); katalogda sürüm değişince kökten `./gradlew lockAll` (dokuz kilit birden, [ADR-0058](arch/adr/0058-bagimlilik-kilitleme.md)) ve dependency-check bastırmaları; Gradle wrapper (`gradle/wrapper`) her build'in kendi kökünde kalır |
| `infra/compose.yaml` | Yerel geliştirme altyapısı: Keycloak, PostgreSQL, Redis, Kafka, şema kayıt servisi, Mailpit ([ADR-0072](arch/adr/0072-kafka-avro-olaylar-bildirim.md)), OpenTelemetry Collector ve Grafana LGTM (http://localhost:3000); loglar Docker `json-file` dosyasından Collector'a ve Loki'ye, Grafana'ya Keycloak ile giriş (`ada` / `test`, [ADR-0059](arch/adr/0059-log-tasima-stdout-collector-loki.md)) |
| `infra/otel/` | İzlerin ve logların yolu ([ADR-0056](arch/adr/0056-izler-opentelemetry-collector-lgtm.md), [ADR-0061](arch/adr/0061-opentelemetry-sdk-micrometer-kaldirma.md), [ADR-0059](arch/adr/0059-log-tasima-stdout-collector-loki.md)): Collector yapılandırması (`collector.yaml`; compose bağlar, Helm ve Terraform okur), doğrulaması (`validate.sh`) ve log boru hattı ile maske testi (`redaction-test.sh`), ikisi de CI'da |
| `infra/lgtm/` | Grafana LGTM'in yapılandırması ([ADR-0059](arch/adr/0059-log-tasima-stdout-collector-loki.md), [ADR-0062](arch/adr/0062-metrikler-opentelemetry-otlp-prometheus.md)): Loki (`loki-config.yaml`: üç etiket, saklama), Prometheus (`prometheus.yaml`: OTLP alıcısı, scrape yok; `rules/`: servis kaybı, 5xx oranı, düşen iş, havuz doygunluğu; `validate.sh` promtool), Grafana veri kaynakları (`grafana-datasources.yaml`: Tempo → Pyroscope, [ADR-0063](arch/adr/0063-apm-grafana-yigini-servis-grafigi-profiller.md)) ve panoları "Reservation: hatalar, servisler (RED), JVM, veritabanı, iş metrikleri, servis haritası (APM)" ile sağlayıcısı (`grafana/`); compose bağlar, Helm ConfigMap |
| `infra/compose.apps.yaml`, `infra/smoke/` | Servislerin imajları altyapının üstüne (`test` profili, yalnızca gateway dışarıda) ve smoke testi ([ADR-0049](arch/adr/0049-konteyner-imaji-trivy-smoke.md)): her serviste `./gradlew bootBuildImage`, sonra `docker compose -f infra/compose.yaml -f infra/compose.apps.yaml up -d --wait` ve `infra/smoke/smoke.sh` |
| `infra/trivy/` | Trivy kuralları ([ADR-0049](arch/adr/0049-konteyner-imaji-trivy-smoke.md)): imaj (`image.yaml`), depo: K8s, Helm, Terraform, Dockerfile ve sırlar (`config.yaml`), gerekçeli ve süreli istisnalar (`trivyignore.yaml`) |
| `infra/sonar/`, `sonar-project.properties` | Kod kalitesi kapısı ([ADR-0055](arch/adr/0055-sonarqube-cloud-kalite-kapisi.md)): SonarQube Cloud tek proje; kapı CI'da (`quality-gate.sh`: açık Medium ve üstü bulgu kırar), bir kerelik ayar `setup.sh` |
| `infra/terraform/kind/`, `infra/k8s/`, `infra/helm/`, `<servis>/helm/` | Kubernetes ([ADR-0050](arch/adr/0050-kubernetes-helm-kind.md), [ADR-0054](arch/adr/0054-terraform-kind-kurulum-kod-olarak.md), kaynaklar ve JVM belleği [ADR-0064](arch/adr/0064-kubernetes-kaynaklari-jvm-bellek-dagilimi.md), el kitabı: [infra/k8s/README.md](infra/k8s/README.md)): kind cluster'ı, imajlar, Envoy Gateway, sırlar ve release'ler Terraform'la (`infra/terraform/kind/`); ortak library chart, altyapı chart'ı (dev ve test), kind'ın Gateway chart'ı ve beş servisi toplayan umbrella chart (`infra/helm/`); her servisin chart'ı kendi klasöründe. Tek komut: `terraform apply` (önce imajlar ve `infra/helm/build-dependencies.sh`), sonra `infra/smoke/smoke.sh` ve `infra/k8s/disruption.sh`; silmek `terraform destroy`. Gerekenler: Terraform 1.17.3, kubectl 1.36, Helm 4.3; Windows'ta WSL cgroup v2 ile |
| `.github/` | CI (`ci.yml`, push ve PR başına tek koşu; ayrıca bağımlılık grafiği ve PR'da OpenAPI): önce SonarQube Cloud analizi ve kalite kapısı ([ADR-0055](arch/adr/0055-sonarqube-cloud-kalite-kapisi.md)), sonra build'ler bağımlılık sırasıyla: architecture-rules, platform-starter, beş servis paralel, en son load-tests (`gradle-build.yml`, her biri adım adım: derleme, stil, mimari, testler, kapsam, mutasyon), servislerde ayrı ve Docker'sız sözleşme testi aşaması ([ADR-0048](arch/adr/0048-sozlesme-testi.md)); beş servisin imajı, Trivy taraması ve smoke testi (sonar'dan sonra, build'lerle paralel, [ADR-0049](arch/adr/0049-konteyner-imaji-trivy-smoke.md)), chart denetimi ve kind cluster'ında smoke ve kesinti testi ([ADR-0050](arch/adr/0050-kubernetes-helm-kind.md)); PR'da API sözleşmesinde kırıcı değişiklik denetimi ([ADR-0020](arch/adr/0020-ci-github-actions.md)); bağımlılık güvenliği: Dependabot, günlük dependency-check, bağımlılık grafiği ve PR incelemesi ([ADR-0021](arch/adr/0021-dependency-security.md)); PR'da uygulanmış göçün değişmezliği ([ADR-0023](arch/adr/0023-sema-gocleri-flyway.md)); gecelik yük testi, Redis açık ve kapalı ([ADR-0033](arch/adr/0033-yuk-testi-gatling.md)) |

## Bir adımı incelemek

```bash
git tag --list "step-*"          # tüm adımlar
git checkout step-01.1           # o adımdaki hale geç
git diff step-01.1 step-01.2     # iki adım arasında ne değişti?
git checkout main                # son hale dön
```
