package com.reservation.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.onionArchitecture;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructorCall;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.GeneralCodingRules;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;

/**
 * Tüm servislerin uyduğu mimari kurallar (ADR-0010).
 *
 * <p>Her servis bu kuralları kendi test kodunda tek satırla çalıştırır:
 *
 * <pre>{@code
 * @AnalyzeClasses(packagesOf = InventoryServiceApplication.class, importOptions = ImportOption.DoNotIncludeTests.class)
 * class ArchitectureTest {
 *     @ArchTest
 *     static final ArchTests RESERVATION = ArchTests.in(ReservationArchitectureRules.class);
 * }
 * }</pre>
 *
 * <p>Paket düzeni (hexagonal, "ports and adapters"):
 *
 * <pre>
 * com.reservation.&lt;servis&gt;
 * ├── domain/                 iş kuralları; Spring, JPA, Jackson yok
 * ├── application/
 * │   ├── port/in/            use case arayüzleri (dışarıdan içeriye)
 * │   ├── port/out/           domain'in dış dünyadan istekleri (DB, başka servis)
 * │   └── service/            use case'lerin gerçekleştirimi
 * └── adapter/
 *     ├── in/web/             REST controller'lar
 *     ├── in/scheduling/      zamanlanmış işler (@Scheduled)
 *     ├── in/event/           uygulama olaylarının dinleyicileri (@TransactionalEventListener)
 *     └── out/...             port/out gerçekleştirimleri (persistence, http istemcisi)
 * </pre>
 *
 * <p>Bağımlılık yalnızca içeriye doğrudur: {@code adapter -> application -> domain}. Gelen ve giden adapter'lar
 * birbirini tanımaz.
 */
public final class ReservationArchitectureRules {

    private static final String RESERVATION_EXCEPTION = "com.reservation.platform.error.ReservationException";

    /** Domain'in tipleri: web modelinin alanı olamaz, enum'lar dışında (ADR-0071). */
    private static final DescribedPredicate<JavaClass> DOMAIN_TYPE = resideInAPackage("..domain..");

    private static final String CONTROLLER_ADVICE = "org.springframework.web.bind.annotation.ControllerAdvice";
    private static final String EXCEPTION_HANDLER = "org.springframework.web.bind.annotation.ExceptionHandler";
    private static final String REDIS_PACKAGE = "org.springframework.data.redis..";
    private static final Set<String> CASE_CONVERSIONS = Set.of("toUpperCase", "toLowerCase");
    private static final String HTTP_EXCHANGE_ADAPTER = "org.springframework.web.service.invoker.HttpExchangeAdapter";
    private static final String PROXY_EXCHANGE = "org.springframework.cloud.gateway.server.mvc.handler.ProxyExchange";
    private static final String METHOD_INTERCEPTOR = "org.aopalliance.intercept.MethodInterceptor";
    private static final String CONCURRENCY_FAILURE = "org.springframework.dao.ConcurrencyFailureException";
    private static final String THE_EXCEPTION_HANDLER =
            "com.reservation.platform.error.web.ReservationExceptionHandler";
    /** Tek handler'ın işleyebildiği tipler (ADR-0053): bizimkiler, güvenlik zincirine bırakılanlar, son çare. */
    private static final Set<String> HANDLED_TYPES = Set.of(
            RESERVATION_EXCEPTION,
            "org.springframework.security.access.AccessDeniedException",
            "org.springframework.security.core.AuthenticationException",
            "java.lang.Exception");

    private static final String AUDITED = "com.reservation.platform.audit.Audited";
    private static final String NOT_AUDITED = "com.reservation.platform.audit.NotAudited";
    private static final String PRE_AUTHORIZE = "org.springframework.security.access.prepost.PreAuthorize";

    /** Değiştiren HTTP yöntemleri: {@code GET} dışındaki eşlemeler. */
    private static final DescribedPredicate<JavaMethod> MUTATING_MAPPING = DescribedPredicate.describe(
            "are mapped to POST, PUT, PATCH or DELETE",
            method -> Stream.of("Post", "Put", "Patch", "Delete")
                    .anyMatch(verb ->
                            method.isAnnotatedWith("org.springframework.web.bind.annotation." + verb + "Mapping")));

    /** {@code @PreAuthorize}'ında sağlayıcı ya da yönetici rolü geçen metotlar. */
    private static final DescribedPredicate<JavaMethod> AUTHORIZED_FOR_PROVIDER_OR_ADMIN = DescribedPredicate.describe(
            "are authorized for PROVIDER or ADMIN",
            method -> method.tryGetAnnotationOfType(PRE_AUTHORIZE)
                    .map(annotation -> String.valueOf(annotation.get("value").orElse("")))
                    .filter(expression -> expression.contains("'PROVIDER'") || expression.contains("'ADMIN'"))
                    .isPresent());

    private ReservationArchitectureRules() {}

    /** Hexagonal katmanlar. Henüz kodu olmayan katmanlar (ör. domain) boş olabilir. */
    @ArchTest
    public static final ArchRule HEXAGONAL_LAYERS = onionArchitecture()
            .domainModels("..domain..")
            .applicationServices("..application..")
            .adapter("in", "..adapter.in..")
            .adapter("out", "..adapter.out..")
            .withOptionalLayers(true)
            .because("bağımlılıklar yalnızca içeriye doğru olmalı: adapter -> application -> domain (ADR-0010)");

