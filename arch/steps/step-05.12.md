# step-05.12: Hata modeli: tek handler, açık tipler

Karar: [ADR-0053](../adr/0053-hata-modeli-tek-handler-acik-tipler.md) · Hata modeli:
[ADR-0016](../adr/0016-hata-modeli-problemdetail.md) · Eşzamanlılık:
[ADR-0028](../adr/0028-eszamanlilik-satir-kilidi-ve-surum.md) · Servisler arası çağrı:
[ADR-0041](../adr/0041-servisler-arasi-cagri.md) · Issue: #43

## Bu adımda ne yaptık?

* Servis istemcisinin hataları çağrının çıktığı yerde `ApiCallException`'a çevriliyor. Kapsanan durumlar: bağlanamama,
  başlık ya da gövde okunurken süre dolması, kopan bağlantı.
* Okunamayan yanıtın ayrı bir kodu var: 502 `PLT-API-0003`.
* Gateway'in proxy'si aynı çeviriyi kullanıyor.
* Veritabanının eşzamanlılık hatası, hata işleyicisinde değil, transaction sınırında `BusinessException`'a çevriliyor.
* `ReservationExceptionHandler` yalnızca açık tipleri tanıyor. Spring'in istemci tipleri için yöntem kalmadı;
  `ConcurrencyExceptionHandler` silindi.
* Üç yeni mimari kural bunu her serviste koruyor.
* Bulunan hata düzeltildi: süresi dolan rezervasyonun işi, inventory'ye ulaşılamayınca yeniden denenmiyordu.

```text
platform-starter/.../client/TranslatingExchangeAdapter.java            HTTP Interface dekoratörü, tek switch'le çeviri
platform-starter/.../client/ReservationServiceClientAutoConfiguration   dekoratör her gruba (forEachProxyFactory)
platform-starter/.../concurrency/ConcurrencyTranslation.java            ConcurrencyFailureException -> 409 PLT-BUS-0003
platform-starter/.../concurrency/ReservationConcurrencyTranslation...    @Transactional'ı transaction'ın dışından saran advisor
platform-starter/.../error/web/ReservationExceptionHandler.java         ResourceAccessException yöntemi çıktı
platform-starter/.../error/web/ConcurrencyExceptionHandler.java         silindi
platform-starter/.../error/PlatformErrorCodes.java, platform-messages   PLT-API-0003 (TR, EN)
platform-starter/testFixtures/.../AbstractServiceCallIT.java            gövdesi geciken uç, bozuk JSON, her serviste
api-gateway/.../TranslatingProxyExchange.java                           gateway'in ProxyExchange dekoratörü
api-gateway/.../ProxyFailureIT.java                                     kapalı port, yavaş servis, servisin kendi hatası
booking-service/.../BookingExpiryIT.java                                ulaşılamayan inventory'de iş yeniden planlanır
infra/architecture-rules/.../ReservationArchitectureRules.java          üç kural
```

## Öğrenilecekler

### Çeviri neden handler'da değil?

Hata işleyicisi (`@RestControllerAdvice`) yalnızca bir HTTP isteğinin sonunda çalışır. Aynı çağrıyı bir Quartz işi
yaptığında işleyici yoktur. booking'in süre işi şöyleydi:

```java
try {
    Optional<ActivePayment> payment = payments.active(id);
    // ...
    Booking closed = payment.map(paid -> sell(booking, paid.paymentId())).orElseGet(booking::expired);
    bookings.update(closed);
} catch (ApiCallException unreachable) {
    // "süre aşımı yapılamadı", tetik yeniden planlanır
    expiries.schedule(id, now.plus(expiry.retry()));
}
```

Ödemesi alınmış rezervasyonun satışı inventory'ye gider. Ama ulaşılamayan inventory `ApiCallException` değil, Spring'in `ResourceAccessException`'ını atıyordu. HTTP isteğinde
işleyicinin bir yöntemi onu 502'ye çeviriyordu, bu yüzden hata görünmedi. İşte ise yakalanmadı. Quartz işi düşürdü,
tek seferlik tetik silindi ve rezervasyon `PENDING_PAYMENT`'ta kaldı. Derleyici de bir şey söylemedi:
`ApiCallException` bir `RuntimeException`, `catch` geçerli.

Çeviri çağrının çıktığı yere taşınınca servis kodu, iş ve işleyici aynı tipi görüyor.

### HTTP Interface'in dekoratörü

Spring Framework 7 HTTP Interface'in adaptörünü sarmaya izin veriyor (`HttpExchangeAdapterDecorator`). Platform her
gruba bir dekoratör koyuyor:

