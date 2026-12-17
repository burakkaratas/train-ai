---
status: "accepted"
date: 2026-12-14
decision-makers: [proje ekibi]
---

# Rolü uç noktada `@PreAuthorize` ile, sahipliği ve görünürlüğü domain'de denetle; her uç noktanın yetkisini ArchUnit ile zorunlu kıl

## Bağlam ve Problem

step-01.14'ten beri her istek geçerli bir JWT taşıyor, ama token'ı olan herkes her şeyi yapabiliyor: müşteri `ayse`
etkinlik oluşturabiliyor, sağlayıcı `zeynep` başka bir sağlayıcının etkinliğini iptal edebiliyor. Bu, OWASP API
Security Top 10'un birinci maddesidir: **Broken Object Level Authorization (BOLA)**. OWASP Top 10:2025'te de
"Broken Access Control" birinci sırada.

Token iki bilgi taşıyor: kullanıcının kimliği (`sub`) ve realm rolleri (`realm_access.roles`). Sorular:

1. **Rol nerede denetlenecek?** URL kurallarında mı, metot üzerinde mi, dış bir politika motorunda mı?
2. **Sahiplik ("bu etkinlik onun mu?") nerede denetlenecek?** Bu kural veriye bağlıdır; rol tek başına yetmez.
3. **Başkasının taslağını kim görebilir?** Görmemesi gereken birine 403 mü, 404 mü dönülecek?
4. **Rol hiyerarşisi** olacak mı?
5. **Yetkisi unutulmuş bir uç nokta** nasıl önlenecek? Kural beş serviste de geçerli olmalı.

## Karar Etkenleri

* **Varsayılan reddet:** OWASP'ın ilk önerisi. Yetkisi yazılmamış bir uç nokta açık kalmamalı.
* **Sahiplik atlanamamalı:** Kural hangi kapıdan gelinirse gelinsin (REST, ileride Kafka tüketicisi) çalışmalı.
* **Domain çerçeveden bağımsız kalmalı** (ADR-0010): Spring Security sınıfları domain'e girmemeli.
* **Tek yerde, beş serviste:** Rol çevirisi, hiyerarşi ve `@PreAuthorize` desteği her servise aynı gelmeli.
* **Okunabilirlik:** Bir uç noktaya bakan, kimin girebildiğini aynı yerde görmeli.

## Değerlendirilen Seçenekler

Rol denetimi:

* URL kuralları (`requestMatchers("/api/v1/events/**").hasRole(...)`)
* **Metot güvenliği (`@PreAuthorize`)**
* Dış politika motoru (OPA, Cerbos)
* Keycloak Authorization Services (UMA)

Sahiplik denetimi:

* **Domain'de (`Event.isManagedBy`)**
* `@PreAuthorize`/`@PostAuthorize` ifadesinde (`hasPermission`, `PermissionEvaluator`)
* Spring Security ACL
* İlişki tabanlı yetkilendirme sistemi (OpenFGA, Zanzibar modeli)

Görmemesi gereken kaynak:

* **Görünmeyen (başkasının taslağı) → 404; görünen ama yönetilemeyen → 403**
* Her zaman 403
* Her zaman 404

Rol hiyerarşisi:

* **`ADMIN > PROVIDER > CUSTOMER`**
* Hiyerarşi yok

Unutulmuş yetkiyi önleme:

* **ArchUnit kuralı: her uç nokta metodu `@PreAuthorize` taşır**
* Sınıf düzeyinde `@PreAuthorize`
* Kod gözden geçirmeye güvenmek

## Karar

Seçilen seçenekler:

* **Rol denetimi:** Uç nokta metodunda `@PreAuthorize`.
* **Sahiplik ve taslak görünürlüğü:** Domain'de.
* **Erişilemeyen kaynak:** Kullanıcının göremediği kaynak 404, görüp yönetemediği kaynak 403 döner.
* **Rol hiyerarşisi:** `ADMIN > PROVIDER > CUSTOMER`.
* **Unutulmuş yetkiyi önleme:** Ortak bir ArchUnit kuralı, her REST metodunda `@PreAuthorize` olmasını zorunlu kılar.

### Ne nerede?

