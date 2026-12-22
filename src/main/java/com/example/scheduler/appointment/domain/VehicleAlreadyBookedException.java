package com.example.scheduler.appointment.domain;

import com.example.scheduler.shared.ProblemException;
import com.example.scheduler.shared.ProblemType;

/** The vehicle already has an active appointment overlapping the slot: 409, not retried (BR-7). */
public final class VehicleAlreadyBookedException extends ProblemException {

  private static final ProblemType VEHICLE_ALREADY_BOOKED =
      new ProblemType("vehicle-already-booked", 409, "Vehicle already booked");

  private VehicleAlreadyBookedException(String detail) {
    super(VEHICLE_ALREADY_BOOKED, detail);
  }

  private VehicleAlreadyBookedException(String detail, Throwable cause) {
    super(VEHICLE_ALREADY_BOOKED, detail, cause);
  }

  /** The check before the insert found an overlapping appointment of the vehicle. */
  public static VehicleAlreadyBookedException overlapping(VehicleId vehicleId, TimeSlot slot) {
    return new VehicleAlreadyBookedException(detail(vehicleId, slot));
  }

  /** The insert hit the vehicle's exclusion constraint. */
  public static VehicleAlreadyBookedException onInsert(
      VehicleId vehicleId, TimeSlot slot, Throwable cause) {
    return new VehicleAlreadyBookedException(detail(vehicleId, slot), cause);
  }

  private static String detail(VehicleId vehicleId, TimeSlot slot) {
    return "Vehicle "
        + vehicleId.value()
        + " already has an appointment overlapping "
        + slot.start()
        + " to "
        + slot.end()
        + ".";
  }
}
