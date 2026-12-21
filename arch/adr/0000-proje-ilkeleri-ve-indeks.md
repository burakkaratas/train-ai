---
status: "accepted"
date: 2026-12-17
decision-makers: [proje ekibi]
---

# Proje ilkeleri ve ADR indeksi

## Bağlam ve Problem

Her ADR tek bir kararı anlatır. Bazı kararlar ise bütün adımlara yayılır: sistemin ne olduğu, hangi sözcüklerin
kullanıldığı, bir özelliğin nereye konduğu, bir adımın nasıl bittiği. Bunlar ayrı ADR'lere dağılmıştı ya da hiç
yazılmamıştı. Yeni bir adıma başlayan kişi hepsini tek yerde görmeli. ADR'lerin indeksi de burada durur: proje ilkelerinden
her ADR'ye buradan gidilir.

## Karar

Aşağıdaki ilkeler bütün adımlar için geçerlidir. Bir ilke değişirse bu belge güncellenir ve değişikliği getiren ADR
bağlanır.

### Sistem

* **Genel bir rezervasyon sistemi.** Bilet sistemi olarak başladı; 2026-12-17'den beri her şey genel rezervasyona göre
  tasarlanır. Üç ayırma türü vardır: birim, adet, zaman aralığı ([ADR-0034](0034-genel-rezervasyon-modeli.md),
  [ADR-0035](0035-yeniden-adlandirma.md)).
* **Rezervasyon bir slot tutar.** Koltuk ve oda yalnızca örnektir; tutulan birimin genel adı **slot**. Kodda, belgede ve
  ADR başlıklarında koltuk yerine slot geçer (step-04.10, [ADR-0038](0038-slot-tutulan-birimin-adi.md)). Birim, adet ve
  aralık ayırma türleridir; üçü de slot tutar. Oda, salon, stüdyo birer **kaynaktır**
  (`Resource`); kaynağın adı değişmez. Kiralama koşulundaki zaman ızgarası **adım**dır (`increment`), slot değil
  ([ADR-0037](0037-dogrudan-aralik-tutmasi.md)).

### Kod

* **Her özellik bütün projelerde.** Yeni bir yetenek tek bir servise yazılmaz: build ayarı `build-logic`'e
  ([ADR-0007](0007-ortak-build-mantigi-build-logic-convention-plugin.md)), çalışma zamanı davranışı `platform-starter`'a,
  mimari kural `architecture-rules`'a ([ADR-0010](0010-hexagonal-paket-yapisi-ve-archunit.md)) girer. Gateway'in
  veritabanı yoktur; veritabanı ve Redis özellikleri dört veritabanlı servise gelir.
* **Servis olmayan her şey `infra/` altında.** Kökte servisler ve `platform-starter` durur; build-logic, architecture-rules,
  load-tests, sürüm kataloğu ve yerel ortam (compose, keycloak, postgres, redis) `infra/`'dadır
  ([ADR-0039](0039-altyapi-klasoru.md)).
* **Dil.** Belgeler, yorumlar ve hata mesajları Türkçe (İngilizce karşılığıyla); sınıf, metot, alan, tablo ve uç nokta
  adları İngilizce ([ADR-0017](0017-i18n-hata-mesajlari.md)).
* **Modern Java, adıyla.** Dilin ya da JDK'nın yeni bir olanağı bir işi daha açık ya da daha doğru yapıyorsa o
  kullanılır. Örnekler:
  * Loom: sanal thread'ler, Scoped Values, Structured Concurrency.
  * Amber: record, sealed tip, pattern matching, esnek kurucu gövdesi.
  * Stream Gatherers, Stable Values.

  Adımın rehberindeki "Java özellikleri" bölümü kullanılanları JEP numarasıyla ve neden orada olduğuyla yazar.
  Önizleme özellikleri de kullanılır (`--enable-preview`, build-logic'ten bütün projelere; [ADR-0065](0065-onizleme-ozellikleri-ve-modern-java.md), step-06.8). Value class'lar
  (Valhalla, JEP 401) JDK 28'de önizleme olarak gelir; o zamana kadar değer nesneleri kimliğe dayanmayan
  record'lardır (`==`, `synchronized`, kimlik hash'i yok).
* **Uygulanmış göç değişmez** ([ADR-0023](0023-sema-gocleri-flyway.md)); düzeltme yeni bir göçtür.
* **API sözleşmesi bilerek kırılır.** Kırıcı değişiklik oasdiff ile görünür, ADR'de gerekçesiyle yazılır
  ([ADR-0015](0015-api-belgesi-openapi-springdoc.md), [ADR-0020](0020-ci-github-actions.md)).

### Adımlar

* **Bir adım: bir tag, bir karar, bir ADR** ([ADR-0001](0001-mimari-kararlari-madr-ile-kaydet.md)). Alternatifler
  araştırılır, her biri kaynağıyla yazılır. Adımın rehberi `arch/steps/` altındadır, yol haritası
  [roadmap.md](../roadmap.md).
