---
status: "proposed"
date: 2026-12-18
decision-makers: [proje ekibi]
---

# Ortam profilleri: `dev`, `test`, `prod`; profilsiz çalışma üretim kadar sıkı, profiller yalnızca gevşetir ya da daraltır

Önerildi; step-05.7'de uygulanıp ölçülünce kabul edilir.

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

## Önerilen Karar

**Üç ortam profili**, bugünkü ilkenin üstüne:

1. **Profilsiz = `prod` kadar sıkı.** JSON log, parola zorunlu, API belgesi kapalı. `prod` profili bunu açıkça seçer
   ve yalnızca daraltır (actuator yalnızca `health`, `info`).
2. **`dev`**: geliştirici makinesi ve compose. Bugünkü `local`'in yeni adı; okunur log, compose parolaları, belge açık.
   `local` bir süre `spring.profiles.group.local=dev` ile çalışmaya devam eder, sonra kalkar.
3. **`test`**: ortak test ortamı (CI'daki imaj, smoke ve uçtan uca testler). JSON log, belge açık, parolalar ortamdan.
   Otomatik testler (JUnit) ortam profili kullanmaz: bağlantılarını Testcontainers verir.
4. Farkların anlamı platformda: mevcut ayar işlemcileri profilin adına göre varsayılan verir, en düşük öncelikte
   (servisin ayarı ve ortam değişkeni her zaman üstün). Servis yalnızca kendine özgü farkı `application-<profil>.yaml`'a
   yazar.
5. Sırlar: ortam değişkeni ya da `spring.config.import=optional:configtree:/run/secrets/` (konteynerde bağlanan
   dosyalar). Profil dosyasında sır yok; bir mimari test `application-*.yaml`'da parola ve gizli anahtar arar.
6. Bilinmeyen profil adı (`prd`, `production`) servisi başlatmaz: platform bilinen adları denetler, yazım hatası
   sessizce profilsiz çalışmaz.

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
* Kötü: `local` → `dev` geçişi `bootRun`, compose ve belgelerde ad değişikliği; geçiş süresince iki ad.
* Kötü: profil sayısı arttıkça işlemcilerin dalları artar; her profil için bağlam testi gerekir.

## Doğrulama

step-05.7'de ölçülecek. Önerilen deneyler:

* Her profil için `ApplicationContextRunner`: log biçimi, belge açık mı, parola zorunlu mu, actuator uçları.
* Profilsiz ve parolasız başlatma hata verir; `dev`'de compose parolasıyla başlar.
* `prod`'da `/v3/api-docs` ve `/swagger-ui.html` 404.
* Kır ve gör: profil dosyasına bir parola yazılır → mimari test düşer; `prd` profiliyle başlatılır → servis açılmaz.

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
  <https://docs.spring.io/spring-boot/reference/features/external-config.html>
* The Twelve-Factor App, yapılandırma: <https://12factor.net/config>
* Spring Cloud Config: <https://docs.spring.io/spring-cloud-config/reference/>
* İlgili: ADR-0015 (API belgesi), ADR-0018 (JSON log), ADR-0022 (PostgreSQL), ADR-0029 (Redis); issue #6
  (belge üretimde kapalı), step-05.9 (konteyner imajı).
