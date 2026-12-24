---
status: "accepted"
date: 2026-12-19
decision-makers: [proje ekibi]
---

# Dış hatalar çıktıkları yerde açık tipe çevrilir: servis istemcisi bir HTTP Interface dekoratöründe, gateway proxy'si bir ProxyExchange dekoratöründe, veritabanı eşzamanlılık hatası transaction sınırında; tek hata işleyicisi yalnızca açık tipleri tanır

## Bağlam ve Problem

ADR-0016 dört açık tip belirledi: `ValidationException` (400), `BusinessException(Reason)` (404/403/409/412/422),
`ApiCallException` (502) ve `SystemException` (500). Hata işleyicisi (`ReservationExceptionHandler`) bunları
`default`'suz bir `switch` ile işler. Ama zamanla dış kütüphanelerin tipleri için ayrı yöntemler birikti:

* `@ExceptionHandler(ResourceAccessException.class)` → 502 `PLT-API-0001` (ADR-0016'nın tablosu bu bağı yazar).
* Ayrı bir `@RestControllerAdvice`, `ConcurrencyExceptionHandler`: Spring'in `ConcurrencyFailureException`'ı →
  409 `PLT-BUS-0003` (ADR-0028).

Hangi Spring tipinin hangi açık tipe düştüğü handler'da örtük kaldı. Kapsanmayan bir yol genel `Exception` yöntemine
düşer: 500. İki yol bulundu (#43):

1. **Gövdesi geciken yanıt 500 dönüyordu.** step-05.10'un ölçümünde, ısınma kapalıyken inventory'nin rollout'undan
   hemen sonra bir tur 502 yerine 500 `PLT-SYS-0001` aldı. booking'in teklif okuması başlıkları aldı, gövdeyi okurken
   2 saniyelik süre doldu. Spring bunu `ResourceAccessException` olarak değil, gövdeyi çözemeyen bir
   `RestClientException` olarak atar. Zincir: `RestClientException` ← `HttpMessageNotReadableException` ←
   `JacksonIOException` ← `java.io.IOException: closed`.
2. **Süresi dolan rezervasyonun işi yeniden denenmiyordu.** Bu adımda yazılan test buldu. booking'in süre işi
   (Quartz, ADR-0044) inventory'ye ulaşamayınca kendini yeniden planlar: `catch (ApiCallException)`. Ama ulaşılamayan
   inventory `ApiCallException` değil, `ResourceAccessException` atıyordu. Handler'daki yöntem HTTP isteğinde
   işliyordu, işte işlemiyordu. İş düştü, tek seferlik tetik silindi, rezervasyon `PENDING_PAYMENT`'ta kaldı.

İkinci yol, çevirinin handler'da yapılmasının asıl sorununu gösteriyor. Handler yalnızca HTTP isteğinin sonunda
çalışır. Zamanlanmış iş, olay tüketicisi (step-08.2) ve servisin kendi kodu Spring'in tipini görür. Yazılan
`catch (ApiCallException)` hiçbir zaman tetiklenmez, derleyici de uyarmaz.

Soru: dış hatalar nerede açık tipe çevrilir? Handler'da ne kalır? Kural build'de nasıl tutulur?

## Karar Etkenleri

* Servis kodu, zamanlanmış iş ve hata işleyicisi aynı tipi görür. Çeviri HTTP isteğine bağlı olmaz.
* Kural platformdan gelir (ADR-0000): servisin istemcisini ya da transaction'ını yazan geliştirici bir şey eklemez.
* Kullanıcı için anlam doğru: bağımlı servise ulaşılamadı ya da zamanında yanıt vermedi → 502 (RFC 9110, 15.6.3).
  Karşı servis ayakta ama sözleşmeye uymayan yanıt verdi → yine 502, ama destek ekibi ikisini ayırabilmeli.
* Yanıt kullanıcıya iç ayrıntı sızdırmaz (adres, port, Spring'in mesajı).
* Kural build'de denetlenir, belgede kalmaz.
* step-07 (Resilience) yeniden denemeyi ve circuit breaker'ı açık tiplere bağlayacak: "ulaşılamadı"
  (`ApiCallException`, `remote() == null`) ile "karşı servis reddetti" (`remote() != null`) ayrı.

## Değerlendirilen Seçenekler

Servis istemcisinin hataları (HTTP Interface, ADR-0041):

* `HttpExchangeAdapter` dekoratörü, her HTTP Interface grubuna platformdan
* `ClientHttpRequestInterceptor` (RestClient'ın istek kesicisi)
* Her adaptörde `try/catch`
* Hata işleyicisinde Spring tipleri için yöntemler (bugünkü durum)
* `@HttpExchange` arayüzlerine Spring AOP

Okunamayan yanıt (bozuk JSON, beklenmeyen içerik türü):

* Ayrı kod, 502: `PLT-API-0003`
* Ulaşılamamakla aynı kod: `PLT-API-0001`
* Beklenmeyen hata: 500 `PLT-SYS-0001`

Veritabanının eşzamanlılık hatası (kilit alınamadı, sürüm tutmadı):

* Transaction sınırında bir advisor, transaction'ın dışında
* Hata işleyicisinde ayrı advice (bugünkü `ConcurrencyExceptionHandler`)
* Repository adaptörlerinde `try/catch`

Gateway'in proxy yolu (Spring Cloud Gateway Server MVC):

* `ProxyExchange` dekoratörü
* Rotalara bir `HandlerFilterFunction`
* Gateway'de hata işleyicisine yöntem

## Karar

Seçilenler:

* Servis istemcisi için **`HttpExchangeAdapter` dekoratörü**.
* Okunamayan yanıt için **ayrı kod, 502 `PLT-API-0003`**.
* Eşzamanlılık hatası için **transaction sınırında bir advisor**.
* Gateway için **`ProxyExchange` dekoratörü**.

Hata işleyicisi yalnızca açık tipleri tanır. Kural ArchUnit'te.

### 1. Servis istemcisi (platform-starter `client/TranslatingExchangeAdapter`)

Spring Framework 7'nin `HttpExchangeAdapterDecorator`'ı HTTP Interface'in bütün çağrı biçimlerini sarar:
`exchange`, `exchangeForHeaders`, `exchangeForBody`, `exchangeForBodilessEntity`, `exchangeForEntity`. Platform her
gruba bir dekoratör koyar (`ReservationServiceClientAutoConfiguration`):

```java
@Bean
RestClientHttpServiceGroupConfigurer reservationClientFailureConfigurer() {
    return groups -> groups.forEachProxyFactory((group, factory) ->
            factory.exchangeAdapterDecorator(adapter -> new TranslatingExchangeAdapter(adapter, group.name())));
}
```

Çeviri tek bir `switch`, sırası önemli (JEP 441, guard'lı pattern):

| Gelen | Açık tip | Kod |
|---|---|---|
| `ReservationException` (ör. `RemoteProblemHandler`'ın attığı) | olduğu gibi | — |
| `RestClientResponseException` (hata durumu `RemoteProblemHandler`'a uğramadan geldiyse) | `ApiCallException`, `RemoteError(grup, durum)` | `PLT-API-0002` |
| `ResourceAccessException` (tanımı gereği G/Ç hatası: bağlantı reddi, bağlanma ya da başlık süresi) | `ApiCallException`, `remote() == null` | `PLT-API-0001` |
| `RestClientException`, zincirinde `IOException` var (gövde okunurken süre doldu, bağlantı koptu) | `ApiCallException`, `remote() == null` | `PLT-API-0001` |
| `RestClientException`, zincirinde `IOException` yok (bozuk JSON, beklenmeyen içerik türü) | `ApiCallException`, `remote() == null` | `PLT-API-0003` |
| başka her şey | olduğu gibi | — |

Ayrım Jackson 3 sayesinde güvenilir. Jackson 3'ün ayrıştırma hataları artık `IOException` değil,
`RuntimeException` (`JacksonException`). Zincirde `IOException` varsa ağdan gelir (`JacksonIOException` yalnızca bir
G/Ç hatasını sarar). Ölçüm bunu doğruladı: gövdesi geciken uçta zincirin kökü `IOException`, bozuk JSON'da zincirde
`IOException` yok.

### 2. Okunamayan yanıt: `PLT-API-0003`

Karşı servis ayakta, yanıt verdi, ama yanıt sözleşmeye uymuyor. Kullanıcı için durum yine bağımlı servisin hatası:
502. Kod ayrı, çünkü iki durumun çaresi farklı:

* `PLT-API-0001`: geçici. Biraz sonra yeniden denenir. step-07'nin yeniden denemesi buna bakar.
* `PLT-API-0003`: kalıcı. Bir sözleşme hatası ya da sürüm uyuşmazlığı; yeniden denemek düzeltmez. Mesaj destek için
  traceId ister.

Katalog: `PLT-API-0003=Bağımlı bir servisin yanıtı okunamadı. Destek için traceId değerini iletin.` (TR ve EN).

### 3. Eşzamanlılık hatası (platform-starter `concurrency/ConcurrencyTranslation`)

`@Transactional` sınıf ya da metot, transaction advisor'ının dışından bir `MethodInterceptor` ile sarılır:

* `ConcurrencyFailureException` → `BusinessException(CONFLICT, PLT-BUS-0003)`, 409.
* Kapsanan iki kaynak (ADR-0028):
  * satır kilidi beklenen sürede alınamadı (`CannotAcquireLockException`, PostgreSQL `55P03`);
  * kilitsiz yazmada sürüm tutmadı (`ObjectOptimisticLockingFailureException`, `@Version`).
* Advisor altyapı rolünde (`@Role(ROLE_INFRASTRUCTURE)`). Spring'in kendi auto-proxy'si
  (`InfrastructureAdvisorAutoProxyCreator`) yalnızca altyapı advisor'larını uygular. Sırası
  `Ordered.LOWEST_PRECEDENCE - 100`; transaction advisor'ı `LOWEST_PRECEDENCE`'ta, yani içte kalır.
* Yer transaction'ın dışı, çünkü JPA'nın sürüm hatası çoğu zaman metot döndükten sonra, commit'te çıkar. Repository
  adaptöründe ya da metodun içinde yakalanamaz.
* Gateway'de `spring-tx` yok: auto-configuration devreye girmez.

`ConcurrencyExceptionHandler` silindi.

### 4. Gateway (api-gateway `TranslatingProxyExchange`)

Gateway'in proxy'si HTTP Interface değil; Spring Cloud Gateway Server MVC'nin `ProxyExchange`'i. Gateway zaten
kendi `ProxyExchange`'ini kuruyor (okuma süresi, ADR-0049). Artık onu bir dekoratörle sarıyor:

* Hata aynı `TranslatingExchangeAdapter.translate` ile çevrilir. Servis adı isteğin host'u.
* Arkadaki servise ulaşılamadı ya da servis okuma süresinde yanıt vermedi: 502 `PLT-API-0001`.
* Servisin kendi hata yanıtı (4xx, 5xx) çeviri değildir, olduğu gibi iletilir.
* Gövde istemciye akarken kopan bağlantı çevrilemez: başlıklar gitmiştir.

### 5. Tek hata işleyicisi (platform-starter `ReservationExceptionHandler`)

Handler'da kalanlar:

* `ReservationException` için tek yöntem (`switch`, `default`'suz);
* Spring MVC'nin kendi hataları (`ResponseEntityExceptionHandler`, `handleExceptionInternal`);
* güvenlik zincirine bırakma (`AccessDeniedException`, `AuthenticationException`);
* son çare `Exception` → 500.

`ResourceAccessException` yöntemi çıktı. Çevrilmeden gelen bir Spring istemci tipi artık 500'dür. Bu bir çeviri
eksiğidir ve ArchUnit build'de yakalar.

### 6. Kurallar (infra/architecture-rules, her serviste)

* `ONE_EXCEPTION_HANDLER_FOR_EXPLICIT_TYPES`: `@ExceptionHandler` yöntemi yalnızca platformun handler'ında olur ve
  yalnızca izinli tipleri işler: `ReservationException`, `AccessDeniedException`, `AuthenticationException`,
  `Exception`.
* `SPRING_CLIENT_ERRORS_ARE_TRANSLATED_AT_THE_SOURCE`: `org.springframework.web.client` paketinin exception'larına
  yalnızca `HttpExchangeAdapter` ya da `ProxyExchange` uygulayan sınıflar bağımlı olur.
* `CONCURRENCY_ERRORS_ARE_TRANSLATED_AT_THE_TRANSACTION`: `ConcurrencyFailureException` ve alt tiplerine yalnızca bir
  `MethodInterceptor` bağımlı olur.

### Sonuçlar

* İyi, çünkü servis kodu, zamanlanmış iş ve hata işleyicisi aynı tipi görür. Süre işinin
  `catch (ApiCallException)`'ı artık tetiklenir: ulaşılamayan inventory'de iş kendini yeniden planlar.
* İyi, çünkü gövdesi geciken yanıt 500 değil, 502 `PLT-API-0001`.
* İyi, çünkü okunamayan yanıt (`PLT-API-0003`) ulaşılamamaktan (`PLT-API-0001`) ayrılır. step-07'nin yeniden
  denemesi yalnızca geçici olana bakabilir.
* İyi, çünkü handler'ın tanıdığı tipler bir listede durur ve build'de denetlenir. Yeni bir Spring tipi için yöntem
  eklemek kuralı kırar; doğru yer çevirinin kaynağıdır.
* İyi, çünkü gateway ve servisler aynı çeviriyi kullanır.
* Kötü, çünkü çeviri bir dekoratöre ve bir advisor'a dağıldı; handler'a bakan biri bütün eşlemeyi görmez. Handler'ın
  javadoc'u üç yeri adıyla anar.
* Kötü, çünkü advisor'ın sırası transaction'ınkine bağlı. Biri transaction advisor'ının sırasını değiştirirse
  commit'te çıkan hata yeniden 500 olur. Birim testi bunu sınar (`ConcurrencyTranslationTest`).
* Kötü, çünkü sınıflandırma `IOException`'ın zincirde olup olmamasına bağlı. Spring ya da Jackson sarmalamayı
  değiştirirse sınıf kayabilir. Testler gerçek ağla sınar (`AbstractServiceCallIT`, her serviste).
* Nötr: `RemoteProblemHandler` olduğu gibi kalır. Karşı servisin hata kodu `RemoteError`'da korunur.

Bu karar ADR-0016'nın `PLT-API-0001` satırındaki `ResourceAccessException` bağını ve ADR-0028'in
`ConcurrencyExceptionHandler` kısmını günceller. İkisi kabul edildi, değişmez.

### Doğrulama

Ayrıntılar step-05.12'nin belgesinde (`arch/steps/step-05.12.md`).

* `AbstractServiceCallIT`, beş serviste: yavaş servis ve gövdesi geciken yanıt `ApiCallException` `PLT-API-0001`
  (2,0 saniyede, kök neden `IOException`), kullanıcıya 502 (önce 500 `PLT-SYS-0001`); bozuk JSON `PLT-API-0003`.
* `BookingExpiryIT`: ulaşılamayan inventory'de süre işi kendini yeniden planlıyor. Eski kodda tetik silinmişti.
* `ProxyFailureIT` (gateway): kapalı port ve yavaş servis 502 `PLT-API-0001`, servisin kendi 409'u olduğu gibi.
* `ConcurrencyTranslationTest`: commit'te çıkan sürüm hatası 409. Kır ve gör: transaction advisor'ı dışa alınınca
  hata çevrilmeden geçti.
* Kır ve gör: dekoratörler kaldırılınca gateway'de 2, booking'de 7 test kırıldı; handler'a Spring tipi için yöntem
  ve `CannotAcquireLockException` yakalaması eklenince üç kural da kırıldı.
* CI (`d13976f`): build, imajlar, `kubernetes (kind)` ve smoke yeşil.

## Seçeneklerin Artıları ve Eksileri

### HttpExchangeAdapter dekoratörü

[HttpExchangeAdapterDecorator](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/web/service/invoker/HttpExchangeAdapterDecorator.html),
[HttpServiceProxyFactory.Builder#exchangeAdapterDecorator](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/web/service/invoker/HttpServiceProxyFactory.Builder.html),
[HTTP Service Groups](https://docs.spring.io/spring-framework/reference/integration/rest-clients.html#rest-http-service-client-group-config)

* İyi, çünkü çağrının bütün aşamalarını görür: bağlanma, başlıklar, gövdenin çözülmesi.
* İyi, çünkü Spring'in resmî uzatma noktası; grup yapılandırıcısıyla her gruba platformdan gelir.
* Kötü, çünkü yalnızca HTTP Interface'i kapsar. Doğrudan `RestClient` kullanan kod kapsanmaz; ArchUnit kuralı bu
  kodu da yakalar.

### ClientHttpRequestInterceptor

[ClientHttpRequestInterceptor](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/http/client/ClientHttpRequestInterceptor.html)

* İyi, çünkü `RestClient`'ın kendi uzatma noktası; HTTP Interface olmadan da çalışır.
* Kötü, çünkü gövde kesiciden sonra, yanıt döndükten sonra çözülür. Gövde okunurken dolan süre (bulunan yolun
  kendisi) kesicinin dışında kalır.

### Her adaptörde try/catch

* İyi, çünkü açık: çeviri çağrının yanında durur.
* Kötü, çünkü her adaptörde tekrar. Unutmak kolay; süre işinin hatası tam olarak bu.

### Hata işleyicisinde Spring tipleri için yöntemler

* İyi, çünkü tek yerde, bugün çalışıyor.
* Kötü, çünkü yalnızca HTTP isteğinin sonunda çalışır. Zamanlanmış iş ve servisin kendi kodu Spring'in tipini görür.
* Kötü, çünkü her yeni yol için yeni bir yöntem gerekir. Kapsanmayan yol 500 olur.

### @HttpExchange arayüzlerine Spring AOP

* İyi, çünkü HTTP Interface'in bütün çağrılarını sarar.
* Kötü, çünkü Spring'in bu iş için verdiği yol zaten var (dekoratör). Proxy üstüne proxy daha zor okunur.

### Ayrı kod, 502 PLT-API-0003

* İyi, çünkü kullanıcı için doğru durum (bağımlı servisin hatası) ve destek için ayrı bir anlam (sözleşme hatası).
* İyi, çünkü step-07'nin yeniden denemesi kalıcı hatayı denemez.
* Kötü, çünkü katalogda bir kod daha.

### Ulaşılamamakla aynı kod

* İyi, çünkü yeni kod yok.
* Kötü, çünkü sözleşme hatası geçici bir ağ sorunu gibi görünür ve yeniden denenir.

### Beklenmeyen hata, 500

* İyi, çünkü sözleşme hatası gerçekten bir hata.
* Kötü, çünkü hatanın sebebi bu servis değil, bağımlı servis. 500 yanlış servise bakmaya yöneltir.

### Transaction sınırında bir advisor

[Advising transactional operations](https://docs.spring.io/spring-framework/reference/data-access/transaction/declarative/applying-more-than-just-tx-advice.html),
[ConcurrencyFailureException](https://docs.spring.io/spring-framework/docs/7.0.x/javadoc-api/org/springframework/dao/ConcurrencyFailureException.html)

* İyi, çünkü commit'te çıkan sürüm hatasını da yakalar.
* İyi, çünkü HTTP isteğine bağlı değil: zamanlanmış iş de `BusinessException` görür.
* Kötü, çünkü sıraya bağlı. Sıra bir sabitte durur ve birim testiyle sınanır.

### Hata işleyicisinde ayrı advice

* İyi, çünkü bugün çalışıyor (ADR-0028).
* Kötü, çünkü yalnızca HTTP isteğinde çalışır ve handler'ın tek olma kuralını bozar.

### Repository adaptörlerinde try/catch

* İyi, çünkü açık.
* Kötü, çünkü commit'te çıkan hatayı göremez. Tekrar eder.

### ProxyExchange dekoratörü

[Spring Cloud Gateway Server Web MVC](https://docs.spring.io/spring-cloud-gateway/reference/spring-cloud-gateway-server-webmvc.html)

* İyi, çünkü gateway kendi `ProxyExchange`'ini zaten kuruyor; sarmak tek satır.
* İyi, çünkü bütün rotaları kapsar; rota eklemek bir şey gerektirmez.
* Kötü, çünkü `ProxyExchange` gateway'in iç arayüzü; büyük sürümde değişebilir.

### Rotalara bir HandlerFilterFunction

* İyi, çünkü gateway'in belgelenmiş filtre modeli.
* Kötü, çünkü her rotaya eklenmeli. Unutulan rota 500 döner.

### Gateway'de hata işleyicisine yöntem

* İyi, çünkü bugün çalışıyor (step-01.17).
* Kötü, çünkü handler'ın tek olma kuralını bozar; gövde yolu (`RestClientException`) yine kapsanmaz.

## Ek Bilgiler

* Spring Framework 7.1.0, Spring Cloud Gateway Server MVC 5.1.0, Jackson 3.
* [RFC 9110, 15.6.3 502 Bad Gateway](https://www.rfc-editor.org/rfc/rfc9110#name-502-bad-gateway)
* [JEP 441: Pattern Matching for switch](https://openjdk.org/jeps/441)
* İlgili: ADR-0016 (hata modeli), ADR-0028 (eşzamanlılık), ADR-0044 (zamanlanmış işler), ADR-0041 (servisler arası
  çağrı), ADR-0049 (gateway'in okuma süresi), ADR-0051 (ısınma).
* İş: #43.

* **Güncelleme (2026-12-21, [ADR-0069](0069-dayaniklilik-yeniden-deneme-devre-kesici.md)):** step-07 açık tiplerin üstüne
  yeniden deneme ve devre kesiciyi koydu: `ResilientExchangeAdapter` `TranslatingExchangeAdapter`'ı sarar, yalnızca
  `ApiCallException`'a bakar (`PLT-API-0001` ve 503 denenir; 4xx, `PLT-API-0003` denenmez). Yeni kod `PLT-API-0004` (devre
  açık, 503, `Retry-After`); hata tablosundaki "503 step-07'de" notu kapandı.
* **Güncelleme (2026-12-24, [ADR-0088](0088-denetim-kaydi.md)):** denetim kaydı bırakan use case'te transaction'ı denetim
  katmanı açar (`AuditInterceptor`, eşzamanlılık çevirisi ile transaction katmanı arasında); commit ve commit'te çıkan
  sürüm hatası orada. Çeviri (`PLT-BUS-0003`, 409) o katmanda da yapılır: `@Transactional` olmayan yönetici use case'ini
  (`ErrorMessageAdministration`) eşzamanlılık çevirisi sarmaz. `CONCURRENCY_ERRORS_ARE_TRANSLATED_AT_THE_TRANSACTION`
  bunu zaten izin verir (`MethodInterceptor`).
