---
status: "accepted"
date: 2026-12-19
decision-makers: [proje ekibi]
---

# Readiness ısınmadan sonra: servis hazır sayılmadan önce kendi token'ını alır ve kendi readiness ucunu çağırır

## Bağlam ve Problem

step-05.10'da (ADR-0050) servisler Kubernetes'te readiness probe'uyla çalışıyor. Probe "uygulama açıldı, veritabanı
erişilebilir" der; "ilk isteğe hızlı yanıt verir" demez. CI'daki kind işinde smoke testinin rezervasyon isteği 502
döndü. booking'in inventory'den tutma okuması 2 saniyelik okuma süresini aştı (`Request cancelled`). inventory 4 saniye
önce açılmıştı (CI makinesinde on JVM birlikte, 100–127 saniyede). Yerelde aynı durum rollout'tan hemen sonra görüldü.
Kesinti testi bunu yakalamıyor: gateway'in okuma süresi 10 saniye.

İlk isteğin yavaşlığının bir kısmı tembel başlangıçlardan gelir:
- servis istemcisinin Keycloak'tan aldığı ilk token,
- token doğrulayıcının Keycloak'tan ilk kez indirdiği imza anahtarları (JWKS),
- veritabanı havuzunun ilk bağlantısı,
- Tomcat'in, filtre zincirinin ve JSON'un ilk kullanımı.

Kalan kısım JIT'in henüz derlemediği kod.

Kubernetes'e "bu kopya ısındı" nasıl söylenir?

## Karar Etkenleri

* Kopya, ilk isteği servisler arası sürelerin (2 saniye) içinde karşılayabilecek durumda trafik almalı. Rollout ve
  kesinti sonrasında da, yalnızca kurulumda değil.
