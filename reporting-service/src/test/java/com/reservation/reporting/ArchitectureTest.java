package com.reservation.reporting;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;

import com.reservation.architecture.ReservationArchitectureRules;
import com.reservation.reporting.application.port.in.Reconciliations;
import com.reservation.reporting.application.port.out.OwnerTotals;
import com.reservation.reporting.application.port.out.ReconciliationLock;
import com.reservation.reporting.domain.ReportScope;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.junit.ArchTests;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.util.List;

/**
 * Ortak mimari kurallar (ADR-0010) bu servisin üretim koduna uygulanır; ek olarak raporların kapsam kuralı (ADR-0081).
 */
@AnalyzeClasses(packagesOf = ReportingServiceApplication.class, importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchTests RESERVATION = ArchTests.in(ReservationArchitectureRules.class);

    /**
     * Bir şey döndüren her port metodu (rapor, okuma modeli) kapsamla başlar: kapsamı unutan bir rapor yazılamaz,
     * sağlayıcı başkasının satırını göremez. Kural yalnızca bu serviste: {@code ReportScope} raporların kavramı.
     */
    @ArchTest
    static final ArchRule REPORT_PORTS_TAKE_THE_SCOPE_FIRST = methods()
            .that()
            .areDeclaredInClassesThat()
            .resideInAnyPackage("..application.port.in..", "..application.port.out..")
            .and()
            .areDeclaredInClassesThat()
            .areInterfaces()
            .and()
            .areDeclaredInClassesThat(
                    not(belongToAnyOf(Reconciliations.class, OwnerTotals.class, ReconciliationLock.class)))
            .and()
            .doNotHaveRawReturnType(void.class)
            .should(takeTheScopeFirst())
            .because(
                    "rapor kimin satırlarını okuduğunu kapsamdan bilir; kapsamsız sorgu her sağlayıcıyı okur (ADR-0081)."
                            + " Yazan portlar (okuma modelinin beslenmesi, ADR-0082) bir şey döndürmez, kapsamları yok."
                            + " Mutabakatın okuma modeline dokunmayan portları (sahiplerin toplamı, günün kilidi, yalnızca"
                            + " yöneticinin tetiklediği tur) dışarıda; okuma modelini okuyan ReconciliationReadModel kuralda"
                            + " (ADR-0087)");

    private static ArchCondition<JavaMethod> takeTheScopeFirst() {
        return new ArchCondition<>("take ReportScope as the first parameter") {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                List<JavaClass> parameters = method.getRawParameterTypes();
                if (parameters.isEmpty() || !parameters.getFirst().isEquivalentTo(ReportScope.class)) {
                    events.add(SimpleConditionEvent.violated(
                            method, method.getFullName() + ": ilk argüman ReportScope değil"));
                }
            }
        };
    }
}
