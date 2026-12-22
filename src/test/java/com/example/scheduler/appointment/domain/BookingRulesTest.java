package com.example.scheduler.appointment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BookingRulesTest {

  private static final Instant NOW = Instant.parse("2031-06-02T10:00:00Z");

  /** 366 days later: a calendar year, with a 29 February in it. */
  private static final Instant ONE_YEAR_LATER = Instant.parse("2032-06-02T10:00:00Z");

  @Test
  @DisplayName("BR-2: a start equal to now is rejected; it must be strictly later")
  void rejectsStartEqualToNow() {
    assertThatThrownBy(() -> plan(NOW))
        .isInstanceOfSatisfying(
            BookingRuleException.class,
            e -> assertThat(e.type().name()).isEqualTo("start-not-in-future"));
  }

  @Test
  @DisplayName(
      "AC-23, BR-12: a start exactly one year from now is accepted, a microsecond later is not")
  void acceptsStartUpToOneYearFromNow() {
    assertThat(plan(ONE_YEAR_LATER).slot().start()).isEqualTo(ONE_YEAR_LATER);

    assertThatThrownBy(() -> plan(ONE_YEAR_LATER.plusNanos(1000)))
        .isInstanceOfSatisfying(
            BookingRuleException.class,
            e -> assertThat(e.type().name()).isEqualTo("start-too-far-ahead"));
  }

  /** Plans a one-hour booking on a day (Monday or Wednesday) the dealership is always open. */
  private static PlannedBooking plan(Instant start) {
    CustomerId customer = new CustomerId(UUID.randomUUID());
    BookingRequest request =
        new BookingRequest(
            customer,
            new VehicleId(UUID.randomUUID()),
            new ServiceTypeId(UUID.randomUUID()),
            new DealershipId(UUID.randomUUID()),
            start);
    OpeningWindow allDay = new OpeningWindow(LocalTime.MIN, LocalTime.MAX);
    OpeningHours openingHours =
        new OpeningHours(
            ZoneOffset.UTC, Map.of(DayOfWeek.MONDAY, allDay, DayOfWeek.WEDNESDAY, allDay));
    return BookingRules.plan(request, Duration.ofHours(1), openingHours, customer, NOW);
  }
}
