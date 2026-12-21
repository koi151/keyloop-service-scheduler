package com.example.scheduler.appointment.domain;

import java.util.Optional;

public interface AppointmentStore {

  /**
   * Stores a confirmed appointment for the booking on the given pair, writing it immediately.
   *
   * @throws SlotTakenException if a concurrent booking took the bay or technician, or the database
   *     aborted the write as a deadlock or serialization failure
   * @throws VehicleAlreadyBookedException if the vehicle has an overlapping appointment
   * @throws IdempotencyKeyConflictException if another request stored the same key first
   */
  Appointment insert(PlannedBooking booking, ResourcePair pair);

  Optional<Appointment> findById(AppointmentId id);

  /**
   * Whether the vehicle has an active appointment overlapping the slot. A snapshot only: a
   * concurrent booking can still win, which {@link #insert} then reports.
   */
  boolean vehicleIsBooked(VehicleId vehicleId, TimeSlot slot);
}
