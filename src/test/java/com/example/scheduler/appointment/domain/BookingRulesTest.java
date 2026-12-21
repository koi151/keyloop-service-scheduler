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

  @Test
  @DisplayName("BR-2: a start equal to now is rejected; it must be strictly later")
  void rejectsStartEqualToNow() {
    Instant now = Instant.parse("2030-01-07T10:00:00Z");
    CustomerId customer = new CustomerId(UUID.randomUUID());
    BookingRequest request =
        new BookingRequest(
            customer,
            new VehicleId(UUID.randomUUID()),
            new ServiceTypeId(UUID.randomUUID()),
            new DealershipId(UUID.randomUUID()),
            now);
    OpeningHours alwaysOpenMonday =
        new OpeningHours(
            ZoneOffset.UTC,
            Map.of(DayOfWeek.MONDAY, new OpeningWindow(LocalTime.MIN, LocalTime.MAX)));

    assertThatThrownBy(
            () -> BookingRules.plan(request, Duration.ofHours(1), alwaysOpenMonday, customer, now))
        .isInstanceOfSatisfying(
            BookingRuleException.class,
            e -> assertThat(e.type().name()).isEqualTo("start-not-in-future"));
  }
}
