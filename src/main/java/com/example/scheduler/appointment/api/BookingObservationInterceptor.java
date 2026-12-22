package com.example.scheduler.appointment.api;

import com.example.scheduler.appointment.application.BookingMetrics;
import com.example.scheduler.appointment.application.BookingOutcome;
import com.example.scheduler.appointment.application.BookingProgress;
import com.example.scheduler.appointment.domain.Appointment;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Observes each booking request (system-design.md Section 8): before the controller runs, it puts a
 * {@link BookingProgress} on the request for the booking service to fill; after the response, it
 * logs one summary line and records the booking metrics. Sitting outside the controller, it also
 * sees requests rejected before the controller method runs, such as a malformed body.
 */
final class BookingObservationInterceptor implements HandlerInterceptor {

  /** Request attribute holding the request's {@link BookingProgress}. */
  static final String PROGRESS = "scheduler.bookingProgress";

  private static final String STARTED_AT = "scheduler.bookingStartedAt";

  private static final Logger LOG = LoggerFactory.getLogger(BookingObservationInterceptor.class);

  private final BookingMetrics metrics;

  BookingObservationInterceptor(BookingMetrics metrics) {
    this.metrics = metrics;
  }

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    // The path also serves OPTIONS; only a POST is a booking.
    if (HttpMethod.POST.matches(request.getMethod())) {
      request.setAttribute(PROGRESS, new BookingProgress());
      request.setAttribute(STARTED_AT, System.nanoTime());
    }
    return true;
  }

  @Override
  public void afterCompletion(
      HttpServletRequest request,
      HttpServletResponse response,
      Object handler,
      @Nullable Exception exception) {
    if (!(request.getAttribute(PROGRESS) instanceof BookingProgress progress)
        || !(request.getAttribute(STARTED_AT) instanceof Long startedAt)) {
      return;
    }
    // ProblemDetailsHandler answers every exception it gets; if even that failed, the exception
    // arrives here with status 200 still set, and the container answers 500.
    int status =
        exception == null ? response.getStatus() : HttpStatus.INTERNAL_SERVER_ERROR.value();
    Optional<BookingOutcome> outcome = outcomeOf(progress, status);
    metrics.record(outcome, progress);
    logSummary(progress, outcome, status, Duration.ofNanos(System.nanoTime() - startedAt));
  }

  /**
   * The service's outcome; a 4xx it never saw is a request Spring rejected before the controller
   * (shape or media type, spec Section 6.1 step 1). A 5xx has no outcome: {@code
   * http.server.requests} counts it.
   */
  private static Optional<BookingOutcome> outcomeOf(BookingProgress progress, int status) {
    return progress.outcome().or(() -> rejectedBeforeService(status));
  }

  private static Optional<BookingOutcome> rejectedBeforeService(int status) {
    return HttpStatusCode.valueOf(status).is4xxClientError()
        ? Optional.of(BookingOutcome.INVALID)
        : Optional.empty();
  }

  private static void logSummary(
      BookingProgress progress, Optional<BookingOutcome> outcome, int status, Duration duration) {
    String outcomeTag = outcome.map(BookingOutcome::tag).orElse("error");
    Optional<Appointment> appointment = progress.appointment();
    if (appointment.isPresent()) {
      LOG.info(
          "booking.finished outcome={} status={} attempts={} appointment={} bay={} technician={}"
              + " durationMs={}",
          outcomeTag,
          status,
          progress.attempts(),
          appointment.get().id().value(),
          appointment.get().bayId().value(),
          appointment.get().technicianId().value(),
          duration.toMillis());
    } else if (progress.problemType().isPresent()) {
      LOG.info(
          "booking.finished outcome={} status={} attempts={} problem={} durationMs={}",
          outcomeTag,
          status,
          progress.attempts(),
          progress.problemType().get(),
          duration.toMillis());
    } else {
      // The service never answered: Spring rejected the request first, or it failed unexpectedly.
      LOG.info(
          "booking.finished outcome={} status={} attempts={} durationMs={}",
          outcomeTag,
          status,
          progress.attempts(),
          duration.toMillis());
    }
  }
}
