package com.example.scheduler.appointment.application;

import com.example.scheduler.appointment.domain.Appointment;

/** What a booking request led to: a new appointment, or the one its idempotency key booked. */
public sealed interface BookingResult {

  Appointment appointment();

  /** This request booked the appointment. */
  record Created(Appointment appointment) implements BookingResult {}

  /** An earlier request with the same key and body booked it; nothing new was stored (BR-11). */
  record Replayed(Appointment appointment) implements BookingResult {}
}
