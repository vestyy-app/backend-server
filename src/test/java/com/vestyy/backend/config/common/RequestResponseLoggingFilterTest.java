package com.vestyy.backend.config.common;

import static org.junit.jupiter.api.Assertions.*;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.vestyy.backend.security.auth.ApiAuthenticationInterceptor;
import com.vestyy.backend.security.auth.StoreContext;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestResponseLoggingFilterTest {
    private final RequestResponseLoggingFilter filter = new RequestResponseLoggingFilter();
    private final Logger logger = (Logger) LoggerFactory.getLogger(RequestResponseLoggingFilter.class);
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void captureLogs() {
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void cleanUp() {
        logger.detachAppender(logs);
        logs.stop();
        MDC.remove("requestId");
        MDC.remove("userId");
        MDC.remove("storeId");
        MDC.remove("trace_id");
    }

    @Test
    void logsValidatedIdentityDurationAndRequestIdWithoutBodiesOrQueryStrings() throws Exception {
        UUID requestId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID storeId = UUID.randomUUID();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/listings");
        request.addHeader("X-Request-Id", requestId.toString());
        request.setQueryString("secret=query-secret");
        request.setContent("request-secret".getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (incoming, outgoing) -> {
            assertEquals(requestId.toString(), MDC.get("requestId"));
            assertEquals(
                    "request-secret", new String(incoming.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
            incoming.setAttribute(ApiAuthenticationInterceptor.LOG_USER_ID_ATTRIBUTE, userId);
            incoming.setAttribute(ApiAuthenticationInterceptor.LOG_STORE_ID_ATTRIBUTE, storeId);
            ((HttpServletResponse) outgoing).setStatus(201);
            outgoing.getOutputStream().write("response-secret".getBytes(StandardCharsets.UTF_8));
        });

        assertEquals(requestId.toString(), response.getHeader("X-Request-Id"));
        assertEquals("response-secret", response.getContentAsString());
        assertNull(MDC.get("requestId"));
        assertEquals(2, logs.list.size());
        for (ILoggingEvent event : logs.list) {
            String message = event.getFormattedMessage();
            assertTrue(message.contains("POST /api/listings"));
            assertTrue(message.contains("Request ID: " + requestId));
            assertTrue(message.contains("User ID: " + userId));
            assertTrue(message.contains("Store ID: " + storeId));
            assertFalse(message.contains("secret"));
        }
        assertTrue(logs.list.get(0).getFormattedMessage().contains("Payload Length: 14 bytes"));
        String responseLog = logs.list.get(1).getFormattedMessage();
        assertTrue(responseLog.contains("Status: 201"));
        assertTrue(responseLog.matches(".*Duration: [0-9]+ ms.*"));
        assertTrue(responseLog.contains("Payload Length: 15 bytes"));
    }

    @Test
    void generatesRequestIdForAnonymousDeniedRequestsAndIgnoresUnvalidatedStoreHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/listings");
        request.addHeader(StoreContext.HEADER, UUID.randomUUID().toString());
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (incoming, outgoing) -> ((HttpServletResponse) outgoing).setStatus(401));

        String requestId = Objects.requireNonNull(response.getHeader("X-Request-Id"));
        assertDoesNotThrow(() -> UUID.fromString(requestId));
        assertTrue(logs.list.get(1).getFormattedMessage().contains("User ID: - | Store ID: - | Status: 401"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/actuator/health",
                "/actuator/health/",
                "/actuator/health/liveness",
                "/actuator/health/readiness"
            })
    void omitsHealthLogsWhilePreservingRequestIdMdcAndResponse(String path) throws Exception {
        String requestId = UUID.randomUUID().toString();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/vestyy" + path);
        request.setContextPath("/vestyy");
        request.addHeader("X-Request-Id", requestId);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MDC.put("requestId", "outer-request");

        filter.doFilter(request, response, (incoming, outgoing) -> {
            assertEquals(requestId, MDC.get("requestId"));
            ((HttpServletResponse) outgoing).setStatus(503);
            outgoing.getOutputStream().write("{\"status\":\"DOWN\"}".getBytes(StandardCharsets.UTF_8));
        });

        assertTrue(logs.list.isEmpty());
        assertEquals(requestId, response.getHeader("X-Request-Id"));
        assertEquals("outer-request", MDC.get("requestId"));
        assertEquals(503, response.getStatus());
        assertEquals("{\"status\":\"DOWN\"}", response.getContentAsString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/healthcheck", "/actuator/healthiness", "/api/actuator/health", "/actuator/info"})
    void continuesLoggingPathsOutsideHealthEndpoints(String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (incoming, outgoing) -> {});

        assertEquals(2, logs.list.size());
        assertTrue(logs.list.getFirst().getFormattedMessage().contains("GET " + path));
    }

    @ParameterizedTest
    @ValueSource(strings = {"untrusted-client-value", "1-1-1-1-1", "injected\r\nlog"})
    void replacesInvalidRequestIds(String untrustedId) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Request-Id", untrustedId);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (incoming, outgoing) -> {});

        String requestId = Objects.requireNonNull(response.getHeader("X-Request-Id"));
        assertDoesNotThrow(() -> UUID.fromString(requestId));
        assertNotEquals(untrustedId, response.getHeader("X-Request-Id"));
        for (ILoggingEvent event : logs.list) {
            assertFalse(event.getFormattedMessage().contains(untrustedId));
        }
    }

    @Test
    void replacesDuplicateRequestIdsAndRestoresMdcAfterFailure() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String suppliedId = UUID.randomUUID().toString();
        request.addHeader("X-Request-Id", suppliedId);
        request.addHeader("X-Request-Id", UUID.randomUUID().toString());
        MockHttpServletResponse response = new MockHttpServletResponse();
        MDC.put("requestId", "outer-request");

        assertThrows(
                ServletException.class,
                () -> filter.doFilter(request, response, (incoming, outgoing) -> {
                    assertNotEquals(suppliedId, MDC.get("requestId"));
                    throw new ServletException("failure");
                }));

        assertNotEquals(suppliedId, response.getHeader("X-Request-Id"));
        assertEquals("outer-request", MDC.get("requestId"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void isolatesIdentityMdcAndPreservesTraceContext(boolean fail) throws Exception {
        Map<String, String> outerContext = Map.of(
                "requestId",
                "outer-request",
                "userId",
                "outer-user",
                "storeId",
                "outer-store",
                "trace_id",
                "agent-trace");
        MDC.setContextMap(outerContext);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/listings");
        MockHttpServletResponse response = new MockHttpServletResponse();
        jakarta.servlet.FilterChain chain = (incoming, outgoing) -> {
            assertNull(MDC.get("userId"));
            assertNull(MDC.get("storeId"));
            assertEquals("agent-trace", MDC.get("trace_id"));
            MDC.put("userId", UUID.randomUUID().toString());
            MDC.put("storeId", UUID.randomUUID().toString());
            if (fail) {
                throw new ServletException("failure");
            }
        };
        if (fail) {
            assertThrows(ServletException.class, () -> filter.doFilter(request, response, chain));
        } else {
            filter.doFilter(request, response, chain);
        }
        assertEquals(outerContext, MDC.getCopyOfContextMap());

        MDC.clear();
        filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (incoming, outgoing) -> {
            assertNull(MDC.get("userId"));
            assertNull(MDC.get("storeId"));
            MDC.put("userId", UUID.randomUUID().toString());
            MDC.put("storeId", UUID.randomUUID().toString());
        });
        assertNull(MDC.get("requestId"));
        assertNull(MDC.get("userId"));
        assertNull(MDC.get("storeId"));
    }
}
