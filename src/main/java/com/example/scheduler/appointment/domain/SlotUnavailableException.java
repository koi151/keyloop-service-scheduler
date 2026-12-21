package com.example.scheduler.appointment.domain;

import com.example.scheduler.shared.ProblemException;
import com.example.scheduler.shared.ProblemType;

/** No bay and qualified technician can be reserved for the slot: 409 {@code slot-unavailable}. */
public final class SlotUnavailableException extends ProblemException {

  private static final ProblemType SLOT_UNAVAILABLE =
      new ProblemType("slot-unavailable", 409, "Slot unavailable");

  private SlotUnavailableException(String detail) {
    super(SLOT_UNAVAILABLE, detail);
  }

  /** BR-4, BR-5: no free bay together with a free technician holding every required skill. */
  public static SlotUnavailableException noFreePair(TimeSlot slot) {
    return new SlotUnavailableException(
        "No service bay and qualified technician are both free from "
            + slot.start()
            + " to "
            + slot.end()
            + ".");
  }

  /** BR-9: every attempt lost its race to concurrent bookings. */
  public static SlotUnavailableException afterLostRaces(TimeSlot slot) {
    return new SlotUnavailableException(
        "The free service bays and technicians from "
            + slot.start()
            + " to "
            + slot.end()
            + " were booked by other requests while this one was being made.");
  }
}
