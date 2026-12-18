# step-05.7: Ortam profilleri, dev, test, prod

Karar: [ADR-0045](../adr/0045-ortam-profilleri.md) · Log: [ADR-0018](../adr/0018-yapilandirilmis-json-loglama.md) ·
API belgesi: [ADR-0015](../adr/0015-api-belgesi-openapi-springdoc.md) · Veritabanı: [ADR-0022](../adr/0022-postgresql-servis-basina-sema.md) ·
Redis: [ADR-0029](../adr/0029-redis-servis-basina-acl.md) · Servis çağrısı: [ADR-0041](../adr/0041-servisler-arasi-cagri.md)

## Bu adımda ne yaptık?

Ortamlar arasındaki farkların tek bir yeri var: üç profil, anlamları platformda. Profilsiz çalışma üretim kadar
sıkı; profil unutulursa ya da yanlış yazılırsa sistem gevşemez. Sırlar hiçbir dosyada değil, ortamda.

| | profilsiz, `prod` | `test` | `dev` |
|---|---|---|---|
| log | ECS JSON | ECS JSON | okunur satır |
| parolalar, servisin gizli anahtarı | ortamdan, zorunlu | ortamdan, zorunlu | compose'daki |
| API belgesi, Swagger UI | kapalı | açık | açık |
| actuator | `health`, `info` | `health`, `info` | ayrıca `metrics`, `loggers`, `env`, `configprops`, `quartz`, `scheduledtasks` |

```text
platform-starter/.../profile/ReservationProfiles.java                    adlar ve tablo
platform-starter/.../profile/ProfileEnvironmentPostProcessor.java        bilinmeyen profil açılmaz; /run/secrets
platform-starter/.../management/ManagementDefaultsEnvironmentPostProcessor  actuator'ın açık uçları
platform-starter/.../logging, persistence, redis, client, openapi        local yerine dev; belge dev ve test'te
platform-starter/src/testFixtures/.../AbstractProdProfileIT.java         prod: belge yok, actuator dar
platform-starter/src/testFixtures/.../AbstractDevProfileIT.java          dev: belge, geliştirme uçları token'la
infra/architecture-rules/.../ConfigurationSecrets.java                   yapılandırmada sır arar
infra/build-logic/.../reservation.spring-boot-service.gradle.kts         bootRun: dev
*/src/main/resources/application.yaml                                    exposure.include satırları kalktı
```

1. **`local` artık `dev`.** `bootRun` `dev` ile çalışır. `local` adı kalktı; onunla açılan servis açılmaz.
2. **Profilsiz = `prod`.** JSON log; PostgreSQL, Redis parolası ve servisin Keycloak gizli anahtarı ortamdan gelmeli;
   API belgesi kapalı; actuator'da yalnızca `health` ve `info`. Önceden servisin gizli anahtarı her ortamda istemcinin
   adıydı; artık yalnızca `dev`'de.
3. **Yanlış profil adı servisi durdurur.** `prd`, `production`, `local`: `PLT-SYS-0003 [spring.profiles.active, prd]`.
4. **Sırlar dosyadan da gelir.** `/run/secrets` klasöründeki her dosya bir ayardır: adı ayarın adı, içeriği değeri.
   Konteyner ve Kubernetes sırları böyle bağlar (step-05.9, step-05.10).
5. **Yapılandırmada sır yok.** Bir `application-*.yaml`'a parola yazılırsa her servisin `ArchitectureTest`'i düşer.
6. **Her serviste iki profil testi.** `ProdProfileIT` ve `DevProfileIT`, belgeyi ve actuator'ı servisin kendisinde
   dener.

## Öğrenilecekler

* **Güvenli varsayılan.** "Profil verilmezse ne olur?" sorusunun cevabı üretimdir. Gevşeklik açıkça seçilir (`dev`);
  sıkılık unutulamaz.
* **Profilin anlamı tek yerde.** Beş servisin yaml'ında aynı satırlar olsaydı biri unutulurdu: servislerin
  `exposure.include: health,info` satırı platformun varsayılanını ezip `dev`'i de daraltıyordu.
