package com.example.scheduler.appointment.domain;

import java.time.Duration;

/** A booking request together with the slot it needs, before a bay and technician are chosen. */
public record PlannedBooking(BookingRequest request, TimeSlot slot) {

  public PlannedBooking {
    if (!slot.start().equals(request.startAt())) {
      throw new IllegalArgumentException(
          "slot start " + slot.start() + " differs from requested start " + request.startAt());
    }
  }

  /** The booking of a service of the given duration, starting when the request asks. */
  public static PlannedBooking of(BookingRequest request, Duration duration) {
    return new PlannedBooking(request, TimeSlot.starting(request.startAt(), duration));
  }
}
