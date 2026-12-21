package com.example.scheduler.appointment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OpeningHoursTest {

  private static final OpeningWindow EIGHT_TO_SIX =
      new OpeningWindow(LocalTime.of(8, 0), LocalTime.of(18, 0));

  /**
   * Open 08:00-18:00 London time on Monday and on Sunday 2030-03-31, when clocks move from GMT to
   * BST, and Saturday until 23:59, to reach midnight; closed on Tuesday.
   */
  private static final OpeningHours HOURS =
      new OpeningHours(
          ZoneId.of("Europe/London"),
          Map.of(
              DayOfWeek.MONDAY, EIGHT_TO_SIX,
              DayOfWeek.SUNDAY, EIGHT_TO_SIX,
              DayOfWeek.SATURDAY, new OpeningWindow(LocalTime.of(8, 0), LocalTime.of(23, 59))));

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "starts at opening and ends at closing, 2030-01-07T08:00:00Z, 2030-01-07T18:00:00Z, true",
    "starts before opening, 2030-01-07T07:59:00Z, 2030-01-07T09:00:00Z, false",
    "ends after closing, 2030-01-07T17:30:00Z, 2030-01-07T18:30:00Z, false",
    "closed weekday, 2030-01-08T10:00:00Z, 2030-01-08T11:00:00Z, false",
    "crosses midnight into another day, 2030-01-05T23:30:00Z, 2030-01-06T00:30:00Z, false",
    // On the change day London is UTC+1: 07:00Z is 08:00 local, 17:30Z is 18:30 local.
    "daylight-saving day uses that day's offset, 2030-03-31T07:00:00Z, 2030-03-31T08:00:00Z, true",
    "daylight-saving day end after closing, 2030-03-31T16:30:00Z, 2030-03-31T17:30:00Z, false",
  })
  @DisplayName("BR-3: a slot is inside only if it lies within one window of one local day")
  void containsOnlySlotsInsideOneWindow(String caseName, Instant start, Instant end, boolean in) {
    assertThat(HOURS.contains(new TimeSlot(start, end))).isEqualTo(in);
  }
}