    /** Domain, çerçevelerden bağımsızdır: test etmek için Spring context'i veya veritabanı gerekmez. */
    @ArchTest
    public static final ArchRule DOMAIN_IS_FRAMEWORK_FREE = noClasses()
            .that()
            .resideInAPackage("..domain..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "org.springframework..",
                    "jakarta.persistence..",
                    "org.hibernate..",
                    "tools.jackson..",
                    "com.fasterxml..")
            .allowEmptyShould(true)
            .because("domain sadece iş kurallarını içerir; çerçeve bağımlılıkları adapter'lara aittir (ADR-0010)");

    /** REST controller'lar sadece gelen web adapter'ında durur. */
    @ArchTest
    public static final ArchRule CONTROLLERS_LIVE_IN_WEB_ADAPTER = classes()
            .that()
            .areAnnotatedWith("org.springframework.web.bind.annotation.RestController")
            .should()
            .resideInAPackage("..adapter.in.web..")
            .allowEmptyShould(true)
            .because("HTTP, dış dünyadan gelen bir adapter'dır (ADR-0010)");

    /**
     * Zamanlanmış işler ({@code @Scheduled}) yalnızca gelen zamanlama adapter'ında ({@code adapter.in.scheduling})
     * durur (ADR-0037). Zamanlayıcı bir HTTP isteği gibi dışarıdan gelen bir tetiktir: iş bir giriş portunu çağırır,
     * kural use case'te kalır. Use case'e {@code @Scheduled} yazılsaydı aynı kuralı tetiklemenin iki yolu olur ve biri
     * işlem sınırını, yetkiyi ya da logu atlardı.
     */
    @ArchTest
    public static final ArchRule SCHEDULED_JOBS_ARE_INBOUND_ADAPTERS = methods()
            .that()
            .areAnnotatedWith("org.springframework.scheduling.annotation.Scheduled")
            .should()
            .beDeclaredInClassesThat()
            .resideInAPackage("..adapter.in.scheduling..")
            .allowEmptyShould(true)
            .because("zamanlayıcı dış dünyadan gelen bir tetiktir; iş giriş portunu çağırır (ADR-0037)");

    /**
     * Quartz işleri ({@code org.quartz.Job}) de yalnızca gelen zamanlama adapter'ında durur (ADR-0044): tetik,
     * {@code @Scheduled} gibi dışarıdan gelir; iş bir giriş portunu çağırır. Tetiği planlayan taraf (use case'in çıkış
     * portu, ör. "rezervasyonun süresini kur") giden bir adapter'dır ve iş sınıfını tanımaz: işi adıyla
     * ({@code JobKey}) planlar.
     */
    @ArchTest
    public static final ArchRule QUARTZ_JOBS_ARE_INBOUND_ADAPTERS = classes()
            .that()
            .implement("org.quartz.Job")
            .should()
            .resideInAPackage("..adapter.in.scheduling..")
            .allowEmptyShould(true)
            .because("zamanlayıcı dış dünyadan gelen bir tetiktir; iş giriş portunu çağırır (ADR-0044)");

    /**
     * Olay dinleyicileri ({@code @EventListener}, {@code @TransactionalEventListener}) yalnızca gelen olay adapter'ında
     * ({@code adapter.in.event}) durur (ADR-0043). Olay, zamanlayıcı gibi use case'in dışından gelen bir tetiktir:
     * dinleyici bir giriş portunu çağırır, kural use case'te kalır. Use case'e dinleyici yazılsaydı bir use case
     * ötekini görünmez bir yoldan çağırır, işlem sınırı ve evresi (commit'ten önce mi sonra mı) okunmazdı.
     */
    @ArchTest
    public static final ArchRule EVENT_LISTENERS_ARE_INBOUND_ADAPTERS = methods()
            .that()
            .areAnnotatedWith("org.springframework.context.event.EventListener")
            .or()
            .areAnnotatedWith("org.springframework.transaction.event.TransactionalEventListener")
            .should()
            .beDeclaredInClassesThat()
            .resideInAPackage("..adapter.in.event..")
            .allowEmptyShould(true)
            .because("olay use case'in dışından gelen bir tetiktir; dinleyici giriş portunu çağırır (ADR-0043)");

    /**
     * JPA, Hibernate ve Spring Data yalnızca kalıcılık adapter'ında ({@code adapter.out.persistence}) kullanılır (ADR-0024).
     * Entity bir controller'a ya da use case'e sızarsa tembel yükleme, değişiklik takibi ve işlem sınırı da onunla
     * sızar: controller'da bir getter sorgu atar, use case'te bir setter sessizce {@code UPDATE} yazar.
     *
     * <p>{@code @Transactional} ({@code org.springframework.transaction}) bu kurala girmez: işlem sınırı use case'tir.
     */
    @ArchTest
    public static final ArchRule PERSISTENCE_STAYS_IN_ITS_ADAPTER = noClasses()
            .that()
            .resideOutsideOfPackage("..adapter.out.persistence..")
            .should()
            .dependOnClassesThat(
                    resideInAnyPackage("jakarta.persistence..", "org.hibernate..", "org.springframework.data..")
                            // Spring Data Redis da org.springframework.data altında; onun kuralı ayrı
                            // (REDIS_STAYS_IN_ITS_ADAPTER).
                            .and(not(resideInAPackage(REDIS_PACKAGE))))
            .because("veritabanı ayrıntısı giden kalıcılık adapter'ına aittir; domain ve uygulama yalnızca portu bilir"
                    + " (ADR-0024)");

