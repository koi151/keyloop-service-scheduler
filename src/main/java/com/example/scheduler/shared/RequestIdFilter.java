package com.example.scheduler.shared;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Gives every request an id: the client's {@code X-Request-Id} if it sent a usable one, else a new
 * UUID. The id is put in the logging context (MDC) for every log line of the request and echoed in
 * the response (spec NFR-3).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestIdFilter extends OncePerRequestFilter {

  static final String HEADER = "X-Request-Id";

  /** MDC key, and so the field name in the JSON log lines. */
  static final String MDC_KEY = "requestId";

  /** Visible ASCII, no spaces, at most 128 characters: anything else is replaced. */
  private static final Pattern USABLE = Pattern.compile("[\\x21-\\x7E]{1,128}");

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String requestId = usableOrNew(request.getHeader(HEADER));
    response.setHeader(HEADER, requestId);
    try (MDC.MDCCloseable _ = MDC.putCloseable(MDC_KEY, requestId)) {
      chain.doFilter(request, response);
    }
  }

  private static String usableOrNew(@Nullable String header) {
    if (header != null && USABLE.matcher(header).matches()) {
      return header;
    }
    return UUID.randomUUID().toString();
  }
}
