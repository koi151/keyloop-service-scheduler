package com.example.scheduler.appointment.domain;

import com.example.scheduler.shared.ProblemException;
import com.example.scheduler.shared.ProblemType;

/** The vehicle already has an active appointment overlapping the slot: 409, not retried (BR-7). */
public final class VehicleAlreadyBookedException extends ProblemException {

  private static final ProblemType VEHICLE_ALREADY_BOOKED =
      new ProblemType("vehicle-already-booked", 409, "Vehicle already booked");

  private VehicleAlreadyBookedException(String detail, Throwable cause) {
    super(VEHICLE_ALREADY_BOOKED, detail, cause);
  }

  /** The insert hit the vehicle's exclusion constraint. */
  public static VehicleAlreadyBookedException onInsert(
      VehicleId vehicleId, TimeSlot slot, Throwable cause) {
    return new VehicleAlreadyBookedException(
        "Vehicle "
            + vehicleId.value()
            + " already has an appointment overlapping "
            + slot.start()
            + " to "
            + slot.end()
            + ".",
        cause);
  }
}