```
istek ─▶ güvenlik zinciri (platform-starter)
          JWT geçerli mi?                         hayır → 401
       ─▶ @PreAuthorize (controller metodu)
          rol yeterli mi? (hiyerarşiyle)          hayır → 403  insufficient_scope
       ─▶ uygulama servisi
          kullanıcı bu etkinliği görebilir mi?    hayır → 404  (başkasının taslağı)
       ─▶ domain komutu (Event.cancel)
          kullanıcı bu etkinliği yönetebilir mi?  hayır → 403  SecurityException (geçici)
```

| Parça | Yer | Görevi |
|---|---|---|
| `KeycloakRealmRoleConverter` | platform-starter | `realm_access.roles` → `ROLE_CUSTOMER`, `ROLE_PROVIDER`, `ROLE_ADMIN`; Keycloak'ın iç rolleri (`offline_access`, `default-roles-reservation`) alınmaz |
| `RoleHierarchy` bean'i | platform-starter | `ADMIN > PROVIDER > CUSTOMER` |
| `@EnableMethodSecurity` | platform-starter | `@PreAuthorize` her serviste çalışır |
| `AuthenticatedUser` | platform-starter | Controller parametresi: `id` (`sub`), `username`, `roles`, `isAdmin()`. Servis `Jwt`'yi ve claim adlarını bilmez |
| `ENDPOINTS_DECLARE_AUTHORIZATION` | architecture-rules | `@RestController` içindeki her `@*Mapping` metodu `@PreAuthorize` taşır |
| `Requester`, `ProviderId` | inventory-service domain | Domain'in kullanıcı kavramı: kim, ve yönetici mi? |
| `Event.isManagedBy`, `isVisibleTo` | inventory-service domain | Sahiplik ve taslak görünürlüğü kuralları |

inventory-service'in uç noktaları:

| Uç nokta | Rol | Sahiplik |
|---|---|---|
| `GET /events`, `GET /events/{id}` | `CUSTOMER` (hiyerarşiyle herkes) | Taslağı sadece sahibi ve ADMIN görür |
| `POST /events` | `PROVIDER` | Sahibi oluşturan kullanıcı olur (`providerId = sub`) |
| `POST /events/{id}/publish`, `/reschedule`, `/cancel` | `PROVIDER` | Sadece sahibi; ADMIN muaf |
| `GET /internal/thread-info` | `ADMIN` | — |

### Sonuçlar

* İyi, çünkü yetkisi unutulmuş bir uç nokta hangi serviste olursa olsun build'i kırar. Kural ilk çalıştığında
  inventory-service'teki 7 uç noktayı bulup listeledi.
* İyi, çünkü sahiplik domain'de: ileride bir Kafka tüketicisi veya başka bir adapter aynı komutu çağırırsa kural yine
  çalışır. Domain testleri bunu Spring'siz, milisaniyede doğrular.
* İyi, çünkü sahiplik, durum kurallarından önce denetlenir: sahibi olmayan biri "zaten iptal edilmiş" gibi bir hata
  mesajından etkinliğin durumunu öğrenemez.
* İyi, çünkü görünürlük filtresi depoda, sayfalamadan önce uygulanır: başkasının taslakları sayfada yer kaplamaz, sayfalar
  dolu gelir.
* İyi, çünkü roller Keycloak'tan gelir; uygulamada kullanıcı-rol tablosu yoktur.
* Kötü, çünkü üç ret yanıtının biçimi farklı: rol 403'ü gövdesiz (`WWW-Authenticate: Bearer error="insufficient_scope"`),
  sahiplik 403'ü ProblemDetail, taslak 404'ü boş gövdeli. step-01.17'de tek biçime (ProblemDetail ve hata kodu)
  geçilecek.
* Kötü, çünkü sahiplik ihlali şimdilik JDK'nın `SecurityException`'ıyla bildiriliyor. step-01.17'deki dört tipten
  hangisine gireceği (ve 403 eşlemesi) ADR-0016'da kararlaştırılacak; mevcut öneri tabloda 403 yok.
  (Not, step-01.17: üç yanıt da artık ProblemDetail ve hata kodu taşıyor: `PLT-SEC-0002`, `INV-BUS-0004`,
  `INV-BUS-0001`. Sahiplik `BusinessException(Reason.ACCESS_DENIED)`, görünmeyen taslak
  `BusinessException(Reason.NOT_FOUND)`; 403/404 ayrımı korundu. Bkz. ADR-0016.)