* **Yazım hatası sessiz olmamalı.** Spring bilinmeyen bir profili hata saymaz, yalnızca hiçbir dosyayla eşleştirmez.
  `prd` ile açılan servis profilsiz, yani yine sıkı çalışırdı, ama kimse yanlış yazdığını bilmezdi.
* **Sırrın yeri.** Ortam değişkeni ve bağlanan dosya (`configtree`). Depodaki her dosya imaja da girer; içindeki sır
  imajı alan herkesindir.
* **Ayar önceliği.** Ortam değişkeni > `/run/secrets` dosyası > `application.yaml` > platformun varsayılanı. Platform
  hep en altta: servis ve ortam her zaman ezer.
* **Test ortamı ile JUnit testi farklı şeyler.** `test` profili CI'daki gerçek imaj için. JUnit testleri profil
  kullanmaz: bağlantıları Testcontainers'tan, gizli anahtarı test Keycloak'ından gelir; belgeyi sınayan test belgeyi
  kendisi açar.

## Kendin dene

Yanlış profil adı:

```bash
cd inventory-service && ./gradlew bootJar
java -jar build/libs/inventory-service-0.0.1-SNAPSHOT.jar --spring.profiles.active=prd
# Uygulama açılmaz: PLT-SYS-0003 [spring.profiles.active, prd]
```

Profilsiz, parolasız: açılmaz ("The server requested SCRAM-based authentication, but no password was provided").

```bash
java -jar build/libs/inventory-service-0.0.1-SNAPSHOT.jar
```

Profilsiz, parolalar bağlanan dosyalarda (konteynerdeki `/run/secrets` yerine bir klasör):

```bash
mkdir -p secrets
printf 'inventory'       > secrets/spring.datasource.password
printf 'inventory_owner' > secrets/spring.flyway.password
printf 'inventory'       > secrets/spring.data.redis.password
java -jar build/libs/inventory-service-0.0.1-SNAPSHOT.jar --reservation.secrets.directory=$PWD/secrets
```

Servis açılır, loglar JSON'dur. Üretim gibi davranır:

```bash
ADA=$(curl -s -d grant_type=password -d client_id=reservation-dev-cli -d username=ada -d password=test \
  http://localhost:8180/realms/reservation/protocol/openid-connect/token | jq -r .access_token)
for p in /actuator/health /v3/api-docs /swagger-ui.html /actuator/metrics; do
  echo "$p $(curl -s -o /dev/null -w '%{http_code}' localhost:8081$p)" \
       "$(curl -s -o /dev/null -w '%{http_code}' -H "Authorization: Bearer $ADA" localhost:8081$p)"
done
# /actuator/health 200 200 · /v3/api-docs 401 404 · /swagger-ui.html 401 404 · /actuator/metrics 401 404
```

Geliştirici makinesi: `./gradlew bootRun`. Logda `falling back to 1 default profile: "dev"`, satırlar okunur. Aynı
döngü: belge 200; `metrics`, `loggers`, `quartz`, `scheduledtasks` token'sız 401, token'la 200; `heapdump` 404.
Quartz'ın tetikleri:

```bash
curl -s -H "Authorization: Bearer $ADA" localhost:8081/actuator/quartz/triggers
# tetikler arasında expired-hold-purge ve idempotent-request-purge
```

## Kır ve gör

Kodu bozup testin düştüğünü gör, sonra geri al:

| Bozma | Düşen test |
|---|---|
| inventory'ye `src/main/resources/application-dev.yaml`: `spring.datasource.password: inventory` | `ArchitectureTest.configurationHoldsNoSecrets`: `application-dev.yaml:3: password`. Değer `${INVENTORY_DB_PASSWORD}` olunca geçer |
| `OpenApiDefaultsEnvironmentPostProcessor`: belge her profilde açık (`String.valueOf(true)`) | `ProdProfileIT.thereIsNoApiDocument`: token'sız `/v3/api-docs` 200, `/swagger-ui.html` 302 |
| `ServiceClientDefaultsEnvironmentPostProcessor`: gizli anahtar her profilde | `ServiceClientDefaultsEnvironmentPostProcessorTest`: profilsiz, `prod` ve `test` |
| `--spring.profiles.active=prd` (canlı) | servis açılmaz, `PLT-SYS-0003` |
