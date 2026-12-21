package com.example.scheduler.appointment.domain;

import java.time.Duration;
import java.util.Optional;

/**
 * A booking request together with the slot it needs, before a bay and technician are chosen, and
 * the idempotency key to store with it, if the client sent one.
 */
public record PlannedBooking(
    BookingRequest request, TimeSlot slot, Optional<KeyedRequest> idempotency) {

  public PlannedBooking {
    if (!slot.start().equals(request.startAt())) {
      throw new IllegalArgumentException(
          "slot start " + slot.start() + " differs from requested start " + request.startAt());
    }
  }

  /** The booking of a service of the given duration, starting when the request asks. */
  public static PlannedBooking of(BookingRequest request, Duration duration) {
    return new PlannedBooking(
        request, TimeSlot.starting(request.startAt(), duration), Optional.empty());
  }

  /** The same booking, to be stored with the key and the fingerprint of its own request. */
  public PlannedBooking withKey(IdempotencyKey key) {
    return new PlannedBooking(request, slot, Optional.of(KeyedRequest.of(key, request)));
  }
}
