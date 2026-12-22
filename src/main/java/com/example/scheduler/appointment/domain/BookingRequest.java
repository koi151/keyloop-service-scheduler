package com.example.scheduler.appointment.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * What a client asks to book, parsed from the HTTP request. The start is cut to microseconds, the
 * precision it is stored with, so that the answer, the fingerprint and the stored row agree
 * (BR-10).
 */
public record BookingRequest(
    CustomerId customerId,
    VehicleId vehicleId,
    ServiceTypeId serviceTypeId,
    DealershipId dealershipId,
    Instant startAt) {

  public BookingRequest {
    startAt = startAt.truncatedTo(ChronoUnit.MICROS);
  }
}
