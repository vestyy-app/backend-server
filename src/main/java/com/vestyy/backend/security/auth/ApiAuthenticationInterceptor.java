package com.vestyy.backend.security.auth;

import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.store.StoreRepository;
import com.vestyy.backend.repository.user.UserRepository;
import com.vestyy.backend.security.auth.annotations.AuthRequired;
import com.vestyy.backend.security.auth.annotations.CanManageStore;
import com.vestyy.backend.security.auth.annotations.ProRequired;
import com.vestyy.backend.security.auth.annotations.StoreOwner;
import com.vestyy.backend.service.permission.PermissionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.MDC;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

@RequiredArgsConstructor
public class ApiAuthenticationInterceptor implements HandlerInterceptor {

    public static final String LOG_USER_ID_ATTRIBUTE = ApiAuthenticationInterceptor.class.getName() + ".logUserId";
    public static final String LOG_STORE_ID_ATTRIBUTE = ApiAuthenticationInterceptor.class.getName() + ".logStoreId";

    private final UserRepository users;
    private final StoreRepository stores;
    private final PermissionService permissions;

    public ApiAuthenticationInterceptor(UserRepository users, StoreRepository stores) {
        this(users, stores, null);
    }

    public ApiAuthenticationInterceptor(UserRepository users) {
        this(users, null);
    }

    private final AuthenticationTrustResolver trustResolver = new AuthenticationTrustResolverImpl();
    private final BearerTokenAuthenticationEntryPoint entryPoint = new BearerTokenAuthenticationEntryPoint();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        MDC.remove("userId");
        MDC.remove("storeId");
        if (!(handler instanceof HandlerMethod method)) {
            return true;
        }

        ProRequired policy = AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), ProRequired.class);
        if (policy == null) {
            policy = AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), ProRequired.class);
        }
        AuthRequired authPolicy = AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), AuthRequired.class);
        if (authPolicy == null) {
            authPolicy = AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), AuthRequired.class);
        }
        CanManageStore storePolicy =
                AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), CanManageStore.class);
        if (storePolicy == null) {
            storePolicy = AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), CanManageStore.class);
        }
        StoreOwner ownerPolicy = AnnotatedElementUtils.findMergedAnnotation(method.getMethod(), StoreOwner.class);
        if (ownerPolicy == null) {
            ownerPolicy = AnnotatedElementUtils.findMergedAnnotation(method.getBeanType(), StoreOwner.class);
        }
        if (policy == null && authPolicy == null && storePolicy == null && ownerPolicy == null) {
            return true;
        }

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!trustResolver.isAuthenticated(authentication)) {
            entryPoint.commence(request, response, null);
            return false;
        }
        Optional<User> currentUser = findUser(authentication);
        if (currentUser.isEmpty() || !isCurrentSession(authentication, currentUser.get())) {
            entryPoint.commence(request, response, null);
            return false;
        }
        User user = currentUser.get();
        request.setAttribute(LOG_USER_ID_ATTRIBUTE, user.getId());
        MDC.put("userId", user.getId().toString());
        if (policy != null && user.getAccountType() != AccountType.PRO) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return false;
        }
        try {
            Store store = StoreContext.resolve(request, user, stores);
            boolean storeRequired =
                    policy != null ? policy.storeRequired() : authPolicy != null && authPolicy.storeRequired();
            if (storeRequired && store == null) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return false;
            }
            request.setAttribute(StoreContext.ACTIVE_STORE_ATTRIBUTE, store);
            if (store != null) {
                request.setAttribute(LOG_STORE_ID_ATTRIBUTE, store.getId());
                MDC.put("storeId", store.getId().toString());
            }
            if (storePolicy != null || ownerPolicy != null) {
                String idParameter =
                        ownerPolicy != null ? ownerPolicy.storeIdParameter() : storePolicy.storeIdParameter();
                Object variables = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
                Object rawId = variables instanceof Map<?, ?> paths ? paths.get(idParameter) : null;
                UUID targetId;
                try {
                    targetId =
                            rawId == null ? (store == null ? null : store.getId()) : UUID.fromString(rawId.toString());
                } catch (IllegalArgumentException invalid) {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    return false;
                }
                if (targetId == null || permissions == null) {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    return false;
                }
                if (ownerPolicy != null) {
                    permissions.requireStoreOwner(targetId);
                } else {
                    permissions.requireStore(targetId, storePolicy.value());
                }
                request.setAttribute(LOG_STORE_ID_ATTRIBUTE, targetId);
                MDC.put("storeId", targetId.toString());
            }
            return true;
        } catch (ResponseStatusException denied) {
            response.setStatus(denied.getStatusCode().value());
            return false;
        }
    }

    private Optional<User> findUser(Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof Jwt jwt)) {
            return users.findByEmail(authentication.getName());
        }
        try {
            UUID id = UUID.fromString(jwt.getSubject());
            return id.toString().equalsIgnoreCase(jwt.getSubject()) ? users.findById(id) : Optional.empty();
        } catch (IllegalArgumentException | NullPointerException invalidSubject) {
            return Optional.empty();
        }
    }

    private boolean isCurrentSession(Authentication authentication, User user) {
        if (!(authentication.getPrincipal() instanceof Jwt jwt) || user.getPasswordChangedAt() == null) {
            return true;
        }
        Instant authenticatedAt = jwt.hasClaim("auth_time") ? jwt.getClaimAsInstant("auth_time") : jwt.getIssuedAt();
        return authenticatedAt != null && authenticatedAt.isAfter(user.getPasswordChangedAt());
    }
}