* Kötü, çünkü görünürlük kuralı iki yerde yaşayacak: domain'de (`isVisibleTo`) ve step-02'de SQL'de
  (`WHERE status <> 'DRAFT' OR provider_id = :me`). İkisinin aynı kalması bir testle denetlenmeli.
* Kötü, çünkü rol değişikliği anında yansımaz: Keycloak'ta rolü alınan kullanıcının elindeki token `exp`'e kadar eski
  rolleri taşır (en fazla 5 dakika, ADR-0013).
* Nötr, çünkü `@PreAuthorize` ifadeleri metindir (`"hasRole('PROVIDER')"`); yazım hatası derlemede yakalanmaz, testte
  yakalanır. Spring Security'nin meta-anotasyon şablonlarıyla (`@IsProvider`) ileride tipli hâle getirilebilir.

### Doğrulama

Otomatik:

| Test | Ne kanıtlıyor |
|---|---|
| `RoleAuthorizationIT` (platform-starter) | Gerçek Keycloak: 3 kullanıcı × 3 alan, hiyerarşi dahil 9 senaryo; `AuthenticatedUser` token'dan dolar |
| `KeycloakRealmRoleConverterTest` | Bilinen roller çevrilir, Keycloak'ın iç rolleri ve bozuk claim yok sayılır |
| `SecurityBaselineIT` (her serviste) | `@EnableMethodSecurity` etkin, `ADMIN` hiyerarşide `PROVIDER` ve `CUSTOMER`'a ulaşır |
| `ArchitectureTest` (her serviste) | `ENDPOINTS_DECLARE_AUTHORIZATION` |
| `EventTest.Ownership` | Başka sağlayıcı yönetemez, ADMIN yönetir, sahiplik durumdan önce, taslak görünürlüğü |
| `EventServiceTest` | Başkasının taslağı 404, yayınlanmış ama başkasının etkinliği 403; liste görünürlüğe göre ve sayfalar dolu |
| `EventControllerWebTest` | Müşteri oluşturamaz (403); ADMIN, PROVIDER uç noktasına girer; kimlik token'dan domain'e geçer |
| `OwnershipIT` | Gerçek kullanıcılarla: zeynep orhan'ın taslağını göremez (404), yayınlanmışını iptal edemez (403), ada edebilir |