* **Çalıştırarak doğrula.** Her alıştırma gerçekten çalıştırılır; "kır ve gör" deneyleri kuralın neyi koruduğunu gösterir.
  Ölçümler ve deney sonuçları ADR'nin "Doğrulama" bölümüne yazılır.

## Sonuçlar

* İyi: projeye yeni gelen kişi ilkeleri ve bütün kararları tek bir belgeden bulur.
* İyi: ilke değişince tek yer güncellenir; ADR'ler kendi kararlarını anlatmaya devam eder.
* Kötü: indeks elle güncellenir; yeni ADR eklenince bu tablo da değişmelidir
  ([ADR-0001](0001-mimari-kararlari-madr-ile-kaydet.md)).

## Adlar

Proje bir bilet sistemi olarak başladı (`ticketing`, `event-service`, `ORGANIZER`, `EVT-`). step-04.7'de genel bir
rezervasyon sistemine göre yeniden adlandırıldı ([ADR-0035](0035-yeniden-adlandirma.md)). ADR'ler o adımda yeni adlarla
düzeltildi: bugünkü kodu anlatırlar. Bir ADR'nin yazıldığı günkü metni, kendi adımının tag'indedir:

```bash
git show step-01.15:arch/adr/0014-yetkilendirme-rol-ve-sahiplik.md
```

Eski ve yeni adların tablosu: [ADR-0034](0034-genel-rezervasyon-modeli.md) ve ADR-0035.

## Durumlar

`proposed` (önerildi) · `accepted` (kabul edildi) · `rejected` (reddedildi) · `deprecated` (geçerliliğini yitirdi) · `superseded` (yerini başka ADR aldı)

## İndeks

