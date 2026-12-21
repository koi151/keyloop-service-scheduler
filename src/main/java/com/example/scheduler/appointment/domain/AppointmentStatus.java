package com.example.scheduler.appointment.domain;

/** Lifecycle state of an appointment; only {@code CONFIRMED} ones are created (A10). */
public enum AppointmentStatus {
  CONFIRMED,
  CANCELLED
}
