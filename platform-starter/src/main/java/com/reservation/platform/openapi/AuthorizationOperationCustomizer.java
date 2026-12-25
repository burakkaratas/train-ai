package com.reservation.platform.openapi;

import com.reservation.platform.security.Roles;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.method.HandlerMethod;

/**
 * Her işlemin yetki kuralını belgeye yazar (ADR-0015). Kural ikinci kez yazılmaz, uç noktadaki {@code @PreAuthorize}'dan
 * okunur: kod değişince belge de değişir, ikisi birbirinden ayrılamaz.
 *
 * <ul>
 *   <li>Açıklamaya "Yetki: CUSTOMER, PROVIDER, ADMIN" satırı eklenir. Roller hiyerarşiden hesaplanır (ADR-0014):
 *       {@code hasRole('CUSTOMER')} yazan uç noktaya PROVIDER ve ADMIN de girer, belge de bunu söyler.
 *       {@code hasAnyRole('CUSTOMER', 'SERVICE')} her rolün ulaştıklarının birleşimidir (ADR-0057: servislere açılan
 *       okumalar).
 *   <li>Aynı bilgi makinenin okuyacağı biçimde {@code x-required-roles} uzantısına yazılır. OpenAPI'de rol için standart
 *       bir alan yoktur ({@code x-} ile başlayan alanlar spesifikasyonun izin verdiği uzantılardır).
 *   <li>401 ve 403 yanıtları eklenir. İkisi de güvenlik zincirinden gelir, controller'da görünmez; belgede yazmazsa
 *       istemci geliştiricisi bu yanıtları hiç bilmez.
 * </ul>
 *
 * <p>{@code Global}: varsa {@code GroupedOpenApi} gruplarına da uygulanır.
 */
final class AuthorizationOperationCustomizer implements GlobalOperationCustomizer {

    static final String ROLES_EXTENSION = "x-required-roles";

    /**
     * Yalnızca rol isteyen basit ifadeler çözülür: {@code hasRole('A')} ve {@code hasAnyRole('A', 'B')}. Diğerleri
     * belgeye olduğu gibi yazılır. Liste virgülle bölünüp her öğe ayrı denetlenir: tekrarlanan bir grup (java:S5998)
     * uzun girdide yığını taşırabilirdi.
     */
    private static final Pattern ROLES = Pattern.compile("has(?:Any)?Role\\(([^()]+)\\)");

    private static final Pattern ROLE = Pattern.compile("\\s*'([A-Z_]+)'\\s*");

    private final RoleHierarchy roleHierarchy;

    AuthorizationOperationCustomizer(RoleHierarchy roleHierarchy) {
        this.roleHierarchy = roleHierarchy;
    }

    @Override
    public Operation customize(Operation operation, HandlerMethod handlerMethod) {
        PreAuthorize rule = findRule(handlerMethod);
        if (rule == null) {
            // Mimari kuralı (ENDPOINTS_DECLARE_AUTHORIZATION) buna izin vermez; yine de belge sessizce yanlış olmasın.
            return operation;
        }
        String expression = rule.value();
        List<String> required = requiredRoles(expression);
        String access;
        if (!required.isEmpty()) {
            List<String> roles = rolesReaching(required);
            operation.addExtension(ROLES_EXTENSION, roles);
            access = String.join(", ", roles);
        } else if ("isAuthenticated()".equals(expression)) {
            access = "geçerli token yeter, rol aranmaz";
        } else {
            access = "`" + expression + "`";
        }
        operation.setDescription(appendLine(operation.getDescription(), "**Yetki:** " + access));

        ApiResponses responses = operation.getResponses() == null ? new ApiResponses() : operation.getResponses();
        responses.putIfAbsent(
                "401",
                new ApiResponse()
                        .content(ProblemSchema.content())
                        .description(
                                "Token yok, geçersiz ya da süresi dolmuş (`PLT-SEC-0001`). Yanıt başlığı: WWW-Authenticate: Bearer"));
        responses.putIfAbsent(
                "403",
                new ApiResponse()
                        .content(ProblemSchema.content())
                        .description(
                                "Token geçerli ama izin yok: rol yetmiyor (`PLT-SEC-0002`) ya da kaynak bu kullanıcıya ait"
                                        + " değil (servisin kendi kodu)"));
        operation.setResponses(responses);
        return operation;
    }

    /** İfade yalnızca rol istiyorsa istenen roller; değilse boş liste. */
    private static List<String> requiredRoles(String expression) {
        var call = ROLES.matcher(expression);
        if (!call.matches()) {
            return List.of();
        }
        List<String> roles = new ArrayList<>();
        for (String item : call.group(1).split(",", -1)) {
            var role = ROLE.matcher(item);
            if (!role.matches()) {
                return List.of();
            }
            roles.add(role.group(1));
        }
        return List.copyOf(roles);
    }

    /** Metottaki kural, yoksa sınıftaki: Spring Security de aynı sırayla arar. */
    private static @Nullable PreAuthorize findRule(HandlerMethod handlerMethod) {
        PreAuthorize onMethod =
                AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getMethod(), PreAuthorize.class);
        return onMethod != null
                ? onMethod
                : AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), PreAuthorize.class);
    }

    /**
     * {@code required} rollerinden birine ulaşan bütün roller: rollerin kendileri ve hiyerarşide onları kapsayanlar,
     * {@link Roles#ALL} sırasıyla.
     */
    private List<String> rolesReaching(List<String> required) {
        List<String> requiredAuthorities =
                required.stream().map(role -> "ROLE_" + role).toList();
        List<String> roles = Roles.ALL.stream()
                .filter(role ->
                        roleHierarchy
                                .getReachableGrantedAuthorities(List.of(new SimpleGrantedAuthority("ROLE_" + role)))
                                .stream()
                                .map(GrantedAuthority::getAuthority)
                                .anyMatch(requiredAuthorities::contains))
                .toList();
        // Bilinmeyen bir rol (Roles'ta olmayan) yazıldıysa en azından kendisi görünsün.
        List<String> unknown =
                required.stream().filter(role -> !Roles.ALL.contains(role)).toList();
        return Stream.concat(roles.stream(), unknown.stream()).toList();
    }

    private static String appendLine(@Nullable String text, String line) {
        return text == null || text.isBlank() ? line : text + "\n\n" + line;
    }
}
