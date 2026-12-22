package com.example.scheduler.appointment.domain;

import com.example.scheduler.shared.ProblemException;
import com.example.scheduler.shared.ProblemType;
import java.time.Instant;

/** A booking request breaks one of the rules checked before any attempt: 400. */
public final class BookingRuleException extends ProblemException {

  private static final ProblemType START_NOT_IN_FUTURE =
      new ProblemType("start-not-in-future", 400, "Start is not in the future");
  private static final ProblemType START_TOO_FAR_AHEAD =
      new ProblemType("start-too-far-ahead", 400, "Start is too far ahead");
  private static final ProblemType OUTSIDE_OPENING_HOURS =
      new ProblemType("outside-opening-hours", 400, "Outside opening hours");
  private static final ProblemType VEHICLE_NOT_OWNED =
      new ProblemType("vehicle-not-owned", 400, "Vehicle not owned by customer");

  private BookingRuleException(ProblemType type, String detail) {
    super(type, detail);
  }

  /** BR-2. */
  public static BookingRuleException startNotInFuture(Instant start) {
    return new BookingRuleException(
        START_NOT_IN_FUTURE, "The start " + start + " is not later than now.");
  }

  /** BR-12. */
  public static BookingRuleException startTooFarAhead(Instant start, Instant latestStart) {
    return new BookingRuleException(
        START_TOO_FAR_AHEAD,
        "The start " + start + " is later than " + latestStart + ", one year from now.");
  }

  /** BR-3. */
  public static BookingRuleException outsideOpeningHours(TimeSlot slot) {
    return new BookingRuleException(
        OUTSIDE_OPENING_HOURS,
        "The appointment from "
            + slot.start()
            + " to "
            + slot.end()
            + " is not inside one opening window of the dealership.");
  }

  /** BR-6. */
  public static BookingRuleException vehicleNotOwned(VehicleId vehicleId, CustomerId customerId) {
    return new BookingRuleException(
        VEHICLE_NOT_OWNED,
        "Vehicle "
            + vehicleId.value()
            + " does not belong to customer "
            + customerId.value()
            + ".");
  }
}