```java
groups.forEachProxyFactory((group, factory) ->
        factory.exchangeAdapterDecorator(adapter -> new TranslatingExchangeAdapter(adapter, group.name())));
```

`ClientHttpRequestInterceptor` yetmezdi. Kesici yanıt döndüğünde biter; gövde ondan sonra çözülür. step-05.10'da
bulunan yol tam olarak buydu: başlıklar zamanında geldi, gövde okunurken süre doldu.

### Ulaşılamadı mı, okunamadı mı?

Gövde okunurken dolan süre ile bozuk JSON, Spring'de aynı tip: gövdeyi çözemeyen bir `RestClientException`. Ayrım
nedenler zincirinde:

| Durum | Zincir | Kod |
|---|---|---|
| Gövde gecikti | `RestClientException` ← `HttpMessageNotReadableException` ← `JacksonIOException` ← `IOException` | `PLT-API-0001` |
| Bozuk JSON | `RestClientException` ← `HttpMessageNotReadableException` ← Jackson'ın ayrıştırma hatası; `IOException` yok | `PLT-API-0003` |

Bu ayrım Jackson 3 ile güvenilir. Jackson 2'de ayrıştırma hataları `IOException`'dı; Jackson 3'te
`RuntimeException` (`JacksonException`). Zincirde bir `IOException` varsa ağdan gelir.

İki kodun çaresi farklı: `PLT-API-0001` geçicidir, biraz sonra yeniden denenir. `PLT-API-0003` bir sözleşme
hatasıdır, yeniden denemek düzeltmez. step-07'nin yeniden denemesi bu ayrıma bakacak.

### Transaction'ın dışında, içinde değil

JPA'nın sürüm hatası (`@Version`) çoğu zaman metot döndükten sonra, commit'te çıkar. Metodun içinde ya da
repository'de yakalanamaz. Çeviri `@Transactional`'ı saran bir advisor'da, transaction advisor'ının dışında:

```text
çağıran → ConcurrencyTranslation (LOWEST_PRECEDENCE - 100) → TransactionInterceptor (LOWEST_PRECEDENCE) → metot
                                                                        ↑ commit'te sürüm hatası
```

Advisor `@Role(ROLE_INFRASTRUCTURE)` taşır. AspectJ olmayan bir uygulamada auto-proxy'yi
`@EnableTransactionManagement` kurar (`InfrastructureAdvisorAutoProxyCreator`). Bu yalnızca altyapı rolündeki
advisor'ları uygular; rolü olmayan advisor uygulanmazdı.

### Kural build'de

Üç kural, her serviste (`ArchitectureTest`):

* `ONE_EXCEPTION_HANDLER_FOR_EXPLICIT_TYPES`: `@ExceptionHandler` yalnızca platformun işleyicisinde olur. İşlediği
  tipler `ReservationException`, `AccessDeniedException`, `AuthenticationException` ve `Exception`.
* `SPRING_CLIENT_ERRORS_ARE_TRANSLATED_AT_THE_SOURCE`: Spring'in istemci exception'larını yalnızca bir
  `HttpExchangeAdapter` ya da `ProxyExchange` bilir.
* `CONCURRENCY_ERRORS_ARE_TRANSLATED_AT_THE_TRANSACTION`: `ConcurrencyFailureException`'ı yalnızca bir
  `MethodInterceptor` bilir.

## Java özellikleri

