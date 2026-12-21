package com.example.scheduler.catalog;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * A dealership's time zone and weekly opening hours. Weekdays without an entry are closed.
 *
 * @param days at most one entry per weekday, in local time of {@code timeZone}
 */
public record DealershipHours(UUID id, ZoneId timeZone, List<Day> days) {

  public DealershipHours {
    days = List.copyOf(days);
  }

  /** The window in which the dealership is open on one weekday. */
  public record Day(DayOfWeek dayOfWeek, LocalTime opensAt, LocalTime closesAt) {}
}
