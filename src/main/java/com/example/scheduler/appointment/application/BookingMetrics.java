package com.example.scheduler.appointment.application;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** The booking metrics of system-design.md Section 8, recorded once per booking request. */
@Component
public class BookingMetrics {

  static final String REQUESTS = "booking.requests";
  static final String ATTEMPTS = "booking.attempts";
  static final String CONFLICTS = "booking.conflicts";

  private final MeterRegistry registry;

  BookingMetrics(MeterRegistry registry) {
    this.registry = registry;
  }

  /**
   * Counts the request under its outcome, if it has one, and records its attempts and lost races.
   * Attempts are recorded only for requests that made one, so their mean shows how often races are
   * lost, not the share of requests rejected earlier.
   */
  public void record(Optional<BookingOutcome> outcome, BookingProgress progress) {
    outcome.ifPresent(present -> registry.counter(REQUESTS, "outcome", present.tag()).increment());
    if (progress.attempts() > 0) {
      registry.summary(ATTEMPTS).record(progress.attempts());
    }
    for (String reason : progress.lostRaces()) {
      registry.counter(CONFLICTS, "constraint", reason).increment();
    }
  }
}