| Özellik | Nerede | Neden |
|---|---|---|
| `switch`'te örüntü ve `when` koşulu ([JEP 441](https://openjdk.org/jeps/441)) | `TranslatingExchangeAdapter.translate` | sıralı sınıflandırma tek ifadede; aynı tipin iki durumu (`RestClientException`, zincirde `IOException` var ya da yok) koşulla ayrılır, derleyici erişilemeyen dalı reddeder |
| Sealed sınıflar ([JEP 409](https://openjdk.org/jeps/409)) | `case ReservationException ours -> ours` | dört açık tipin hepsi tek dalda geçer; handler'daki `default`'suz `switch` eksiksiz kalır |
| Record ([JEP 395](https://openjdk.org/jeps/395)) | `TranslatingExchangeAdapterTest.Failing`: bir arayüzü uygulayan record | sahte adaptör tek satırlık bir değer |
| `instanceof` ile örüntü ([JEP 394](https://openjdk.org/jeps/394)) | `inputOutput`: zincirde `IOException` | tür denetimi ve dönüşüm tek ifadede |

## Kendin dene

```bash
# Çeviri ve sıra (birim)
cd platform-starter && ./gradlew test --tests '*TranslatingExchangeAdapterTest' --tests '*ConcurrencyTranslationTest'

# Gerçek ağla: geciken gövde, bozuk JSON, yavaş servis (her serviste aynı)
cd booking-service && ./gradlew integrationTest --tests '*ServiceCallIT' --tests '*BookingExpiryIT'

# Gateway: kapalı port, yavaş servis, servisin kendi hatası
cd api-gateway && ./gradlew integrationTest --tests '*ProxyFailureIT'
```

## Ölçüm

**booking `ServiceCallIT`** (okuma süresi 2 saniye, uç 3 saniye bekler):

| Test | Süre | Sonuç |
|---|---|---|
| `aSlowServiceIsNotWaitedFor` | 2,01 s | `ApiCallException` `PLT-API-0001`, `remote() == null` |
| `aStalledBodyIsNotWaitedFor` | 2,01 s | `ApiCallException` `PLT-API-0001`, kök neden `IOException` |
| `aStalledBodyIsABadGateway` | 2,06 s | 502 `PLT-API-0001` (önce 500 `PLT-SYS-0001`) |
| `aGarbledResponseIsInvalid` | 0,01 s | `ApiCallException` `PLT-API-0003` |
| `aGarbledResponseIsABadGateway` | 0,06 s | 502 `PLT-API-0003` |

**Süre işi (`BookingExpiryIT.anUnreachableInventoryDuringExpiryIsRetried`).** Önce: tetik yok, logda
`Job booking.booking-expiry threw an unhandled Exception` ve `ResourceAccessException`, rezervasyon
`PENDING_PAYMENT`'ta. Sonra: iş kendini yeniden planlıyor, inventory dönünce rezervasyon kapanıyor (5,2 s).

**Gateway (`ProxyFailureIT`, okuma süresi testte 1 saniye).** Kapalı port 502 `PLT-API-0001`, yanıtta adres yok. 2
saniye bekleyen servis 1,1 saniyede 502. Servisin kendi 409'u olduğu gibi geçiyor.

Gatling çalıştırılmadı: sıcak yol değişmedi. Dekoratör yalnızca hata yolunda iş yapıyor.

## Kır ve gör

**Gateway'in dekoratörü kaldırıldı.** `ProxyFailureIT` 3 testten 2'si kırıldı:

```text
Status expected:<502 BAD_GATEWAY> but was:<500 INTERNAL_SERVER_ERROR>    "errorCode":"PLT-SYS-0001"
```

**Platformun dekoratörü kaldırıldı** (`adapter -> adapter`). booking'de 28 testten 7'si kırıldı: altısı 502 yerine
500 aldı (yavaş inventory, geciken gövde, bozuk JSON), süre işi yeniden planlanmadı.

**Transaction advisor'ı dışa alındı** (`@EnableTransactionManagement(order = ORDER - 1)`, geçici test). Commit'te
çıkan sürüm hatası çevrilmeden geçti:

```text
but was: org.springframework.dao.OptimisticLockingFailureException: row was updated by another transaction
  at ...TransactionAspectSupport.commitTransactionAfterReturning
```

Aynı sırada (ikisi de `LOWEST_PRECEDENCE`) test geçti, ama bu kayıt sırasının şansı. Sıra bu yüzden bir sabitte.

**İşleyiciye bir Spring tipi için yöntem eklendi.** İçinde de `CannotAcquireLockException` yakalandı. Üç kural da
kırıldı:

```text
ArchitectureTest > ONE_EXCEPTION_HANDLER_FOR_EXPLICIT_TYPES FAILED
ArchitectureTest > SPRING_CLIENT_ERRORS_ARE_TRANSLATED_AT_THE_SOURCE FAILED
ArchitectureTest > CONCURRENCY_ERRORS_ARE_TRANSLATED_AT_THE_TRANSACTION FAILED

ReservationExceptionHandler.handleUnreachable(ResourceAccessException, HttpServletRequest)
  org.springframework.web.client.ResourceAccessException işliyor: tip çıktığı yerde açık tipe çevrilmeli
```

**Senaryo uç noktası.** Platformun `ProblemDetailIT`'i ilk çalıştırmada `PLT-API-0003` aldı, beklenen `PLT-API-0001`.
Test, nedeni olmayan bir `ResourceAccessException` atıyordu. Çeviri ilk hâlinde yalnızca zincirdeki `IOException`'a
bakıyordu. `ResourceAccessException` tanımı gereği bir G/Ç hatası; ayrı bir dalla, nedenine bakılmadan
`PLT-API-0001`.
