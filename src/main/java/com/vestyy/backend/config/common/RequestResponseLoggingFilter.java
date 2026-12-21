package com.vestyy.backend.config.common;

import com.vestyy.backend.security.auth.ApiAuthenticationInterceptor;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestResponseLoggingFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final int CONTENT_CACHE_LIMIT = 1024 * 1024; // 1 MB
    private static final List<String> MDC_KEYS = List.of("requestId", "userId", "storeId");

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request, @NonNull HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        long startedAt = System.nanoTime();
        String requestId = resolveRequestId(request);
        Map<String, String> previousContext = new HashMap<>();
        for (String key : MDC_KEYS) {
            previousContext.put(key, MDC.get(key));
            MDC.remove(key);
        }
        MDC.put("requestId", requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);
        ContentCachingRequestWrapper requestWrapper = new ContentCachingRequestWrapper(request, CONTENT_CACHE_LIMIT);
        ContentCachingResponseWrapper responseWrapper = new ContentCachingResponseWrapper(response);
        try {
            filterChain.doFilter(requestWrapper, responseWrapper);
        } finally {
            try {
                if (!isHealthRequest(requestWrapper)) {
                    long durationMs = (System.nanoTime() - startedAt) / 1_000_000;
                    logRequest(requestWrapper, requestId);
                    logResponse(requestWrapper, responseWrapper, requestId, durationMs);
                }
                responseWrapper.copyBodyToResponse();
            } finally {
                for (String key : MDC_KEYS) {
                    String previousValue = previousContext.get(key);
                    if (previousValue == null) {
                        MDC.remove(key);
                    } else {
                        MDC.put(key, previousValue);
                    }
                }
            }
        }
    }

    private boolean isHealthRequest(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return path.equals("/actuator/health") || path.startsWith("/actuator/health/");
    }

    private String resolveRequestId(HttpServletRequest request) {
        List<String> values = Collections.list(request.getHeaders(REQUEST_ID_HEADER));
        if (values.size() == 1) {
            String value = values.getFirst();
            try {
                UUID id = UUID.fromString(value);
                if (id.toString().equalsIgnoreCase(value)) {
                    return id.toString();
                }
            } catch (IllegalArgumentException invalidId) {
                // Generate a safe identifier instead of logging arbitrary client input.
            }
        }
        return UUID.randomUUID().toString();
    }

    private Object userId(HttpServletRequest request) {
        Object id = request.getAttribute(ApiAuthenticationInterceptor.LOG_USER_ID_ATTRIBUTE);
        return id == null ? "-" : id;
    }

    private Object storeId(HttpServletRequest request) {
        Object id = request.getAttribute(ApiAuthenticationInterceptor.LOG_STORE_ID_ATTRIBUTE);
        return id == null ? "-" : id;
    }

    private void logRequest(ContentCachingRequestWrapper request, String requestId) {
        String method = request.getMethod();
        String uri = request.getRequestURI();
        int payloadLength = request.getContentAsByteArray().length;
        log.info(
                "[API Request] {} {} | Request ID: {} | User ID: {} | Store ID: {} | Payload Length: {} bytes",
                method,
                uri,
                requestId,
                userId(request),
                storeId(request),
                payloadLength);
    }

    private void logResponse(
            ContentCachingRequestWrapper request,
            ContentCachingResponseWrapper response,
            String requestId,
            long durationMs) {
        int status = response.getStatus();
        int payloadLength = response.getContentAsByteArray().length;
        log.info(
                "[API Response] {} {} | Request ID: {} | User ID: {} | Store ID: {} | Status: {} | Duration: {} ms | Payload Length: {} bytes",
                request.getMethod(),
                request.getRequestURI(),
                requestId,
                userId(request),
                storeId(request),
                status,
                durationMs,
                payloadLength);
    }
}
