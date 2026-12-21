package com.example.scheduler.appointment.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BookingMetricsTest {

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final BookingMetrics metrics = new BookingMetrics(registry);

  @Test
  @DisplayName("Lost races count under the constraint they lost on, or deadlock")
  void countsConflictsByConstraint() {
    BookingProgress progress = new BookingProgress();
    for (String reason :
        new String[] {"appointment_no_bay_overlap", "appointment_no_bay_overlap", "deadlock"}) {
      progress.attemptStarted();
      progress.slotTaken(reason);
    }

    metrics.record(Optional.of(BookingOutcome.SLOT_UNAVAILABLE), progress);

    assertThat(conflicts("appointment_no_bay_overlap")).isEqualTo(2);
    assertThat(conflicts("deadlock")).isEqualTo(1);
    assertThat(registry.find(BookingMetrics.CONFLICTS).counters()).hasSize(2);
  }

  @Test
  @DisplayName("Attempts are recorded per request that reached the attempts, with their number")
  void recordsAttemptsOfRequestsThatTried() {
    BookingProgress tried = new BookingProgress();
    tried.attemptStarted();
    tried.attemptStarted();

    metrics.record(Optional.of(BookingOutcome.CREATED), tried);
    metrics.record(Optional.of(BookingOutcome.NOT_FOUND), new BookingProgress());

    var attempts = registry.get(BookingMetrics.ATTEMPTS).summary();
    assertThat(attempts.count()).isEqualTo(1);
    assertThat(attempts.totalAmount()).isEqualTo(2);
  }

  @Test
  @DisplayName("A request without an outcome is not counted in booking.requests")
  void skipsRequestsWithoutOutcome() {
    metrics.record(Optional.empty(), new BookingProgress());

    assertThat(registry.find(BookingMetrics.REQUESTS).counters()).isEmpty();
  }

  private double conflicts(String constraint) {
    return registry.get(BookingMetrics.CONFLICTS).tag("constraint", constraint).counter().count();
  }
}