* Her serviste aynı davranış, platformdan (ADR-0000: "her özellik bütün projelerde"); servis kod yazmaz.
* Keycloak kapalıyken servis yine açılır (ADR-0013). Isınma açılışı düşürmez ve readiness'ı sonsuza dek tutmaz.
* Sorun gizlenmez: süreler uzatılmaz, yeniden deneme eklenmez (o step-07'nin kararı).
* Ölçülebilir: ilk istek süresi, ısınmalı ve ısınmasız.

## Değerlendirilen Seçenekler

* Readiness'tan önce platformda ısınma (`ApplicationRunner`)
* Kurulumun sonunda ısınma isteği (`up.sh`)
* Test ortamında servis istemcisinin okuma süresini uzatmak
* JVM düzeyinde: Project Leyden AOT önbelleği (JEP 483, JEP 515), CRaC
* Yeniden deneme (Spring `@Retryable`, Resilience4j)

## Karar

Seçilen seçenek: "Readiness'tan önce platformda ısınma". Gerekçe: rollout ve kesintiden sonra açılan her kopyayı kapsayan
tek seçenek. Sorunu gizlemez, servis kodu gerektirmez.

1. **Ne zaman:** Spring Boot `ApplicationRunner`'ları web sunucusu açıldıktan sonra, `ApplicationReadyEvent`'ten ve
   readiness'ın `ACCEPTING_TRAFFIC` olmasından önce çalıştırır. Bu sırada liveness `CORRECT`; `startupProbe` geçer,
   readiness 503 döner, Kubernetes kopyaya trafik göndermez.
2. **Ne yapar** (`ReadinessWarmup`, platform-starter):
   * Servisin kendi token'ını alır (client credentials, ADR-0041).
   * O token'la kendi `/actuator/health/readiness` ucuna üç istek atar. Bu istekler Tomcat'i, güvenlik zincirini,
     token doğrulamasını (JWKS önbelleğe girer) ve veritabanı havuzunu ısıtır.
3. **Sınırlar:**
   * Süre `reservation.warmup.timeout` (varsayılan 30 saniye); dolunca ısınma bırakılır, kopya hazır sayılır.
   * Her adımın hatası yalnızca günlüğe yazılır (`INFO`).
   * İstek sayısı `reservation.warmup.requests`, varsayılan 3.
   * Kapatmak: `reservation.warmup.enabled=false`.
4. **Görünürlük:** tek satır günlük, ör. `Isınma bitti (1058 ms): token alındı, 3 istekten 3 yanıt`; sonuç
   `ReadinessWarmup.result()`'tan okunur. Testler ilk isteğin 503 aldığını denetler: ısınma readiness'tan önce çalıştı.

### Sonuçlar

* İyi: her yeni kopya (kurulum, rollout, silinen pod'un yerine açılan) hazır sayılmadan önce ilk token'ını almış,
  JWKS'yi indirmiş ve veritabanına bağlanmış olur.
* İyi: Keycloak'a bağımlılık açılışta görünür: token alınamazsa günlükte yazar, servis yine açılır.
* Kötü: readiness ısınma kadar gecikir. Ölçülen: Keycloak açıkken yaklaşık 1 saniye, kapalıyken 59 ms (testte).
* Kötü: JIT'i ısıtmaz. Birkaç istek derlemeyi tetiklemez; JVM'in kendisi step-06.4'ün konusu (Leyden, aşağıda).
* Nötr: kendi kendine atılan istekler erişim ve iz kayıtlarında görünür (`User-Agent: readiness-warmup`).

### Doğrulama

* `ReadinessWarmupIT`: gerçek Keycloak'la sonuç `token alındı, 3 istek, 3 yanıt, ilk durum 503`; sonra readiness
  200.
* `ReadinessWarmupWithoutKeycloakIT`: Keycloak'a ulaşılamazken token yok, istekler yine yanıtlı, servis hazır.
* `ReadinessWarmupTest`: takılan bir adım süresinde bırakılır.
* `AbstractSecurityBaselineIT.warmupRunsBeforeReadiness`: beş serviste de ısınma var ve readiness'tan önce çalıştı.
* kind, inventory'nin her rollout'undan hemen sonra smoke ve gateway üzerinden dört istek, üçer tur (step-05.10'un
  ölçümü):

  | Isınma | Smoke | İlk dört isteğin en uzunu |
  |---|---|---|
  | kapalı | 3 turda 1 geçti: bir 502 (`Request cancelled`), bir 500 | 2,6 s |
  | açık | 3 turda 3 geçti | 0,96 s |

* kind, ilk kurulum: on kopyanın ısınması 2,6–7,5 saniye (hepsinde "token alındı, 3 istekten 3 yanıt"); smoke 15
  saniyeden 8,6 saniyeye.
* CI'daki `kubernetes (kind)` işi: yeşil (`7127b8f`), soğuk kopyanın 502'si yok.

Ölçümün bulduğu: ısınmasız turlardaki 500, gövde okunurken dolan süreden. Spring onu `ResourceAccessException`
değil `RestClientException` olarak atar, handler tanımaz. Bu kararın konusu değil. Düzeltmesi (istemci hatası kaynağında
`ApiCallException`'a, ADR-0016'nın açık tipleri) step-05.12'de (#43).

## Seçeneklerin Artıları ve Eksileri

### Readiness'tan önce platformda ısınma

* İyi: Kubernetes'in standart sözleşmesi: hazır olmayan kopyaya trafik gitmez; rollout ve PDB bunu bekler.
* İyi: platformdan beş servise birden; kapatılabilir.
* Kötü: ısınmanın kapsamı sınırlı: servise özgü yollar (ör. bir sorgunun ilk çalışması) ısınmaz.

### Kurulumun sonunda ısınma isteği

`up.sh` servisler hazır olunca gateway üzerinden birkaç istek atar.

* İyi: en kısa değişiklik.
* Kötü: yalnızca kurulumu kapsar; rollout'ta ya da kesintide açılan kopya yine soğuk. Gateway'in arkasındaki
  servisler arası yolu (booking → inventory) tam ısıtmaz.

### Okuma süresini test ortamında uzatmak

* İyi: tek satır (`values-test.yaml`).
* Kötü: sorunu gizler; prod'daki 2 saniye bu yüzden hiç sınanmamış olur. Zaman aşımı sırası (ADR-0049) bozulur.

### Project Leyden AOT önbelleği, CRaC

* JEP 483 (JDK 24): sınıf yükleme ve bağlama bir eğitim çalıştırmasında AOT önbelleğine yazılır; açılış kısalır.
* JEP 515 (JDK 25): eğitimdeki metot profilleri de önbelleğe girer; JIT sıcak metotları baştan bilir.
* Spring Boot ve Paketo AOT önbelleğini destekliyor: Spring Boot'un eğitim çalıştırması `spring.context.exit=onRefresh`,
  Paketo'nun ayarı `BP_JVM_AOTCACHE_ENABLED`. Spring Boot 4.2 ve bu projenin Paketo sürümüyle denenmedi.
* İyi: açılışı ve JIT'in ısınmasını JVM düzeyinde kısaltır; uygulama kodu gerekmez.
* Kötü: ağa ve veritabanına bağlı tembel başlangıçları (token, JWKS, havuz) çözmez. Kubernetes'e "hazır" demenin
  yerini tutmaz.
* Kötü: eğitim imaj build'inde yapılır. `onRefresh`'te Flyway veritabanı ister; istek yolu eğitilmez.
* CRaC: çalışan bir JVM'in anlık görüntüsü. Açılışı ve ısınmayı birlikte çözer, ama Linux'ta CRIU ve özel bir JDK
  gerektirir. Görüntüde sırlar ve bağlantılar kalır; ayrı bir karar.
* Isınmanın yerine değil, yanına: step-06.4'te (#40) ölçümle.

### Yeniden deneme

* İyi: geçici hatalara karşı genel bir dayanıklılık.
* Kötü: soğuk kopyayı ısıtmaz; ilk istek yine yavaş, yalnızca tekrarlanır. Yazma çağrılarında idempotency ister.
  step-07'nin konusu.

## Ek Bilgiler

* Spring Boot, uygulamanın erişilebilirlik durumları (liveness, readiness):
  <https://docs.spring.io/spring-boot/reference/features/spring-application.html#features.spring-application.application-availability>
* Spring Boot, `ApplicationRunner` ve `CommandLineRunner`:
  <https://docs.spring.io/spring-boot/reference/features/spring-application.html#features.spring-application.command-line-runner>
* Kubernetes, liveness, readiness ve startup probe'ları:
  <https://kubernetes.io/docs/concepts/configuration/liveness-readiness-startup-probes/>
* JEP 483, Ahead-of-Time Class Loading & Linking: <https://openjdk.org/jeps/483>
* JEP 514, Ahead-of-Time Command-Line Ergonomics: <https://openjdk.org/jeps/514>
* JEP 515, Ahead-of-Time Method Profiling: <https://openjdk.org/jeps/515>
* Spring Boot, CDS ve AOT önbelleği: <https://docs.spring.io/spring-boot/reference/packaging/class-data-sharing.html>
* CRaC: <https://openjdk.org/projects/crac/>
* İlgili: ADR-0013 (Keycloak'tan bağımsız açılış), ADR-0041 (servis token'ı), ADR-0049 (zaman aşımı sırası),
  ADR-0050 (probe'lar).
* **Güncelleme (2026-12-20, [ADR-0065](0065-onizleme-ozellikleri-ve-modern-java.md)):** süre sınırı Structured Concurrency ile (JEP 505): ısınma bir
  `StructuredTaskScope`'un alt görevi, süre kapsamın ayarı (`withTimeout`); dolunca kapsam iptal edilir, alt görev
  kesilir, kapsam onun bitmesini bekler. Elle `Thread.ofVirtual().start` / `join(timeout)` / `interrupt` kalktı;
  davranış ve test aynı (`ReadinessWarmupTest`, kesilme de doğrulanır).
* **Güncelleme (2026-12-21, [ADR-0067](0067-leyden-aot-cache-imajda-egitim.md)):** AOT cache geldi, ısınma kalır: cache
  sınıf yükleme ve bağlamayı kısaltır, ilk isteğin yolunu ısıtmaz. Eğitim koşusunda (`training` profili) ısınma kapalıdır;
  context yenilenince JVM zaten çıkar. İkisinin birlikte etkisi kind'da ölçülür (step-06.11 karşılaştırması).

* **Güncelleme (2026-12-24, [ADR-0089](0089-backoffice-vaadin.md)):** ısınma kendi readiness ucunu uygulamanın yolunun altında çağırır
  (`server.servlet.context-path`; Actuator ayrı porttaysa `management.server.base-path`), Actuator'ın yolu
  `management.endpoints.web.base-path`'ten. Giriş kipinde servis token'ı istenmez: oradaki istemci yöneticisi
  kullanıcının isteğine bağlıdır, uç token'sız çağrılır.