Canlı (gateway üzerinden, gerçek token'larla): ayse oluşturma 403; orhan 201 (`providerId` = orhan'ın `sub`'ı); zeynep
taslağı görme 404, yayınlama 404; orhan yayınlama 200; zeynep iptal 403 (ProblemDetail); ayse iptal 403
(`insufficient_scope`); ada iptal 200; thread-info orhan 403, ada 200.

## Seçeneklerin Artı ve Eksileri

### URL kuralları

* İyi, çünkü tüm kurallar tek bir yerde, güvenlik zincirindedir; controller yüklenmeden önce çalışır.
* Kötü, çünkü kural ile uç nokta ayrı dosyalardadır; yol değişince kural sessizce eşleşmeyi bırakabilir.
* Kötü, çünkü kurallar platform-starter'daki ortak zincirde değil, her serviste ayrı yazılmak zorunda kalırdı.

### Metot güvenliği (`@PreAuthorize`) (seçilen)

* İyi, çünkü kural metodun hemen üstündedir; ArchUnit ile varlığı denetlenebilir.
* İyi, çünkü SpEL ile token içeriğine de erişebilir (gerekirse).
* Kötü, çünkü ifade bir metindir, derleyici denetlemez.

### Dış politika motoru (OPA, Cerbos)

* İyi, çünkü politika koddan ayrıdır, dil bağımsızdır, merkezi denetim ve test araçları vardır.
* Kötü, çünkü her istekte bir ağ çağrısı veya yan servis gerekir; politika motoru sahiplik için kaynağın verisini
  (sağlayıcı kimliği) de bilmelidir. Üç rol ve tek sahiplik kuralı için fazla.

### Keycloak Authorization Services (UMA)

* İyi, çünkü kaynak, politika ve izinler Keycloak'ta tanımlanır; ince ayarlı yetkilendirme sunar.
* Kötü, çünkü her etkinliği Keycloak'a kaynak olarak kaydetmek gerekir; iş verisi iki yerde yaşar. Servisler Keycloak'a
  sıkı bağlanır.

### Sahiplik domain'de (seçilen)

* İyi, çünkü sahiplik bir iş kuralıdır ("sağlayıcı kendi etkinliğini yönetir"); diğer iş kurallarıyla aynı yerde, aynı
  şekilde test edilir.
* İyi, çünkü adapter'dan bağımsızdır, atlanamaz.
* Kötü, çünkü domain metotları bir `Requester` parametresi daha alır.

### `@PostAuthorize` / `hasPermission`

* İyi, çünkü kural yine anotasyonda görünür.
* Kötü, çünkü `@PostAuthorize` kontrolü metot çalıştıktan sonra yapar: bir komutta değişiklik zaten olmuş olur.
  `PermissionEvaluator` ise depoya erişip kaynağı ikinci kez yükler.

### Spring Security ACL

* İyi, çünkü nesne başına, kullanıcı başına izin listesi tutar (paylaşım, devretme).
* Kötü, çünkü kendi tablolarını ister; tek bir "sahibi" alanı için çok ağırdır.

### OpenFGA (Zanzibar modeli)

* İyi, çünkü ilişki tabanlıdır ("orhan, etkinlik 42'nin sahibidir", "ekip üyeleri düzenleyebilir"); büyük ölçekte
  tutarlıdır.
* Kötü, çünkü ilişkiler ayrı bir sistemde yaşar ve iş verisiyle senkron tutulmalıdır. Ekip ve paylaşım gibi bir ihtiyaç
  doğarsa yeniden değerlendirilir.

### Görünmeyene 404, görünene 403 (seçilen)

* İyi, çünkü RFC 9110 §15.5.4 bunu açıkça tanır: varlığı gizlemek isteyen sunucu 403 yerine 404 dönebilir. Başkasının
  taslağı, var olduğu bile bilinmemesi gereken bir kaynaktır.
* İyi, çünkü yayınlanmış etkinlik zaten herkese görünür; ona 404 dönmek yanıltıcı olurdu. 403 "senin değil" der.
* Kötü, çünkü aynı uç nokta duruma göre iki farklı ret kodu döner; istemci ikisini de işlemelidir.

### Her zaman 403

* Kötü, çünkü başkasının taslağının var olduğunu doğrular (kimlik tahminiyle taslak taraması).

### Her zaman 404

* İyi, çünkü en az bilgi verir (GitHub özel depolar için böyle yapar).
* Kötü, çünkü herkesin görebildiği bir etkinlik için "yok" demek hata ayıklamayı zorlaştırır.

### `ADMIN > PROVIDER > CUSTOMER` (seçilen)

* İyi, çünkü sağlayıcı bilet de alabilir; yönetici her uç noktaya girer. `@PreAuthorize` ifadeleri kısa kalır.
* Kötü, çünkü bir rolün gerçek gücü ifadeye bakarak değil, hiyerarşiye bakarak anlaşılır.

### Hiyerarşi yok

* İyi, çünkü her ifade tam olarak yazdığını yapar.
* Kötü, çünkü her uç noktada `hasAnyRole('PROVIDER', 'ADMIN')` gibi tekrarlar oluşur; Keycloak'ta kullanıcılara
  birden çok rol atamak gerekir.

### ArchUnit kuralı, metot düzeyinde (seçilen)

* İyi, çünkü build zamanında, her serviste, istisnasız çalışır.
* İyi, çünkü herkese açık bir uç nokta bile niyetini yazmak zorundadır (`isAuthenticated()`).
* Kötü, çünkü ifadenin doğru olduğunu değil, var olduğunu denetler; doğruluğu testler denetler.

### Sınıf düzeyinde `@PreAuthorize`

* İyi, çünkü daha az tekrar.
* Kötü, çünkü sonradan eklenen bir metot, sınıfın kuralını sessizce devralır; daha sıkı bir kural gerekiyorsa
  unutulabilir. Bu yüzden ArchUnit kuralı sınıf düzeyini kabul etmez.

## Ek Bilgiler

* **Rol çevirisi neden gerekli:** Spring varsayılan olarak yetkileri `scope`/`scp` claim'inden okur ve `SCOPE_` öneki
  ekler. Keycloak realm rollerini standart olmayan `realm_access.roles` claim'inde taşır. Çevirici olmadan
  `hasRole('PROVIDER')` hiçbir kullanıcıda doğru olmazdı.
* **Slice testlerinde `jwt()`:** MockMvc'nin `jwt()` yardımcısı uygulamanın çeviricisini kullanmaz. Token'a
  `realm_access.roles: [ADMIN]` koymak yetmez, istek 403 alır (denendi). Yetki `.authorities(...)` ile ayrıca verilir.
* **`insufficient_scope`:** Spring, rolü yetmeyen isteğe RFC 6750 §3.1'deki bu hata kodunu ve 403'ü döner.
* **Kimlik = `sub`:** `providerId` olarak kullanıcı adı değil, Keycloak'ın değişmez kullanıcı kimliği saklanır.
* **UUID v7 ve sabit saat:** Bir test, `Clock.fixed` altında üretilen kimliklerin sırasına güvendiği için kırıldı. Aynı
  milisaniyedeki UUID v7 kimliklerinin sırası rastgele bitlere bağlıdır (ADR-0011'deki not); test sıradan bağımsız
  yazıldı.
* **İlgili kararlar:** ADR-0012 (roller ve kullanıcılar), ADR-0013 (kimlik doğrulama, platform-starter), step-01.17 /
  ADR-0016 (ret yanıtlarının tek biçimi, sahiplik hatasının tipi), step-02 (görünürlüğün SQL karşılığı).
* Kaynaklar:
  * [OWASP API Security Top 10 2023: API1 Broken Object Level Authorization](https://owasp.org/API-Security/editions/2023/en/0xa1-broken-object-level-authorization/)
  * [OWASP Top 10:2025: A01 Broken Access Control](https://owasp.org/Top10/2025/A01_2025-Broken_Access_Control/)
  * [Spring Security: Method Security](https://docs.spring.io/spring-security/reference/servlet/authorization/method-security.html)
  * [Spring Security: Authorization Architecture (hiyerarşik roller)](https://docs.spring.io/spring-security/reference/servlet/authorization/architecture.html)
  * [Spring Security: Domain Object Security (ACLs)](https://docs.spring.io/spring-security/reference/servlet/authorization/acls.html)
  * [Spring Security: Resource Server JWT (yetki çıkarma)](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)
  * [Spring Security: Testing OAuth 2.0](https://docs.spring.io/spring-security/reference/servlet/test/mockmvc/oauth2.html)
  * [RFC 9110 §15.5.4: 403 Forbidden](https://www.rfc-editor.org/rfc/rfc9110#section-15.5.4)
  * [RFC 6750 §3.1: insufficient_scope](https://www.rfc-editor.org/rfc/rfc6750#section-3.1)
  * [GitHub REST API: 404 Not Found for an existing resource](https://docs.github.com/en/rest/using-the-rest-api/troubleshooting-the-rest-api)
  * [Open Policy Agent](https://www.openpolicyagent.org/docs/latest/)
  * [Cerbos](https://docs.cerbos.dev/cerbos/latest/)
  * [OpenFGA](https://openfga.dev/docs/fga)
  * [Zanzibar: Google's Consistent, Global Authorization System (USENIX ATC '19)](https://research.google/pubs/zanzibar-googles-consistent-global-authorization-system/)
  * [Keycloak: Authorization Services Guide](https://www.keycloak.org/docs/latest/authorization_services/index.html)
  * [ArchUnit User Guide](https://www.archunit.org/userguide/html/000_Index.html)

**Güncelleme (step-04.6, [ADR-0034](0034-genel-rezervasyon-modeli.md)):** rolün eski adı
`ORGANIZER`'dı (organizatör); step-04.7'de **`PROVIDER`** (sağlayıcı) oldu (ADR-0035): etkinlik düzenleyen de, otel
odası ya da toplantı odası kiraya veren de kaynağın sahibidir. Sahiplik kuralı aynı (`OrganizerId` → `ProviderId`).
