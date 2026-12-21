package com.example.scheduler.appointment.domain;

import java.util.Optional;

public interface AppointmentStore {

  /** Stores a confirmed appointment for the booking on the given pair, writing it immediately. */
  Appointment insert(PlannedBooking booking, ResourcePair pair);

  Optional<Appointment> findById(AppointmentId id);
}
