package com.example.scheduler.appointment.domain;

import java.time.Duration;
import java.time.Instant;

/**
 * The half-open interval {@code [start, end)} an appointment occupies (BR-1): back-to-back slots
 * share an instant but do not overlap.
 */
public record TimeSlot(Instant start, Instant end) {

  public TimeSlot {
    if (!start.isBefore(end)) {
      throw new IllegalArgumentException("start " + start + " is not before end " + end);
    }
  }

  /** The slot of a service of the given duration that begins at {@code start}. */
  public static TimeSlot starting(Instant start, Duration duration) {
    return new TimeSlot(start, start.plus(duration));
  }
}
