package com.example.scheduler.appointment.application;

import com.example.scheduler.appointment.domain.BookingRuleException;
import com.example.scheduler.appointment.domain.IdempotencyKeyReusedException;
import com.example.scheduler.appointment.domain.ResourceNotFoundException;
import com.example.scheduler.appointment.domain.SlotUnavailableException;
import com.example.scheduler.appointment.domain.VehicleAlreadyBookedException;
import com.example.scheduler.shared.ProblemException;
import java.util.Locale;
import java.util.Optional;

/** How a booking request ended, as the {@code outcome} tag of metrics and logs. */
public enum BookingOutcome {
  CREATED,
  REPLAYED,
  SLOT_UNAVAILABLE,
  VEHICLE_ALREADY_BOOKED,
  /**
   * A broken booking rule (400), or a 4xx Spring returned before the service: shape, media type.
   */
  INVALID,
  NOT_FOUND,
  IDEMPOTENCY_KEY_REUSED;

  /** The tag value: the name in lower case, e.g. {@code slot_unavailable}. */
  public String tag() {
    return name().toLowerCase(Locale.ROOT);
  }

  /** The outcome a problem of the booking path stands for; empty for any other problem. */
  static Optional<BookingOutcome> of(ProblemException problem) {
    BookingOutcome outcome =
        switch (problem) {
          case SlotUnavailableException _ -> SLOT_UNAVAILABLE;
          case VehicleAlreadyBookedException _ -> VEHICLE_ALREADY_BOOKED;
          case IdempotencyKeyReusedException _ -> IDEMPOTENCY_KEY_REUSED;
          case ResourceNotFoundException _ -> NOT_FOUND;
          case BookingRuleException _ -> INVALID;
          // ProblemException is open to every feature, so the switch cannot be exhaustive.
          default -> null;
        };
    return Optional.ofNullable(outcome);
  }
}