| No | Karar | Durum | Adım |
|---|---|---|---|
| [0000](0000-proje-ilkeleri-ve-indeks.md) | Proje ilkeleri ve ADR indeksi: genel rezervasyon sistemi, slot, her özellik bütün projelerde, dil, adım = tag + ADR, çalıştırarak doğrulama | accepted | step-04.9 |
| [0001](0001-mimari-kararlari-madr-ile-kaydet.md) | Mimari kararları MADR ile kaydet | accepted | step-01.1 |
| [0002](0002-build-araci-gradle-kotlin-dsl.md) | Build aracı olarak Gradle Kotlin DSL ve Gradle Wrapper kullan | accepted | step-01.2 |
| [0003](0003-java-25-ve-spring-boot-4-2.md) | Platform olarak Java 25 (LTS) ve Spring Boot 4.2 kullan, sanal thread'leri aç | accepted | step-01.3 |
| [0004](0004-surum-yonetimi-version-catalog-ve-bom.md) | Bağımlılık sürümlerini ortak bir version catalog ve Spring Boot BOM (platform) ile yönet | accepted | step-01.4 |
| [0005](0005-mikroservisler-monorepo-bagimsiz-build.md) | Sistemi bounded context'lere göre mikroservislere böl; tek depoda bağımsız Gradle build'leri olarak tut | accepted | step-01.5 |
| [0006](0006-test-stratejisi.md) | Integration ağırlıklı test stratejisi; JUnit 6, AssertJ, Mockito agent ve Gradle test suite'leri kullan | accepted | step-01.6 |
| [0007](0007-ortak-build-mantigi-build-logic-convention-plugin.md) | Servislerin ortak build mantığını `build-logic` included build'indeki convention plugin'lerde topla | accepted | step-01.8 |
| [0008](0008-kod-stili-spotless-ve-checkstyle.md) | Kod biçimini Spotless ve palantir-java-format ile otomatik uygula; formatlayıcının kapsamadığı kuralları küçük bir Checkstyle setiyle denetle | accepted | step-01.9 |
| [0009](0009-derleme-zamani-hata-analizi-error-prone-ve-nullaway.md) | Derleme sırasında Error Prone ile hata kalıplarını, NullAway ile JSpecify null güvenliğini denetle; uyarıları hata say | accepted | step-01.10 |
| [0010](0010-hexagonal-paket-yapisi-ve-archunit.md) | Servislerin içini hexagonal (ports & adapters) paketlere ayır; kuralları ortak bir ArchUnit kütüphanesiyle her serviste test et | accepted | step-01.11 |
| [0011](0011-rest-api-kurallari.md) | REST API'yi yolda sürümle (`/api/v1`), kimlikleri UUID v7 yap, durumu komut uç noktalarıyla değiştir ve listeleri cursor ile sayfala | accepted | step-01.12 |
| [0012](0012-kimlik-saglayici-keycloak-oidc.md) | Kimlik sağlayıcı olarak Keycloak (OIDC) kullan; yerelde Docker Compose ile, kendi PostgreSQL veritabanıyla ve repodaki realm dosyasından çalıştır | accepted | step-01.13 |
| [0013](0013-jwt-dogrulama-gateway-ve-her-servis.md) | JWT'yi hem gateway'de hem her serviste yerel olarak doğrula; güvenlik kurallarını tek bir platform-starter kütüphanesinden beş servise uygula | accepted | step-01.14 |
| [0014](0014-yetkilendirme-rol-ve-sahiplik.md) | Rolü uç noktada `@PreAuthorize` ile, sahipliği ve görünürlüğü domain'de denetle; her uç noktanın yetkisini ArchUnit ile zorunlu kıl | accepted | step-01.15 |
| [0015](0015-api-belgesi-openapi-springdoc.md) | API belgesini springdoc ile koddan üret; sözleşmeyi dosya olarak depoda tut ve farkı testle yakala; Swagger UI'dan Keycloak'a PKCE ile gir; gateway'de toplu UI; üretimde kapat | accepted | step-01.16 |
| [0016](0016-hata-modeli-problemdetail.md) | Hataları dört kodlu exception tipiyle fırlat, her yanıtı RFC 9457 ProblemDetail olarak platform-starter'dan yaz, traceId ekle | accepted | step-01.17 |
| [0017](0017-i18n-hata-mesajlari.md) | Hata yanıtını kullanıcının dilinde yaz: profil, Accept-Language, varsayılan; alan mesajları da aynı katalogdan, kısıt başına kodla | accepted | step-01.18 |
| [0018](0018-yapilandirilmis-json-loglama.md) | Logları ECS JSON yaz: Spring Boot'un yerleşik biçimi, yerelde okunur satır; satırda iz, hata kodu ve yalnızca kullanıcının UUID'si | accepted | step-01.19 |
| [0019](0019-test-kapsami-jacoco.md) | Test kapsamını JaCoCo ile ölç: unit ve IT birlikte, her projede satır ve dal %87 alt eşiği (step-05.14 öncesi %80 ve %70) | accepted | step-01.20, step-05.14 |
| [0020](0020-ci-github-actions.md) | CI: GitHub Actions'ta yedi build'in hepsi matrisle, action'lar SHA ile sabit; API sözleşmesinde kırıcı değişiklik PR'ı kırar | accepted | step-01.21 |
| [0021](0021-dependency-security.md) | Bağımlılık güvenliği: Dependabot haftalık ve gruplu; OWASP dependency-check her gün, GitHub bağımlılık grafiği ve PR incelemesi; CVSS 7+ kırar | accepted | step-01.22 |
| [0022](0022-postgresql-servis-basina-sema.md) | PostgreSQL: tek veritabanı, servis başına rol ve şema; bağlantı ayarları platform-starter'da, testlerde kendiliğinden Testcontainers | accepted | step-02.1 |
| [0023](0023-sema-gocleri-flyway.md) | Şema göçleri: Flyway, uygulama açılırken, şemanın sahibi rolüyle; uygulamanın rolü yalnızca veri | accepted | step-02.2 |
| [0024](0024-kalicilik-jpa-hibernate.md) | Kalıcılık: JPA (Hibernate 7) ve Spring Data JPA; domain'den ayrı entity, işlem sınırı use case | accepted | step-02.3 |
| [0025](0025-sorgular-plan-ve-sorgu-sayisi.md) | Sorgular: sorgu sayısı Hibernate istatistikleriyle, plan EXPLAIN (GENERIC_PLAN) ile testte sınanır | accepted | step-02.4 |
| [0026](0026-hata-katalogu-veritabani-katmani.md) | Hata kataloğu: veritabanı katmanı; platformun kendi migration'ı, yalnızca değişiklikler, yönetici API'si | accepted | step-02.5 |
| [0027](0027-hata-katalogu-onbellek.md) | Hata kataloğu: servis belleğinde önbellek; tablonun tamamı tek kopyada, arka planda yenileme, ölçümler | accepted | step-02.6 |
| [0028](0028-eszamanlilik-satir-kilidi-ve-surum.md) | Eşzamanlılık: değişiklik satırı kilitleyerek (`SELECT ... FOR UPDATE`), sürüm `@Version` ile; isteğe bağlı `ETag`/`If-Match`, yeniden deneme yok; mutasyon testi PIT ile CI'da | accepted | step-03 |
| [0029](0029-redis-servis-basina-acl.md) | Redis: tek sunucu (Redis 8.12), servis başına ACL kullanıcısı ve anahtar öneki; Lettuce; bellek dolunca anahtar atılmaz, kalıcılık yok | accepted | step-04.1 |
| [0030](0030-hata-katalogu-redis-l2-ve-pubsub.md) | Hata kataloğu: Redis'te paylaşılan kopya (L2), değişiklik pub/sub ile duyurulur; koşullu yazma sayaçla, L1 yenilemesi 5 dakika | accepted | step-04.2 |
| [0031](0031-salon-koltuk-ve-fiyat-modeli.md) | Slot modeli: salon ayrı aggregate, slotlar yayınlanınca `event_slot` satırı (tek `INSERT ... SELECT`), kapasite slot sayısından, fiyat bölüm başına; v1 bilerek kırıldı | accepted | step-04.3 |
| [0032](0032-koltuk-tutma-redis-ve-tablo-yedegi.md) | Slot tutma: Redis'te tek Lua betiğiyle hepsi ya da hiçbiri, tutmanın kimliği, listede `HELD`; Redis kapalıyken tabloya koşullu `UPDATE` | accepted | step-04.4 |
| [0033](0033-yuk-testi-gatling.md) | Yük testi: Gatling 3.16 (Java DSL) ayrı `load-tests` build'inde, çalışan servise karşı, gece ve elle; ilk koşular üç kusur buldu: bağlantı kuyruğu (`accept-count` 1000), Redis beklenirken tutulan veritabanı bağlantısı, Redis'siz açılmayan servis | accepted | step-04.5 |
| [0034](0034-genel-rezervasyon-modeli.md) | Genel rezervasyon modeli: üç ayırma türü (birim, adet, zaman aralığı) tek envanter servisinde; aralık çakışması PostgreSQL `EXCLUDE USING gist` ile; adlar genelleşir (`reservation`, `inventory-service`, `PROVIDER`) | accepted | step-04.6 |
| [0035](0035-yeniden-adlandirma.md) | Yeniden adlandırma: `reservation`, `inventory-service`, `PROVIDER`, `INV-`; tek mekanik değişiklik, davranış aynı; sütun `V5` ile, taşınan göçü CI tanır; ADR'ler yeni adlarla | accepted | step-04.7 |
| [0036](0036-kaynak-zaman-araligi-ve-cakisma.md) | Kaynak ve zaman aralığı: `Venue` → `Resource`, etkinliğin bitişi, kaynağın hazırlık süresi; tek doluluk tablosu ve `EXCLUDE USING gist` (`on conflict do nothing` → 409), `btree_gist` yöneticiden `extensions` şemasına; kaynak programı; v1 bilerek kırıldı | accepted | step-04.8 |
| [0037](0037-dogrudan-aralik-tutmasi.md) | Doğrudan aralık tutması: kaynakta isteğe bağlı kiralama koşulları (saatlik ücret, adım, en kısa ve en uzun süre), slotsuz kaynak; tutma etkinlikle aynı doluluk tablosunda ve kısıtta; süresi geçen tutma yazarken silinir, zamanlanmış iş temizler (platformda `@EnableScheduling`, ArchUnit: `adapter.in.scheduling`); tek süre ayarı `inventory.hold.ttl` | accepted | step-04.9 |
| [0038](0038-slot-tutulan-birimin-adi.md) | Slot: rezervasyonun tuttuğu birimin genel adı; koltuk yerine slot (kod, API, tablolar `V8`, Redis anahtarları, belgeler, ADR başlıkları), kaynak adı kalır; tek mekanik değişiklik | accepted | step-04.10 |
| [0039](0039-altyapi-klasoru.md) | Altyapı klasörü: build-logic, architecture-rules, load-tests, sürüm kataloğu, keycloak, postgres, redis ve compose `infra/` altında; compose `-f infra/compose.yaml`, sabit proje adı, CI matrisinde ad ve dizin ayrı | accepted | step-04.11 |
| [0040](0040-havuzdan-adet.md) | Havuzdan adet: ayakta bölüm (kapasite), etkinlikte havuz; tutma Redis'te sayaç ve sıralı küme (süresi geçen betikte düşülür), Redis kapalıyken `pool_hold` satırları ve havuz satırının kilidi; uç nokta bölümün yolunda | accepted | step-04.12 |
| [0041](0041-servisler-arasi-cagri.md) | Servisler arası çağrı: her servisin kendi token'ı (client credentials, Keycloak'ta servisin adıyla gizli istemci), hiyerarşi dışında `SERVICE` rolü, platformda HTTP Interface (token, zaman aşımı, karşı servisin hatası `ApiCallException` ve `RemoteError`, 502 `PLT-API-0002`); OpenFeign yok | accepted | step-05.1 |
| [0042](0042-satis-onayi.md) | Satış onayı: tutmanın altında komut (`POST .../holds/{holdId}/confirm`, üç türde), yalnızca `SERVICE`, gövdede `holderId`; tutmanın kimliği doğal idempotency anahtarı (tekrar aynı satışı döner); ortak `sale` tablosu ve türün izi (slot `SOLD`, havuzda `sold`, süresiz aralık); fiyat onay anında | accepted | step-05.2 |
| [0043](0043-uygulama-olaylari.md) | Uygulama olayları: Spring `ApplicationEventPublisher` use case'te doğrudan, dinleyici `adapter.in.event`'te `@TransactionalEventListener(AFTER_COMMIT)`; yalnızca kaybolması zarar vermeyen işler (iptalde Redis temizliği, reddedilen isteklerin logu); servisler arası güvence step-10 | accepted | step-05.3 |
| [0044](0044-zamanlanmis-isler-quartz-cluster.md) | Zamanlanmış işler: Quartz, JDBC JobStore ile cluster, her veritabanlı serviste platformdan; `qrtz_*` tabloları platformun Flyway göçüyle; iki iş türü (`ScheduledJobs`): tekrarlayan tek kopyada (misfire: sonrakini bekle), varlığa bağlı tek seferlik kalıcı tetik (misfire: hemen; kurtarmalı); booking süre aşımı, payment takılı ödeme, inventory ve platform temizlikleri; `@Scheduled` yalnızca kopya başına işe | accepted | step-05.6 |
| [0045](0045-ortam-profilleri.md) | Ortam profilleri: `dev`, `test`, `prod`; profilsiz çalışma `prod` kadar sıkı, `local` → `dev` bir kerede; bilinmeyen profil servisi açmaz; sırlar ortamdan ya da `/run/secrets`'tan, yapılandırmada sır yok (mimari kural) | accepted | step-05.7 |
| [0046](0046-rezervasyon.md) | Rezervasyon: müşteri inventory'de tutar, booking tutmanın adresiyle açar; teklif (tutan, fiyat, bitiş) inventory'nin `SERVICE` okuma uç noktasından, bilinen kodlar booking'in kararına çevrilir; `hold_id` tekil (`on conflict do nothing`), `EXPIRED` okurken; testte booking'in içinde sahte inventory | accepted | step-05.4 |
| [0047](0047-odeme-ve-idempotency-key.md) | Ödeme: booking yönetir (`POST /bookings/{id}/payment`), önce para sonra satış, satış reddedilirse hemen iade (`FAILED`); para alan istek `Idempotency-Key` ister, anahtar ve sonucu platformun `idempotent_request` tablosunda (her şemada, 24 saat; aynı gövde tekrar, başka gövde 422, sürüyor 409, hata saklanmaz); payment'ta önce `PENDING` kayıt, rezervasyon başına tek etkin ödeme (kısmi indeks), sahte sağlayıcı bir portun arkasında | accepted | step-05.5 |
| [0048](0048-sozlesme-testi.md) | Servisler arası HTTP sözleşmesi: Stubborn Contract (Spring Cloud Contract'ın devamı), YAML; sözleşme üreticide, tüketicinin adıyla (`contracts/booking`), tüketicinin okuduğu alanlar ve çevirdiği hata kodları; üreticide `@WebMvcTest` taban sınıf, tüketicide gerçek HTTP istemcisi WireMock stub'ına karşı; tüketici depo içinden okur (sınıf yoluna kopya, stub jar'ı yok); her serviste `contractTest`, ayrı sınıf yolu, CI'da Docker'sız aşama | accepted | step-05.8 |
| [0049](0049-konteyner-imaji-trivy-smoke.md) | Konteyner imajı: `bootBuildImage` ve Paketo; builder ve run image (tiny, kabuksuz) sürümü sabit, root değil, health-checker; Trivy 0.77.0, trivy-action'ın commit SHA'sıyla (Mart 2026 tedarik zinciri olayı), kurallar depoda (`infra/trivy/`): imajda düzeltmesi olan CRITICAL açık ve sır, depoda K8s/Helm/Terraform/Dockerfile yanlış yapılandırması ve sır; smoke: compose'da beş imaj, `infra/smoke/smoke.sh` gateway üzerinden token → rezervasyon → ödeme | accepted | step-05.9 |
| [0050](0050-kubernetes-helm-kind.md) | Kubernetes: yerelde ve CI'da kind (1.36.4, bir kontrol iki işçi düğümü), dış imajlar host'tan `kind load`; Helm: library chart (`infra/helm/reservation-lib`: güvenlik ayarları, probe'lar, kapanış, PDB, HTTPRoute) + servis başına chart (`<servis>/helm`) + umbrella (ortam başına values); altyapı (PostgreSQL, Redis, Keycloak) kendi chart'ında, yalnızca dev ve test; giriş Gateway API + Envoy Gateway (NodePort, `externalTrafficPolicy: Cluster`); sırlar Secret'ta, `/run/secrets` dosya olarak; Keycloak'un iç adresi platformda (`reservation.keycloak.internal-uri`); kalite: `helm lint --strict`, kubeconform (imajdan), Trivy (depo + render edilmiş manifestler), kind'da smoke ve kesinti testi | accepted | step-05.10 |
| [0051](0051-readiness-isinmadan-sonra.md) | Readiness ısınmadan sonra: platformda `ReadinessWarmup` (`ApplicationRunner`, readiness `ACCEPTING_TRAFFIC`'ten önce), servisin kendi token'ı ve kendi readiness ucuna üç istek; sanal thread'de, süre sınırlı (`reservation.warmup.timeout`, 30 s), açılışı düşürmez; kapatılabilir (`reservation.warmup.enabled`); AOT önbelleği step-06.4'te | accepted | step-05.10 |
| [0052](0052-postgres-indeksler-ve-partition.md) | Veritabanı: `booking` aylık partition'larda, anahtar UUIDv7 kimlik, default partition yok; hold tekilliği bölünmemiş `booking_hold` tablosunda, tek ifadeyle yazılır; partition'ları platform açar (`MonthlyPartitions`, göçlerden sonra ve günlük Quartz işi, şema sahibi rolüyle, `ATTACH` ile); indeks göçleri `CREATE INDEX CONCURRENTLY`, kural ArchUnit'te; şema denetimi pg-index-health (`AbstractSchemaIT`); `pg_stat_statements` ve `auto_explain` | accepted | step-05.11 |
| [0053](0053-hata-modeli-tek-handler-acik-tipler.md) | Hata modeli: dış hatalar çıktıkları yerde açık tipe çevrilir; servis istemcisi `HttpExchangeAdapter` dekoratöründe (`TranslatingExchangeAdapter`: ulaşılamadı `PLT-API-0001`, okunamayan yanıt yeni `PLT-API-0003`, hata durumu `PLT-API-0002`), gateway `ProxyExchange` dekoratöründe, veritabanı eşzamanlılık hatası transaction'ın dışındaki advisor'da (`ConcurrencyTranslation`, 409 `PLT-BUS-0003`); tek hata işleyicisi yalnızca açık tipleri tanır, `ConcurrencyExceptionHandler` silindi; üç ArchUnit kuralı. ADR-0016'nın `ResourceAccessException` bağını ve ADR-0028'in handler kısmını günceller | accepted | step-05.12 |
| [0054](0054-terraform-kind-kurulum-kod-olarak.md) | Kurulum kod olarak: yerel ve CI cluster'ını Terraform 1.17.3 kurar (`infra/terraform/kind`; `up.sh`, `down.sh`, `secrets.sh` silindi); `tehcyx/kind` sağlayıcısı cluster'ı ve imaj yüklemelerini, Helm sağlayıcısı release'leri yapar, kind'ın Gateway'i chart oldu; sırlar write-only (`data_wo`, `secrets_revision`); state yerelde ve geçici; kilit dosyası Linux ve Windows hash'leriyle, `init -lockfile=readonly`; `terraform test` sahte sağlayıcılarla, tflint; CI'da plan iş özetinde, apply, smoke, kesinti, destroy; GitHub'ın kendi ayarları değerlendirildi, uygulanmadı | accepted | step-05.13 |
| [0055](0055-sonarqube-cloud-kalite-kapisi.md) | Kod kalitesi: SonarQube Cloud, tek proje (`sonar-project.properties`, depo kökünden SonarScanner CLI); CI'da `sonar` işi build'den önce, kapı düşerse build başlamaz; kapı CI'da (`infra/sonar/quality-gate.sh`, ücretsiz planda Sonar'da özel kapı yok): açık Medium, High ya da Blocker bulgu > 0 kırar, ana dalda bütün kod, PR'da PR'ın kodu; Sonar way de çalışır; kapsam ve mutasyon Sonar'a gönderilmez; otomatik analizin 15 ve ilk CI analizinin 12 bulgusu temizlendi, istisnalar depoda (`@SuppressWarnings`, `sonar.issue.ignore.multicriteria`), Gradle lock dosyası bulgusu step-05.16'ya kadar istisna; build işinde her denetim ayrı adım (`compileAll`, `codeStyle`, `architectureTest`, ...); image, smoke, kind ve PR denetimleri de tek CI iş akışında ve kapıdan sonra (imaj build'lerden sonra), PR'da PR analizi (`sonar.java.skipUnchanged`), grafik (`workflow_run`) ve OpenAPI (etiket) ayrı | accepted | step-05.14 |
| [0056](0056-izler-opentelemetry-collector-lgtm.md) | İzler: Spring Boot'un OpenTelemetry starter'ı (Micrometer Observation, OTel SDK'sı, OTLP), ajan yok; servis → tek OpenTelemetry Collector (contrib 0.167.0, `infra/otel/collector.yaml`, CI'da `validate`) → Grafana LGTM 0.44.0 (Tempo), compose ve kind; adres `OTEL_EXPORTER_OTLP_ENDPOINT`, metrik ve log dışa aktarımı kapalı (step-06.4, step-06.2); örnekleme ebeveyne göre, `dev`/`test` 1.0, `prod` 0.1 (Helm values ezebilir); JDBC span'leri datasource-micrometer 2.3.1 (OTel kuralları, sorgu metni temizlenmiş, parametre yok), Redis span'leri Lettuce'un gözleminden; `AbstractTracingIT` ve `AbstractDataTracingIT` (bellekte), yoklamalar ve ebeveynsiz sorgular iz değil (iki `ObservationPredicate`); smoke'ta iz Tempo'nun API'sinden, compose ve kind | superseded by 0061 | step-06.1 |
| [0057](0057-saglayici-kimligi-kaynakta.md) | Sağlayıcı kimliği kaynakta (raporlamanın güvenlik anahtarı `provider_id = sub`): inventory'nin teklifi `providerId` taşır (slot ve adette etkinliğin sağlayıcısı, aralıkta kaynağın sahibi), booking rezervasyona yazar ve ödeme isteğiyle payment'a iletir; genişlet, doldur, daralt: sütunlar boş olabilir, booking'in tekrarlayan işi eski satırları inventory'nin `GET /events/{id}`, `GET /resources/{id}` uçlarından (SERVICE) doldurur, önce ödemelere (`POST /payments/provider-assignments`, geçiş uç noktası, `deprecated`) sonra rezervasyona yazar, yalnızca kapanmış rezervasyonlar; teklifte alan yoksa rezervasyon yine açılır (dağıtım sırası serbest); `NOT NULL` ve geçiş kodunun kaldırılması step-08.2'de; ad her serviste `provider_id` (payment'ta ödeme sağlayıcısıyla ayrımı yazılı) | accepted | step-05.15 |
| [0058](0058-bagimlilik-kilitleme.md) | Bağımlılık kilitleme: build-logic'teki `reservation.dependency-locking` (`lockAllConfigurations()`, `LockMode.STRICT`) sekiz build'de, build-logic'in kendi sınıf yolu da kilitli; her build'in kökünde `gradle.lockfile`; güncelleme `./gradlew dependencies --write-locks`, kökten `lockAll` (dokuz kilit birden); Dependabot lock dosyalarını dizin dizin günceller (build-logic dizini eklendi; katalog ortak olduğu için tek dizinlik PR #48 yetmedi, grup PR'ı beklenir); doğrulama metadata'sı (`verification-metadata.xml`) Dependabot desteklemediği için yok; Sonar'ın `text:S8569` istisnası yalnızca kök `build.gradle.kts`'ye daraldı (kök composite build'in yapılandırması yok) | accepted | step-05.16 |
| [0059](0059-log-tasima-stdout-collector-loki.md) | Log taşıma: servisler stdout'a ECS JSON yazmaya devam eder (ADR-0018), compose her konteyneri Docker `json-file` sürücüsüyle açar (compose servis adı satırda), step-06.1'in Collector'ı dosyayı `file_log` alıcısıyla okur (`container` operatörü zarfı açar, `json_parser` ECS'yi, `trace_parser` `trace.id`/`span.id`'yi TraceId/SpanId yapar, `log.level` severity, `message` gövde, `service.name` ve `log.type` resource), `redaction` kart/IBAN/e-posta/Bearer maskeler (logs için alpha, CI'da `redaction-test.sh`), OTLP ile LGTM'e (Loki); Loki'de üç etiket (`service_name`, `deployment_environment_name`, `log_type`), gerisi structured metadata; saklama 14 gün, güvenlik akışı 30 gün; Grafana'ya Keycloak OIDC ile yalnızca ADMIN (anonim kapalı), logdan ize bağlantı, "hatalar" panosu; ELK, OpenSearch, VictoriaLogs, ClickStack, doğrudan OTLP elendi | accepted | step-06.2 |
| [0060](0060-loglama-standardi.md) | Loglama standardı: seviye tablosu OpenTelemetry kuralıyla (ERROR yalnızca ele alınmamış 5xx, sınırda bir kez, exception `setCause` ile; beklenen 4xx DEBUG; WARN ele alınmış olağan dışı), mesaj sabit İngilizce şablon ve veri `addKeyValue` ile alanda, iş olayları `event.action` noktalı (`payment.charge`, `hold.purge`; `LogEvents`), güvenlik olayları OWASP adlarıyla (`authz_fail`, `authn_login_fail`; `SecurityEvent`, WARN), log türü SLF4J Marker → ECS `tags` (`security`, `access`; Collector `log_type`'ı buradan türetir), alan sözlüğü ve yasak alanlara üç kat (kod: `StructuredLoggingIT` yasak anahtar ve değer kalıbı; biçimleyici: `SensitiveKeysJsonMembersCustomizer` `****`; Collector), gateway'de istek başına erişim satırı (`AccessLogFilter`), denetim kaydı log değil; build: `errorprone-slf4j` (fluent API dışarıda), ArchUnit `NO_STANDARD_STREAMS` ve `LOGGING_GOES_THROUGH_SLF4J`, her satır JSON Schema 2020-12'ye karşı (`networknt` 3.0.9); prod'da `loggers` ucu açılmaz | accepted | step-06.3 |
| [0061](0061-opentelemetry-sdk-micrometer-kaldirma.md) | Gözlemlenebilirlik tek API ile: Micrometer projeden çıkar (build-logic dışlar; `micrometer-observation` Spring Framework 7'nin zorunlu bağımlılığı olarak noop kalır), ArchUnit `NO_MICROMETER`; izler OpenTelemetry SDK'sı (Boot'un `spring-boot-opentelemetry` modülü) ve kütüphane enstrümantasyonuyla (2.34.0-alpha BOM: Spring MVC filtresi, `RestClient` interceptor'ı, JDBC `DataSource` sarmalayıcısı, Lettuce, Quartz) platformda elle bağlanır, ajan ve topluluk starter'ı yok; `ReservationSampler` ebeveyne göre oran + kök kuralları (yoklama ve ebeveynsiz sorgu iz değil; Quartz işleri izde); `trace.id` MDC'ye `ContextStorage` sarmalayıcısıyla, `traceId` `Span.current()`'tan; exporter'sız sağlayıcıyı noop'a düşmekten `TraceIdOnlySpanProcessor` korur; metrikler step-06.5'te aynı SDK'dan (ADR-0062). ADR-0056'nın yerini alır (Collector, LGTM ve örnekleme kararları sürer) | accepted | step-06.4 |
| [0062](0062-metrikler-opentelemetry-otlp-prometheus.md) | Metrikler OpenTelemetry SDK'sından (`SdkMeterProvider`, Micrometer yok) ve OTLP ile itilir: `PeriodicMetricReader` 15 s, aynı Collector'ın `metrics` pipeline'ı → LGTM'in Prometheus'u (OTLP alıcısı); scrape, `/actuator/prometheus` ve ayrı yönetim portu yok; servis kaybı `target_info` yaşı ve `absent()` kurallarıyla. Platformda `ReservationMetricsAutoConfiguration`: JVM (`runtime-telemetry`), HTTP sunucu/istemci ve JDBC enstrümantasyonun kendi metrikleri, HikariCP (`HikariTelemetry`, havuz açılmadan), Quartz `reservation.job.duration`, Logback `reservation.log.events`, önbellek `reservation.cache.*`; tek joker `View` yasak öznitelik anahtarını düşürür (`MetricAttributes`), `CardinalityLimitSelector` 2000; exemplar `traceBased`; kaynakta `service.instance.id`. İş sayaçları `Meter` API'siyle (`reservation.holds`, `.bookings`, `.payments`); adlar anlam sözleşmesinden, Prometheus çevirisi (`_seconds_bucket`, `_total`) belgelendi. `infra/lgtm/prometheus.yaml` + kurallar (CI'da promtool), dört Grafana panosu kod olarak, Helm ConfigMap, smoke | accepted | step-06.5 |
| [0063](0063-apm-grafana-yigini-servis-grafigi-profiller.md) | APM Grafana yığınıyla, SigNoz kurulmaz (masa başı karşılaştırma: açık çekirdek `ee/`, ClickHouse, ADR-0059 elemesi): Tempo metrics-generator'ın servis grafiği ve span metrikleri (imajda açıktı, altyapı düğümleri dahil; Tempo override'ı denendi, fark yok, kaldırıldı), `servis-haritasi` panosu (node graph, kenar tablosu, uç nokta RED, altyapı p99), Grafana veri kaynakları dosyası (Tempo → Pyroscope `tracesToProfiles`), iz tabanlı kurallar `DependencyErrorRate` ve `SlowDependency` (kenar başına), Traces Drilldown; sürekli profil Pyroscope Java SDK'sıyla programatik (`ReservationProfilingAutoConfiguration`: `PYROSCOPE_SERVER_ADDRESS` varsa `PyroscopeAgent.start`, `-javaagent` yok, JFR itimer+alloc+lock, kök span işlemcisi; Linux/macOS dışında uyarı), adres compose.apps ve Helm `global.profiling.serverAddress`; profil Collector'dan geçmeyen tek sinyal (OTel profil sinyali kararlı olunca taşınır); `tempo -config.verify` CI'da, smoke servis grafiği kenarı ve Pyroscope profili | accepted | step-06.6 |
| [0064](0064-kubernetes-kaynaklari-jvm-bellek-dagilimi.md) | Kubernetes kaynakları ve JVM'in bellek dağılımı, kind'da yük altında ölçülerek: bellek isteği sınıra eşit, CPU sınırı yok (500m kotada JVM tek işlemci gördü, açılış 1,5 kat, yük altında liveness düştü; `-XX:ActiveProcessorCount` verilmez), ortam başına `global.resources` (test/dev 250m ve 768Mi, prod örnek 1Gi), `startupProbe` 60 × 5 s; Paketo memory calculator kalır (kapatılamaz, `MaxRAMPercentage` ile çelişir), girdileri ölçüme göre: `BPL_JVM_THREAD_COUNT=50` chart `global.env` ve compose'tan (platform thread en çok 35; Spring Boot buildpack'inin `.default`'u imajdaki `BPE_DEFAULT`'u ezer), imajda `BPL_JVM_CLASS_ADJUSTMENT=120%` (metaspace 143/150 MB'a dayanmıştı), `-XX:ReservedCodeCacheSize=96M` (en çok 29 MB kullanıldı) → heap 124 MB'tan 434 MB'a; Helm `global.env` ezer; PostgreSQL `max_connections=200` ve bağlantı bütçesi formülü (rolling update'te 100 doldu); JVM panosuna committed/sınır ve thread panelleri; ölçüm el kitabında | accepted | step-06.7 |
| [0065](0065-onizleme-ozellikleri-ve-modern-java.md) | Önizleme özellikleri ve modern Java: `--enable-preview` build-logic'ten bütün JVM'lere (derleme `-Xlint:all,-preview`, test, bootRun, Gatling, PIT, imaj); Structured Concurrency (JEP 505) ısınmanın süre sınırında ve backfill'in paralel sağlayıcı sorgusunda (`Gatherers.windowFixed` pencereleri, biri düşünce kardeşler iptal); Scoped Value `RequestScope.USER_ID` filtrede bağlanır (alt görevlere miras, MDC kalır); Stable Value tembel JDBC enstrümantasyonu; ilkel pattern Redis betik sonucunda; Valhalla'ya hazırlık: Error Prone `ReferenceEquality` ERROR + ArchUnit kimlik kuralı; pinning JFR'lı IT; JEP 513/511/512 uygulanmadı (aday yok, palantir `import module` ayrıştıramıyor); ADR-0003'ün önizleme yasağı kalktı | proposed | step-06.8 |