    /**
     * Redis (Spring Data Redis, Lettuce) yalnızca Redis adapter'ında ({@code adapter.out.redis}) kullanılır (ADR-0029).
     * Anahtar adları, süreler ve Redis'in hataları adapter'da kalır; use case yalnızca portu bilir ("slotu tut").
     */
    @ArchTest
    public static final ArchRule REDIS_STAYS_IN_ITS_ADAPTER = noClasses()
            .that()
            .resideOutsideOfPackage("..adapter.out.redis..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(REDIS_PACKAGE, "io.lettuce..")
            .allowEmptyShould(true)
            .because(
                    "Redis ayrıntısı giden Redis adapter'ına aittir; domain ve uygulama yalnızca portu bilir (ADR-0029)");

    /**
     * Okuma modeli (ClickHouse sürücüsü, platformun ClickHouse paketi, JDBC) yalnızca ClickHouse adapter'ında
     * ({@code adapter.out.clickhouse}) kullanılır (ADR-0081). SQL, tablo adları ve okuma modelinin sürümü adapter'da
     * kalır; rapor servisi yalnızca portu bilir. Spring JDBC de bu iki adapter'ın dışında yok: PostgreSQL'in JDBC'si
     * kalıcılık adapter'ında ({@link #PERSISTENCE_STAYS_IN_ITS_ADAPTER}).
     */
    @ArchTest
    public static final ArchRule CLICKHOUSE_STAYS_IN_ITS_ADAPTER = noClasses()
            .that()
            .resideOutsideOfPackages("..adapter.out.clickhouse..", "..adapter.out.persistence..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "com.clickhouse..", "com.reservation.platform.clickhouse..", "org.springframework.jdbc..")
            .allowEmptyShould(true)
            .because(
                    "okuma modelinin SQL'i ClickHouse adapter'ına aittir; rapor servisi yalnızca portu bilir (ADR-0081)");

    /**
     * Kafka dinleyicileri ({@code @KafkaListener}) yalnızca gelen mesaj adapter'ında ({@code adapter.in.messaging}) durur
     * (ADR-0072). Mesaj da zamanlayıcı ve uygulama olayı gibi dışarıdan gelen bir tetiktir: dinleyici olayı domain'in
     * kavramına çevirir ve giriş portunu çağırır.
     */
    @ArchTest
    public static final ArchRule KAFKA_LISTENERS_ARE_INBOUND_ADAPTERS = methods()
            .that()
            .areAnnotatedWith("org.springframework.kafka.annotation.KafkaListener")
            .should()
            .beDeclaredInClassesThat()
            .resideInAPackage("..adapter.in.messaging..")
            .allowEmptyShould(true)
            .because("mesaj use case'in dışından gelen bir tetiktir; dinleyici giriş portunu çağırır (ADR-0072)");

    /**
     * Kafka (Spring Kafka, kafka-clients) ve olay şemalarından üretilen Avro sınıfları ({@code com.reservation.events})
     * yalnızca mesajlaşma adapter'larında ({@code adapter.in.messaging}, {@code adapter.out.messaging}) kullanılır
     * (ADR-0072). Olayın biçimi sözleşmedir, domain'in modeli değil: şema evrimi domain'i, domain'in değişmesi şemayı
     * sessizce değiştirmesin; eşleme adapter'da elle (ADR-0071).
     */
    @ArchTest
    public static final ArchRule MESSAGING_STAYS_IN_ITS_ADAPTERS = noClasses()
            .that()
            .resideOutsideOfPackages("..adapter.in.messaging..", "..adapter.out.messaging..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("org.springframework.kafka..", "org.apache.kafka..", "com.reservation.events..")
            .allowEmptyShould(true)
            .because("broker ve olay şeması mesajlaşma adapter'ına aittir; domain ve uygulama yalnızca portu bilir"
                    + " (ADR-0072)");

    /**
     * Her REST uç noktası kimin girebileceğini açıkça söyler (ADR-0014). Varsayılan "reddet"tir: yetkisi yazılmamış
     * bir uç nokta derlenir ama build'i kırar. Herkese açık olması gereken bir uç nokta da bunu
     * {@code @PreAuthorize("isAuthenticated()")} ile açıkça yazar.
     *
     * <p>Kural sınıf düzeyindeki anotasyonu kabul etmez: her metot kendi kuralını taşır, gözden geçirirken tek bakışta
     * görülür ve sonradan eklenen bir metot sınıfın kuralını sessizce devralmaz.
     */
    @ArchTest
    public static final ArchRule ENDPOINTS_DECLARE_AUTHORIZATION = methods()
            .that()
            .areDeclaredInClassesThat()
            .areAnnotatedWith("org.springframework.web.bind.annotation.RestController")
            .and()
            .areMetaAnnotatedWith("org.springframework.web.bind.annotation.RequestMapping")
            .should()
            .beAnnotatedWith("org.springframework.security.access.prepost.PreAuthorize")
            .allowEmptyShould(true)
            .because(
                    "yetkisi unutulmuş bir uç nokta herkese açık kalır; kural her metotta açıkça yazılmalı (ADR-0014)");

    /**
     * Her REST uç noktası belgede kalıcı bir adla ve bir özetle görünür (ADR-0015).
     *
     * <ul>
     *   <li>{@code operationId}: üretilen istemcide metot adı olur ({@code createEvent}). Yazılmazsa springdoc Java metot
     *       adını kullanır ({@code create}); metodu yeniden adlandırmak istemcileri sessizce kırar, iki controller'daki
     *       aynı adlar da {@code create_1} gibi tahmin edilemeyen adlara dönüşür.
     *   <li>{@code summary}: Swagger UI'da işlemin tek satırlık açıklaması. Yoksa işlem yalnızca yolu ile görünür.
     * </ul>
     *
     * <p>Rol, 401 ve 403 belgeye {@code @PreAuthorize}'dan kendiliğinden girer (platform-starter); burada yazılmaz.
     */
    @ArchTest
    public static final ArchRule ENDPOINTS_ARE_DOCUMENTED = methods()
            .that()
            .areDeclaredInClassesThat()
            .areAnnotatedWith("org.springframework.web.bind.annotation.RestController")
            .and()
            .areMetaAnnotatedWith("org.springframework.web.bind.annotation.RequestMapping")
            .should(declareOperationIdAndSummary())
            .allowEmptyShould(true)
            .because("API belgesi sözleşmedir: işlem adı Java metodunun adına bağlı kalmamalı (ADR-0015)");

    /**
     * Sağlayıcının ve yöneticinin değiştirici uç noktası denetim kaydı bırakır (ADR-0088): {@code POST}, {@code PUT},
     * {@code PATCH} ya da {@code DELETE} eşlemesi, {@code @PreAuthorize}'ında {@code PROVIDER} ya da {@code ADMIN}
     * geçiyorsa ya kendisi {@code @Audited}, ya {@code @Audited} bir metodu (giriş portu, use case) çağırıyor, ya da
     * {@code @NotAudited("gerekçe")} ile neden kayıt bırakmadığını söylüyor. Yeni bir sağlayıcı komutu kaydı unutursa
     * build kırılır. Müşteri ve servis uç noktaları kural dışı: müşterinin işlemi kendi kaydında (rezervasyon, ödeme),
     * servisin çağrısı makinenin.
     */
    @ArchTest
    public static final ArchRule MUTATING_ENDPOINTS_ARE_AUDITED = methods()
            .that()
            .areDeclaredInClassesThat()
            .areAnnotatedWith("org.springframework.web.bind.annotation.RestController")
            .and(MUTATING_MAPPING)
            .and(AUTHORIZED_FOR_PROVIDER_OR_ADMIN)
            .should(beAuditedOrSayWhyNot())
            .allowEmptyShould(true)
            .because(
                    "sağlayıcının ve yöneticinin değişikliği kim, ne, neye sorusuna yıllar sonra da cevap vermeli (ADR-0088)");

    /**
     * Her sınıf @NullMarked bir pakette (veya kendisi @NullMarked) olmalı. NullAway sadece @NullMarked kodu denetler
     * (ADR-0009, OnlyNullMarked): package-info.java dosyası unutulan bir paket sessizce denetim dışı kalırdı.
     */
    @ArchTest
    public static final ArchRule CODE_IS_NULL_MARKED = classes()
            .that()
            .resideInAPackage("com.reservation..")
            .and()
            .doNotHaveSimpleName("package-info")
            .should(beNullMarked())
            .because(
                    "NullAway sadece @NullMarked kodu denetler; eksik package-info.java bir boşluk bırakır (ADR-0009)");

    /**
     * Fırlatılan her exception, hata modelinin dört tipinden biridir (ADR-0016): {@code BusinessException},
     * {@code ValidationException}, {@code ApiCallException}, {@code SystemException}. {@code IllegalStateException}
     * gibi bir JDK exception'ının hangi HTTP durumuna karşılık geldiği bir varsayım olurdu; kodu ve mesajı da olmazdı.
     *
     * <p>Kural, exception nesnesi <b>oluşturmayı</b> denetler ({@code new X(...)}). Çerçevenin attığı exception'lar
     * (Spring, JDK) yasak değildir; onları platform-starter'ın handler'ı eşler. Exception sınıflarının kendi
     * constructor zinciri ({@code super(...)}) kural dışıdır.
     *
     * <p>{@code MatchException} de kural dışıdır: onu biz değil derleyici yazar. {@code sealed} bir tip ya da enum
     * üzerindeki {@code default}suz bir {@code switch}, hiçbir dala uymayan değer için gizli bir
     * {@code throw new MatchException(...)} içerir (ör. ayrı derlenmiş bir jar yeni bir alt tip getirirse).
     * Aynı nedenle {@code $deserializeLambda$} de kural dışıdır: serileştirilebilir bir lambda (Vaadin'in dinleyicileri,
     * ADR-0089) için derleyici bu yöntemi yazar, tanımadığı lambda için {@code IllegalArgumentException} atar.
     */
    @ArchTest
    public static final ArchRule ONLY_RESERVATION_EXCEPTIONS_ARE_THROWN = classes()
            .that()
            .resideInAPackage("com.reservation..")
            .and()
            .areNotAssignableTo(Throwable.class)
            .should(createOnlyReservationExceptions())
            .allowEmptyShould(true)
            .because("hata kodu ve HTTP durumu exception'ın tipinden gelir; başka exception atılmaz (ADR-0016)");

    /**
     * Hata yanıtını yalnızca platform-starter yazar (ADR-0016): servislerde {@code @ControllerAdvice} ya da
     * {@code @ExceptionHandler} yok. Yoksa bir servis kendi hata biçimini üretir ve beş servis aynı biçimde konuşmaz.
     */
    @ArchTest
    public static final ArchRule ERRORS_ARE_HANDLED_BY_THE_PLATFORM = classes()
            .that()
            .resideInAPackage("com.reservation..")
            .should(notHandleErrors())
            .allowEmptyShould(true)
            .because("hata biçimi tek yerde, platform-starter'da tanımlı (ADR-0016)");

    /**
     * Tek hata işleyicisi (ADR-0053): {@code ReservationExceptionHandler}. Yalnızca açık tiplerimizi
     * ({@code ReservationException}), güvenlik zincirine bırakılanları ve son çare {@code Exception}'ı işler. Dış bir
     * kütüphanenin tipi için yöntem eklenmez; o tip çıktığı yerde açık tipe çevrilir. Spring MVC'nin kendi hataları
     * {@code ResponseEntityExceptionHandler}'dan gelir, burada sayılmaz.
     */
    @ArchTest
    public static final ArchRule ONE_EXCEPTION_HANDLER_FOR_EXPLICIT_TYPES = classes()
            .that()
            .resideInAPackage("com.reservation..")
            .should(beTheOnlyHandlerOfExplicitTypes())
            .allowEmptyShould(true)
            .because("hangi hatanın hangi tipe düştüğü çeviri noktasında açık olur, handler'da örtük kalmaz"
                    + " (ADR-0053)");

    /**
     * Spring'in HTTP istemci exception'larını ({@code org.springframework.web.client}) yalnızca çeviri noktaları tanır
     * (ADR-0053): servis istemcisinin adaptörü ({@code HttpExchangeAdapter}, platform) ve gateway'in proxy'si
     * ({@code ProxyExchange}). Servis kodu ve handler yalnızca {@code ApiCallException}'ı görür.
     */
    @ArchTest
    public static final ArchRule SPRING_CLIENT_ERRORS_ARE_TRANSLATED_AT_THE_SOURCE = noClasses()
            .that()
            .resideInAPackage("com.reservation..")
            .and()
            .areNotAssignableTo(HTTP_EXCHANGE_ADAPTER)
            .and()
            .areNotAssignableTo(PROXY_EXCHANGE)
            .should()
            .dependOnClassesThat(resideInAPackage("org.springframework.web.client")
                    .and(JavaClass.Predicates.assignableTo(Throwable.class)))
            .allowEmptyShould(true)
            .because("istemci hatası çağrının çıktığı yerde ApiCallException olur (ADR-0053)");

    /**
     * Veritabanının eşzamanlılık hatasını ({@code ConcurrencyFailureException} ve alt tipleri) yalnızca transaction
     * sınırındaki çeviri tanır (ADR-0053): {@code @Transactional}'ı saran {@code MethodInterceptor}. Repository ya da
     * servis onu yakalayıp kendi kararını vermez; istemci 409 alır ve yeniden dener (ADR-0028).
     */
    @ArchTest
    public static final ArchRule CONCURRENCY_ERRORS_ARE_TRANSLATED_AT_THE_TRANSACTION = noClasses()
            .that()
            .resideInAPackage("com.reservation..")
            .and()
            .areNotAssignableTo(METHOD_INTERCEPTOR)
            .should()
            .dependOnClassesThat(JavaClass.Predicates.assignableTo(CONCURRENCY_FAILURE))
            .allowEmptyShould(true)
            .because("eşzamanlılık hatası transaction sınırında BusinessException olur (ADR-0053)");

    /**
     * Türkçe locale tuzağı (ADR-0017): JVM'in dili Türkçeyse {@code "title".toUpperCase()} {@code "TİTLE"} döner.
     * Locale'siz çağrıyı derlemede Error Prone ({@code StringCaseLocaleUsage}) zaten yakalar; ama method reference'ı
     * ({@code map(String::toLowerCase)}) görmez. ArchUnit bytecode'a baktığı için ikisini de görür.
     */
    @ArchTest
    public static final ArchRule CASE_CONVERSION_NAMES_A_LOCALE = classes()
            .that()
            .resideInAPackage("com.reservation..")
            .should(notConvertCaseWithTheDefaultLocale())
            .allowEmptyShould(true)
            .because("locale'siz toUpperCase()/toLowerCase() JVM'in diline göre değişir; Locale.ROOT verin (ADR-0017)");

    /**
     * Web modellerinin (istek ve yanıt kayıtları) kısa adları servis içinde tekil (ADR-0037). springdoc şemayı sınıfın
     * kısa adıyla adlandırır: iki ayrı {@code PriceRequest} (biri iç içe, biri başka bir isteğin içinde) aynı şemaya
     * düşer, biri ötekini sessizce ezer. Sözleşmede bir istekten alan kaybolur, derleme ve testler bunu görmez.
     */
    @ArchTest
    public static final ArchRule WEB_MODELS_HAVE_UNIQUE_NAMES = classes()
            .that()
            .resideInAPackage("..adapter.in.web..")
            .and()
            .areRecords()
            .should(haveAUniqueSimpleName())
            .allowEmptyShould(true)
            .because("OpenAPI şeması sınıfın kısa adıyla adlandırılır; aynı ad iki şemayı birleştirir (ADR-0037)");

    /**
     * Domain tipi HTTP gövdesine sızmaz (ADR-0071): web modellerinin (istek ve yanıt kayıtları) alanları domain'in
     * sınıflarını ve kayıtlarını taşımaz, liste ya da harita içinde de. Domain'e bir alan eklemek sözleşmeyi sessizce
     * değiştirmesin; eşleme web modelinin {@code from()}'unda, elle yapılır. Enum'lara izin var: adları sözleşmenin
     * parçası, bir sabitin adı değişirse sözleşme testi ve oasdiff yakalar. Öbür yön (domain web modelini tanımaz)
     * {@link #HEXAGONAL_LAYERS}'ta.
     */
    @ArchTest
    public static final ArchRule WEB_MODELS_DO_NOT_CARRY_DOMAIN_TYPES = classes()
            .that()
            .resideInAPackage("..adapter.in.web..")
            .and()
            .areRecords()
            .should(carryNoDomainTypeButEnums())
            .allowEmptyShould(true)
            .because("domain'e eklenen alan API sözleşmesini sessizce değiştirmesin; eşleme web modelinde (ADR-0071)");

    /** Bağımlılıklar constructor ile verilir: alan enjeksiyonu test edilemez ve final alanlara izin vermez. */
    @ArchTest
    // Alanı hiç olmayan bir serviste (ör. sadece Application sınıfı) kural "hiçbir şey denetlemedi" diye kırılmasın:
    // ArchUnit, varsayılan olarak boş geçen kuralı hata sayar (yanlış yazılmış paket deseni sessizce geçmesin diye).
    public static final ArchRule NO_FIELD_INJECTION =
            GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION.allowEmptyShould(true);

    /** Loglama SLF4J üzerinden (ADR-0018): java.util.logging kullanılmaz, JUL satırı MDC alanlarını taşımaz. */
    @ArchTest
    public static final ArchRule NO_JAVA_UTIL_LOGGING = GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

    /**
     * Konsola doğrudan yazılmaz (ADR-0060): {@code System.out} ve {@code System.err} satırı JSON değildir, seviyesi ve
     * alanları yoktur; Collector onu ayrıştıramaz, Loki'de aranamaz. Her satır SLF4J ile yazılır.
     */
    @ArchTest
    public static final ArchRule NO_STANDARD_STREAMS = GeneralCodingRules.NO_CLASSES_SHOULD_ACCESS_STANDARD_STREAMS;

    /**
     * Micrometer yok (ADR-0061): izler, metrikler ve bağlam OpenTelemetry API'siyle yazılır; Micrometer'ın Observation,
     * Tracing ve MeterRegistry katmanı build'de dışlanmıştır. Bir geçişli bağımlılıkla geri gelirse sınıf yüklemede
     * değil burada görülür.
     */
    @ArchTest
    public static final ArchRule NO_MICROMETER = noClasses()
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("io.micrometer..")
            .because(
                    "izler, metrikler ve bağlam OpenTelemetry API'siyle yazılır; Micrometer projede yoktur (ADR-0061)");

    /**
     * Yalnızca SLF4J (ADR-0060): kod Logback'e, Log4j'ye, Commons Logging'e ve JUL'a dokunmaz; biçim ve çıktı
     * platformun ayarıdır (ADR-0018), kütüphane değişince servis kodu değişmez. İki istisna, ikisi de platformda: Boot'un
     * JSON biçimleyicisini özelleştiren sınıf (Logback'in olay tipine bağlıdır, hassas anahtar maskesi) ve Logback appender'ı
     * olan sınıflar (log olaylarını sayan metrik, ADR-0062); ikisi de satır yazmaz, satırın çıktısını izler.
     */
    @ArchTest
    public static final ArchRule LOGGING_GOES_THROUGH_SLF4J = noClasses()
            .that(not(assignableTo(
                            "org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer"))
                    .and(not(assignableTo("ch.qos.logback.core.Appender"))))
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage(
                    "ch.qos.logback..",
                    "org.apache.logging.log4j..",
                    "org.apache.commons.logging..",
                    "java.util.logging..")
            .because("log satırı SLF4J ile yazılır; biçim ve çıktı platformun ayarıdır (ADR-0018, ADR-0060)");

    /**
     * Valhalla'ya hazırlık (ADR-0065): değer nesneleri ({@code Money}, kimlikler, teklif) kimliğe dayanmayan
     * record'lardır. JDK 28'de (JEP 401) value class olduklarında kimlikleri kalmaz: {@code ==} iki eşit değeri ayırt
     * edemez, kimlik hash'i anlamsızdır, {@code synchronized} derlenmez. Bugünden: {@code ==} ve {@code !=} Error Prone'un
     * {@code ReferenceEquality} kontrolüne takılır (derleme hatası, build-logic); kimlik hash'i ve kimlik eşlemesi hiçbir
     * sınıfta kullanılmaz. Kural record'la sınırlı değil: kimliğe dayanan bir eşleme projede zaten yoktur, biri eklenirse
     * nedenini yazmak gerekir.
     */
    @ArchTest
    public static final ArchRule VALUE_OBJECTS_HAVE_NO_IDENTITY = noClasses()
            .should()
            .callMethod(System.class, "identityHashCode", Object.class)
            .orShould()
            .dependOnClassesThat()
            .areAssignableTo(IdentityHashMap.class)
            .because("değer nesneleri kimliksiz record'lardır; JDK 28'de value class olurlar (JEP 401, ADR-0065)");

    private static ArchCondition<JavaClass> haveAUniqueSimpleName() {
        return new ArchCondition<>("have a unique simple name") {
            private Map<String, List<String>> byName = Map.of();

            @Override
            public void init(Collection<JavaClass> allObjectsToTest) {
                byName = allObjectsToTest.stream()
                        .collect(Collectors.groupingBy(
                                JavaClass::getSimpleName, Collectors.mapping(JavaClass::getName, Collectors.toList())));
            }

            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                List<String> same = byName.getOrDefault(javaClass.getSimpleName(), List.of());
                if (same.size() > 1) {
                    events.add(SimpleConditionEvent.violated(
                            javaClass, javaClass.getName() + " has the same simple name as " + same));
                }
            }
        };
    }

    private static ArchCondition<JavaClass> carryNoDomainTypeButEnums() {
        return new ArchCondition<>("carry no domain type except enums") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                javaClass.getFields().stream()
                        .filter(field -> !field.getModifiers().contains(JavaModifier.STATIC))
                        .forEach(field -> field.getType().getAllInvolvedRawTypes().stream()
                                .filter(DOMAIN_TYPE)
                                .filter(type -> !type.isEnum())
                                .forEach(type -> events.add(SimpleConditionEvent.violated(
                                        field, field.getFullName() + " carries the domain type " + type.getName()))));
            }
        };
    }

