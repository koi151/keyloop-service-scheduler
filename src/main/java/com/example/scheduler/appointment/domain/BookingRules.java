package com.example.scheduler.appointment.domain;

import java.time.Duration;
import java.time.Instant;

/** The booking rules that need no lock, checked before any attempt to reserve resources. */
public final class BookingRules {

  private BookingRules() {}

  /**
   * Plans the booking if the start is later than {@code now} (BR-2), the slot lies inside the
   * opening hours (BR-3) and the vehicle belongs to the requesting customer (BR-6), checked in this
   * order (spec Section 6.1); otherwise throws {@link BookingRuleException} for the first rule
   * broken.
   */
  public static PlannedBooking plan(
      BookingRequest request,
      Duration duration,
      OpeningHours openingHours,
      CustomerId vehicleOwner,
      Instant now) {
    if (!request.startAt().isAfter(now)) {
      throw BookingRuleException.startNotInFuture(request.startAt());
    }
    PlannedBooking booking = PlannedBooking.of(request, duration);
    if (!openingHours.contains(booking.slot())) {
      throw BookingRuleException.outsideOpeningHours(booking.slot());
    }
    if (!vehicleOwner.equals(request.customerId())) {
      throw BookingRuleException.vehicleNotOwned(request.vehicleId(), request.customerId());
    }
    return booking;
  }
}
