package com.vestyy.backend.config.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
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
        CountingResponseWrapper responseWrapper = new CountingResponseWrapper(response);
        try {
            filterChain.doFilter(requestWrapper, responseWrapper);
            if (!request.isAsyncStarted()) responseWrapper.finishBody();
        } finally {
            try {
                if (!isHealthRequest(requestWrapper)) {
                    long durationMs = (System.nanoTime() - startedAt) / 1_000_000;
                    logRequest(requestWrapper);
                    logResponse(requestWrapper, responseWrapper, durationMs);
                }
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

    private void logRequest(ContentCachingRequestWrapper request) {
        String method = request.getMethod();
        String uri = request.getRequestURI();
        int payloadLength = request.getContentAsByteArray().length;
        log.info("[API Request] {} {} | Payload Length: {}", method, uri, formatPayloadSize(payloadLength));
    }

    private void logResponse(ContentCachingRequestWrapper request, CountingResponseWrapper response, long durationMs) {
        int status = response.getStatus();
        long payloadLength = response.getBytesWritten();
        log.info(
                "[API Response] {} {} | Status: {} | Duration: {} ms | Payload Length: {}",
                request.getMethod(),
                request.getRequestURI(),
                status,
                durationMs,
                formatPayloadSize(payloadLength));
    }

    private String formatPayloadSize(long bytes) {
        // Decimal units: 1 KB = 1,000 bytes and 1 MB = 1,000,000 bytes.
        if (bytes >= 1_000_000) return String.format(Locale.ROOT, "%.3f MB", bytes / 1_000_000.0);
        return String.format(Locale.ROOT, "%.3f KB", bytes / 1_000.0);
    }
}