    private static ArchCondition<JavaClass> createOnlyReservationExceptions() {
        return new ArchCondition<>("create only ReservationException subtypes") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (JavaConstructorCall call : javaClass.getConstructorCallsFromSelf()) {
                    JavaClass created = call.getTargetOwner();
                    if (created.isAssignableTo(Throwable.class)
                            && !created.isAssignableTo(RESERVATION_EXCEPTION)
                            && !created.isEquivalentTo(MatchException.class)
                            && !call.getOrigin().getName().equals("$deserializeLambda$")) {
                        events.add(SimpleConditionEvent.violated(
                                call,
                                call.getDescription() + ": " + created.getSimpleName()
                                        + " yerine BusinessException, ValidationException, ApiCallException ya da"
                                        + " SystemException"));
                    }
                }
            }
        };
    }

    private static ArchCondition<JavaClass> beTheOnlyHandlerOfExplicitTypes() {
        return new ArchCondition<>("be the only exception handler and handle only explicit types") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                if (javaClass.isMetaAnnotatedWith(CONTROLLER_ADVICE)
                        && !javaClass.getName().equals(THE_EXCEPTION_HANDLER)) {
                    events.add(SimpleConditionEvent.violated(
                            javaClass, javaClass.getName() + ": tek handler ReservationExceptionHandler"));
                }
                for (JavaMethod method : javaClass.getMethods()) {
                    if (method.isAnnotatedWith(EXCEPTION_HANDLER)) {
                        handledTypes(method).stream()
                                .filter(type -> !HANDLED_TYPES.contains(type.getName()))
                                .forEach(type -> events.add(SimpleConditionEvent.violated(
                                        method,
                                        method.getFullName() + " " + type.getName()
                                                + " işliyor: tip çıktığı yerde açık tipe çevrilmeli")));
                    }
                }
            }
        };
    }

    /** {@code @ExceptionHandler}'ın tipleri: açıkça yazılanlar, yoksa parametredeki exception. */
    private static List<JavaClass> handledTypes(JavaMethod method) {
        Object value =
                method.getAnnotationOfType(EXCEPTION_HANDLER).get("value").orElse(new JavaClass[0]);
        List<JavaClass> declared = value instanceof JavaClass[] types ? List.of(types) : List.of();
        if (!declared.isEmpty()) {
            return declared;
        }
        return method.getRawParameterTypes().stream()
                .filter(type -> type.isAssignableTo(Throwable.class))
                .toList();
    }

    private static ArchCondition<JavaClass> notHandleErrors() {
        return new ArchCondition<>("not declare @ControllerAdvice or @ExceptionHandler") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                if (javaClass.isMetaAnnotatedWith(CONTROLLER_ADVICE)) {
                    events.add(SimpleConditionEvent.violated(
                            javaClass, javaClass.getName() + ": @ControllerAdvice yalnızca platform-starter'da"));
                }
                javaClass.getMethods().stream()
                        .filter(method -> method.isAnnotatedWith(EXCEPTION_HANDLER))
                        .forEach(method -> events.add(SimpleConditionEvent.violated(
                                method, method.getFullName() + ": @ExceptionHandler yalnızca platform-starter'da")));
            }
        };
    }

    private static ArchCondition<JavaClass> notConvertCaseWithTheDefaultLocale() {
        return new ArchCondition<>("not call or reference String.toUpperCase()/toLowerCase() without a Locale") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                Stream.concat(
                                javaClass.getMethodCallsFromSelf().stream(),
                                javaClass.getMethodReferencesFromSelf().stream())
                        .filter(access -> access.getTargetOwner().isEquivalentTo(String.class))
                        .filter(access -> CASE_CONVERSIONS.contains(access.getName()))
                        .filter(access -> access.getTarget().getParameterTypes().isEmpty())
                        .forEach(access -> events.add(SimpleConditionEvent.violated(
                                access, access.getDescription() + ": Locale.ROOT ile çağırın")));
            }
        };
    }

    private static ArchCondition<JavaMethod> beAuditedOrSayWhyNot() {
        return new ArchCondition<>("be @Audited, call an @Audited method or be @NotAudited") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                boolean audited = method.isAnnotatedWith(AUDITED)
                        || method.isAnnotatedWith(NOT_AUDITED)
                        || method.getMethodCallsFromSelf().stream()
                                .map(call -> call.getTarget().resolveMember())
                                .flatMap(Optional::stream)
                                .anyMatch(called -> called.isAnnotatedWith(AUDITED));
                if (!audited) {
                    events.add(SimpleConditionEvent.violated(
                            method,
                            method.getFullName() + " değiştiriyor ama @Audited bir use case çağırmıyor"
                                    + " (kayıt bırakmıyorsa @NotAudited(\"gerekçe\"))"));
                }
            }
        };
    }

    private static ArchCondition<JavaMethod> declareOperationIdAndSummary() {
        return new ArchCondition<>("be annotated with @Operation(operationId = ..., summary = ...)") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                var operation = method.tryGetAnnotationOfType("io.swagger.v3.oas.annotations.Operation");
                boolean documented = operation.isPresent()
                        && isNotBlank(operation.get().get("operationId"))
                        && isNotBlank(operation.get().get("summary"));
                if (!documented) {
                    events.add(SimpleConditionEvent.violated(
                            method, method.getFullName() + ": @Operation(operationId, summary) eksik"));
                }
            }
        };
    }

    private static boolean isNotBlank(Optional<Object> value) {
        return value.map(Object::toString).filter(text -> !text.isBlank()).isPresent();
    }

    private static ArchCondition<JavaClass> beNullMarked() {
        return new ArchCondition<>("be @NullMarked (package-info.java or class)") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                boolean marked = javaClass.getPackage().isAnnotatedWith(NullMarked.class)
                        || topLevelClass(javaClass).isAnnotatedWith(NullMarked.class);
                if (!marked) {
                    events.add(SimpleConditionEvent.violated(
                            javaClass,
                            javaClass.getName() + " @NullMarked değil: " + javaClass.getPackageName()
                                    + " paketine @NullMarked bir package-info.java ekleyin"));
                }
            }
        };
    }

    /**
     * Yapılandırma dosyalarında sır yok (ADR-0045): {@code application.yaml} ve her {@code application-<profil>.yaml}.
     * Parola ve gizli anahtar ortamdan gelir (ortam değişkeni ya da {@code /run/secrets}); dosyada yalnızca yer tutucu
     * ({@code ${...}}) durabilir. Profil dosyası depoya girer, imaja girer: içindeki sır herkesindir.
     *
     * <p>Sınıflar değil dosyalar taranır; kural servisin {@code ArchitectureTest}'iyle birlikte çalışır.
     */
    @ArchTest
    public static void configurationHoldsNoSecrets(JavaClasses classes) {
        List<String> secrets = ConfigurationSecrets.find(Thread.currentThread().getContextClassLoader());
        if (!secrets.isEmpty()) {
            throw new AssertionError(
                    "Yapılandırmada sır yazılı; ortamdan verin (ADR-0045):\n  " + String.join("\n  ", secrets));
        }
    }

    /**
     * Göçler var olan bir tabloya indeksi kilitlemeden kurar (ADR-0052): {@code CREATE INDEX CONCURRENTLY}, tekil kısıt
     * için {@code ADD CONSTRAINT ... UNIQUE USING INDEX}. Düz {@code CREATE INDEX} indeks bitene kadar tabloya yazmayı
     * durdurur; yalnızca aynı göçte açılan (boş) tabloda serbest. Partition'lı tabloda {@code CONCURRENTLY} yok: indeks
     * önce {@code ON ONLY} ile üst tabloya, sonra her partition'a {@code CONCURRENTLY} ile kurulup bağlanır. Partition
     * adları aya göre olduğundan bu bir Java göçüdür (işlem dışında; örnek booking'in {@code ExpiryDueIndexMigration}'ı,
     * ADR-0092): kural yalnızca SQL dosyalarını okur.
     *
     * <p>Sınıflar değil {@code db/migration} altındaki dosyalar taranır; veritabanı olmayan serviste kural boş geçer.
     */
    @ArchTest
    public static void migrationsBuildIndexesWithoutLocking(JavaClasses classes) {
        List<String> locking = MigrationIndexes.find(Thread.currentThread().getContextClassLoader());
        if (!locking.isEmpty()) {
            throw new AssertionError("Göç var olan tabloya kilitleyerek indeks kuruyor; CONCURRENTLY kullanın"
                    + " (ADR-0052):\n  " + String.join("\n  ", locking));
        }
    }

    private static JavaClass topLevelClass(JavaClass javaClass) {
        JavaClass current = javaClass;
        while (current.getEnclosingClass().isPresent()) {
            current = current.getEnclosingClass().get();
        }
        return current;
    }
}
