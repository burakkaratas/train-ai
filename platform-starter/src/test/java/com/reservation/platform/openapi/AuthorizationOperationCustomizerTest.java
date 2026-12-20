package com.reservation.platform.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.method.HandlerMethod;

class AuthorizationOperationCustomizerTest {

    private final AuthorizationOperationCustomizer customizer =
            new AuthorizationOperationCustomizer(RoleHierarchyImpl.withDefaultRolePrefix()
                    .role("ADMIN")
                    .implies("PROVIDER")
                    .role("PROVIDER")
                    .implies("CUSTOMER")
                    .build());

    @SuppressWarnings("unused") // Metotlar yansıma ile okunur.
    static class SampleController {

        @PreAuthorize("hasRole('CUSTOMER')")
        void read() {}

        @PreAuthorize("hasRole('ADMIN')")
        void diagnose() {}

        @PreAuthorize("hasAnyRole('CUSTOMER', 'SERVICE')")
        void readOrService() {}

        @PreAuthorize("hasAnyRole('ADMIN','AUDITOR')")
        void audit() {}

        @PreAuthorize("isAuthenticated()")
        void me() {}

        @PreAuthorize("hasRole('PROVIDER') and #id != null")
        void custom() {}

        @PreAuthorize("hasAnyRole('ADMIN', auditor)")
        void malformed() {}

        void undeclared() {}
    }

    @PreAuthorize("hasRole('PROVIDER')")
    @SuppressWarnings("unused")
    static class ClassLevelController {
        void manage() {}
    }

    @Test
    void rolesAreComputedFromTheHierarchy() {
        Operation operation = customize(SampleController.class, "read", new Operation());

        assertThat(operation.getExtensions())
                .containsEntry(
                        AuthorizationOperationCustomizer.ROLES_EXTENSION,
                        java.util.List.of("CUSTOMER", "PROVIDER", "ADMIN"));
        assertThat(operation.getDescription()).isEqualTo("**Yetki:** CUSTOMER, PROVIDER, ADMIN");
    }

    /** ADR-0057: servislere de açılan okuma. Her rolün ulaştıkları birleşir, sıra Roles.ALL'ın. */
    @Test
    void anyOfSeveralRolesIsTheUnionOfWhatEachReaches() {
        Operation operation = customize(SampleController.class, "readOrService", new Operation());

        assertThat(operation.getExtensions())
                .containsEntry(
                        AuthorizationOperationCustomizer.ROLES_EXTENSION,
                        java.util.List.of("CUSTOMER", "PROVIDER", "ADMIN", "SERVICE"));
        assertThat(operation.getDescription()).isEqualTo("**Yetki:** CUSTOMER, PROVIDER, ADMIN, SERVICE");
    }

    /** Bilinmeyen rol de görünür, boşluksuz yazılsa bile. */
    @Test
    void anUnknownRoleAmongSeveralIsKept() {
        Operation operation = customize(SampleController.class, "audit", new Operation());

        assertThat(operation.getExtensions())
                .containsEntry(AuthorizationOperationCustomizer.ROLES_EXTENSION, java.util.List.of("ADMIN", "AUDITOR"));
    }

    @Test
    void topRoleReachesOnlyItself() {
        Operation operation = customize(SampleController.class, "diagnose", new Operation());

        assertThat(operation.getExtensions())
                .containsEntry(AuthorizationOperationCustomizer.ROLES_EXTENSION, java.util.List.of("ADMIN"));
    }

    @Test
    void authenticatedOnlyAndCustomExpressionsAreWrittenAsTheyAre() {
        assertThat(customize(SampleController.class, "me", new Operation()).getDescription())
                .contains("geçerli token yeter");
        Operation custom = customize(SampleController.class, "custom", new Operation());
        assertThat(custom.getDescription()).contains("`hasRole('PROVIDER') and #id != null`");
        assertThat(custom.getExtensions()).isNull();
        // Listede tırnaksız bir öğe: ifade rol listesi sayılmaz, olduğu gibi yazılır.
        Operation malformed = customize(SampleController.class, "malformed", new Operation());
        assertThat(malformed.getDescription()).contains("`hasAnyRole('ADMIN', auditor)`");
        assertThat(malformed.getExtensions()).isNull();
    }

    @Test
    void classLevelRuleIsUsedWhenMethodHasNone() {
        assertThat(customize(ClassLevelController.class, "manage", new Operation())
                        .getDescription())
                .isEqualTo("**Yetki:** PROVIDER, ADMIN");
    }

    @Test
    void existingDescriptionIsKeptAndSecurityResponsesAreAdded() {
        var operation = new Operation().description("Taslak oluşturur.");

        customize(SampleController.class, "read", operation);

        assertThat(operation.getDescription()).isEqualTo("Taslak oluşturur.\n\n**Yetki:** CUSTOMER, PROVIDER, ADMIN");
        assertThat(operation.getResponses()).containsKeys("401", "403");
    }

    @Test
    void responsesWrittenOnTheEndpointWin() {
        var own = new ApiResponse().description("Kendi açıklamam");
        var operation = new Operation().responses(new ApiResponses().addApiResponse("403", own));

        customize(SampleController.class, "read", operation);

        assertThat(operation.getResponses().get("403")).isSameAs(own);
    }

    @Test
    void endpointWithoutRuleIsNotTouched() {
        Operation operation = customize(SampleController.class, "undeclared", new Operation());

        assertThat(operation.getDescription()).isNull();
        assertThat(operation.getResponses()).isNull();
    }

    private Operation customize(Class<?> controller, String method, Operation operation) {
        try {
            var handler = new HandlerMethod(
                    controller.getDeclaredConstructor().newInstance(), controller.getDeclaredMethod(method));
            return customizer.customize(operation, handler);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
