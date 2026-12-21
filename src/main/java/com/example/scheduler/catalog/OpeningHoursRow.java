package com.example.scheduler.catalog;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.LocalTime;

@Embeddable
class OpeningHoursRow {

  /** ISO weekday, 1 = Monday. */
  @Column(name = "day_of_week", nullable = false)
  private short dayOfWeek;

  @Column(name = "opens_at", nullable = false)
  private LocalTime opensAt;

  @Column(name = "closes_at", nullable = false)
  private LocalTime closesAt;

  protected OpeningHoursRow() {}

  short dayOfWeek() {
    return dayOfWeek;
  }

  LocalTime opensAt() {
    return opensAt;
  }

  LocalTime closesAt() {
    return closesAt;
  }
}
