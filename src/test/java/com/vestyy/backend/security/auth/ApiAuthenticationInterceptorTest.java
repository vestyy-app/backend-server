package com.vestyy.backend.security.auth;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.store.StoreCapability;
import com.vestyy.backend.entity.user.AccountType;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.repository.store.StoreRepository;
import com.vestyy.backend.repository.user.UserRepository;
import com.vestyy.backend.security.auth.annotations.AuthRequired;
import com.vestyy.backend.security.auth.annotations.CanManageStore;
import com.vestyy.backend.security.auth.annotations.StoreOwner;
import com.vestyy.backend.service.permission.PermissionService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerMapping;

class ApiAuthenticationInterceptorTest {
    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        MDC.remove("userId");
        MDC.remove("storeId");
    }

    @AuthRequired
    public void protectedEndpoint() {}

    @AuthRequired(storeRequired = false)
    public void accountSetupEndpoint() {}

    private boolean allow(Instant issuedAt, Instant authenticatedAt, Instant changedAt) throws Exception {
        UUID id = UUID.randomUUID();
        UserRepository users = mock(UserRepository.class);
        User user = User.builder().id(id).passwordChangedAt(changedAt).build();
        when(users.findById(id)).thenReturn(Optional.of(user));
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(id.toString())
                .issuedAt(issuedAt)
                .claim("auth_time", authenticatedAt.getEpochSecond())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        MockHttpServletResponse response = new MockHttpServletResponse();
        boolean allowed = new ApiAuthenticationInterceptor(users)
                .preHandle(
                        new MockHttpServletRequest(),
                        response,
                        new HandlerMethod(this, getClass().getMethod("protectedEndpoint")));
        if (!allowed) {
            assertEquals(401, response.getStatus());
        }
        return allowed;
    }

    @Test
    void rejectsOldAndRefreshedSessionsAfterReset() throws Exception {
        Instant resetAt = Instant.parse("2026-11-24T12:00:00Z");
        assertFalse(allow(resetAt.minusSeconds(60), resetAt.minusSeconds(60), resetAt));
        assertFalse(allow(resetAt.plusSeconds(60), resetAt.minusSeconds(60), resetAt));
    }

    @Test
    void acceptsNewLoginAndAccountsWithoutPasswordChanges() throws Exception {
        Instant resetAt = Instant.parse("2026-11-24T12:00:00Z");
        assertTrue(allow(resetAt.plusSeconds(1), resetAt.plusSeconds(1), resetAt));
        assertTrue(allow(resetAt, resetAt, null));
    }

    @Test
    void rejectsSessionsForDeletedAccounts() throws Exception {
        UserRepository users = mock(UserRepository.class);
        UUID id = UUID.randomUUID();
        when(users.findById(id)).thenReturn(Optional.empty());
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(id.toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertFalse(new ApiAuthenticationInterceptor(users)
                .preHandle(
                        new MockHttpServletRequest(),
                        response,
                        new HandlerMethod(this, getClass().getMethod("protectedEndpoint"))));
        assertEquals(401, response.getStatus());
        assertNull(MDC.get("userId"));
        assertNull(MDC.get("storeId"));
    }

    @Test
    void proRequestsMayUsePersonalIdentity() throws Exception {
        UserRepository users = mock(UserRepository.class);
        User user = User.builder()
                .id(UUID.randomUUID())
                .accountType(AccountType.PRO)
                .build();
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(user.getId().toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        ApiAuthenticationInterceptor interceptor = new ApiAuthenticationInterceptor(users);
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(
                new MockHttpServletRequest(),
                response,
                new HandlerMethod(this, getClass().getMethod("protectedEndpoint"))));
        assertTrue(interceptor.preHandle(
                new MockHttpServletRequest(),
                new MockHttpServletResponse(),
                new HandlerMethod(this, getClass().getMethod("accountSetupEndpoint"))));
    }

    @Test
    void selectedStoreIsValidatedOnceAndReusedThroughoutTheRequest() throws Exception {
        UserRepository users = mock(UserRepository.class);
        StoreRepository stores = mock(StoreRepository.class);
        User user = User.builder()
                .id(UUID.randomUUID())
                .accountType(AccountType.PRO)
                .build();
        Store store = Store.builder().id(UUID.randomUUID()).owner(user).build();
        when(users.findById(user.getId())).thenReturn(Optional.of(user));
        when(stores.findByIdAndOwnerId(store.getId(), user.getId())).thenReturn(Optional.of(store));
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(user.getId().toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(StoreContext.HEADER, store.getId().toString());
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertTrue(new ApiAuthenticationInterceptor(users, stores)
                .preHandle(
                        request,
                        new MockHttpServletResponse(),
                        new HandlerMethod(this, getClass().getMethod("protectedEndpoint"))));
        UserContext context = new UserContext(users);
        assertEquals(user.getId(), request.getAttribute(ApiAuthenticationInterceptor.LOG_USER_ID_ATTRIBUTE));
        assertEquals(store.getId(), request.getAttribute(ApiAuthenticationInterceptor.LOG_STORE_ID_ATTRIBUTE));
        assertEquals(user.getId().toString(), MDC.get("userId"));
        assertEquals(store.getId().toString(), MDC.get("storeId"));
        assertSame(store, context.getActiveStore());
        assertSame(store, context.getActiveStore());
        verify(stores, times(1)).findByIdAndOwnerId(store.getId(), user.getId());
        verify(users, times(1)).findById(user.getId());
        verifyNoMoreInteractions(stores, users);
    }

    @CanManageStore
    public void storeManagementEndpoint() {}

    @StoreOwner
    public void storeOwnerEndpoint() {}

    @Test
    void storeAnnotationsRequireAuthenticationOnTheirOwn() throws Exception {
        PermissionService permissions = mock(PermissionService.class);
        ApiAuthenticationInterceptor interceptor =
                new ApiAuthenticationInterceptor(mock(UserRepository.class), mock(StoreRepository.class), permissions);
        for (String endpoint : List.of("storeManagementEndpoint", "storeOwnerEndpoint")) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertFalse(interceptor.preHandle(
                    new MockHttpServletRequest(),
                    response,
                    new HandlerMethod(this, getClass().getMethod(endpoint))));
            assertEquals(401, response.getStatus());
        }
        verifyNoInteractions(permissions);
    }

    @Test
    void storeAnnotationsAuthorizeThePathResourceAndEnforceOwnerOnlyOperations() throws Exception {
        UserRepository users = mock(UserRepository.class);
        User manager = User.builder()
                .id(UUID.randomUUID())
                .accountType(AccountType.REGULAR)
                .build();
        when(users.findById(manager.getId())).thenReturn(Optional.of(manager));
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(manager.getId().toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        PermissionService permissions = mock(PermissionService.class);
        UUID target = UUID.randomUUID();
        when(permissions.requireStoreOwner(target)).thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN));
        ApiAuthenticationInterceptor interceptor =
                new ApiAuthenticationInterceptor(users, mock(StoreRepository.class), permissions);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", target.toString()));
        assertTrue(interceptor.preHandle(
                request,
                new MockHttpServletResponse(),
                new HandlerMethod(this, getClass().getMethod("storeManagementEndpoint"))));
        assertEquals(manager.getId(), request.getAttribute(ApiAuthenticationInterceptor.LOG_USER_ID_ATTRIBUTE));
        assertEquals(target, request.getAttribute(ApiAuthenticationInterceptor.LOG_STORE_ID_ATTRIBUTE));
        assertEquals(manager.getId().toString(), MDC.get("userId"));
        assertEquals(target.toString(), MDC.get("storeId"));
        request = new MockHttpServletRequest();
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("id", target.toString()));
        MockHttpServletResponse denied = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(
                request, denied, new HandlerMethod(this, getClass().getMethod("storeOwnerEndpoint"))));
        assertEquals(403, denied.getStatus());
        assertEquals(manager.getId(), request.getAttribute(ApiAuthenticationInterceptor.LOG_USER_ID_ATTRIBUTE));
        assertNull(request.getAttribute(ApiAuthenticationInterceptor.LOG_STORE_ID_ATTRIBUTE));
        assertEquals(manager.getId().toString(), MDC.get("userId"));
        assertNull(MDC.get("storeId"));
        verify(permissions).requireStore(target, StoreCapability.MANAGE_STORE);
        verify(permissions).requireStoreOwner(target);
    }
}
