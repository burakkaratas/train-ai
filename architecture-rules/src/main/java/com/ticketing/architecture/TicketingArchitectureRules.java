package com.ticketing.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.Architectures.onionArchitecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.GeneralCodingRules;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;

/**
 * Tüm servislerin uyduğu mimari kurallar (ADR-0010).
 *
 * <p>Her servis bu kuralları kendi test kodunda tek satırla çalıştırır:
 *
 * <pre>{@code
 * @AnalyzeClasses(packagesOf = EventServiceApplication.class, importOptions = ImportOption.DoNotIncludeTests.class)
 * class ArchitectureTest {
 *     @ArchTest
 *     static final ArchTests TICKETING = ArchTests.in(TicketingArchitectureRules.class);
 * }
 * }</pre>
 *
 * <p>Paket düzeni (hexagonal, "ports and adapters"):
 *
 * <pre>
 * com.ticketing.&lt;servis&gt;
 * ├── domain/                 iş kuralları; Spring, JPA, Jackson yok
 * ├── application/
 * │   ├── port/in/            use case arayüzleri (dışarıdan içeriye)
 * │   ├── port/out/           domain'in dış dünyadan istekleri (DB, başka servis)
 * │   └── service/            use case'lerin gerçekleştirimi
 * └── adapter/
 *     ├── in/web/             REST controller'lar
 *     └── out/...             port/out gerçekleştirimleri (persistence, http istemcisi)
 * </pre>
 *
 * <p>Bağımlılık yalnızca içeriye doğrudur: {@code adapter -> application -> domain}. Gelen ve giden adapter'lar
 * birbirini tanımaz.
 */
public final class TicketingArchitectureRules {

    private TicketingArchitectureRules() {}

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
            .resideInAnyPackage("org.springframework..", "jakarta.persistence..", "tools.jackson..", "com.fasterxml..")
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
     * Her sınıf @NullMarked bir pakette (veya kendisi @NullMarked) olmalı. NullAway sadece @NullMarked kodu denetler
     * (ADR-0009, OnlyNullMarked): package-info.java dosyası unutulan bir paket sessizce denetim dışı kalırdı.
     */
    @ArchTest
    public static final ArchRule CODE_IS_NULL_MARKED = classes()
            .that()
            .resideInAPackage("com.ticketing..")
            .and()
            .doNotHaveSimpleName("package-info")
            .should(beNullMarked())
            .because(
                    "NullAway sadece @NullMarked kodu denetler; eksik package-info.java bir boşluk bırakır (ADR-0009)");

    /** Bağımlılıklar constructor ile verilir: alan enjeksiyonu test edilemez ve final alanlara izin vermez. */
    @ArchTest
    // Alanı hiç olmayan bir serviste (ör. sadece Application sınıfı) kural "hiçbir şey denetlemedi" diye kırılmasın:
    // ArchUnit, varsayılan olarak boş geçen kuralı hata sayar (yanlış yazılmış paket deseni sessizce geçmesin diye).
    public static final ArchRule NO_FIELD_INJECTION =
            GeneralCodingRules.NO_CLASSES_SHOULD_USE_FIELD_INJECTION.allowEmptyShould(true);

    /** Loglama SLF4J üzerinden (step-01.19): java.util.logging kullanılmaz. */
    @ArchTest
    public static final ArchRule NO_JAVA_UTIL_LOGGING = GeneralCodingRules.NO_CLASSES_SHOULD_USE_JAVA_UTIL_LOGGING;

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

    private static JavaClass topLevelClass(JavaClass javaClass) {
        JavaClass current = javaClass;
        while (current.getEnclosingClass().isPresent()) {
            current = current.getEnclosingClass().get();
        }
        return current;
    }
}
