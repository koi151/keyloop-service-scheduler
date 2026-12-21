package com.example.scheduler.appointment.domain;

/** An appointment stored with an idempotency key, and the fingerprint of the request behind it. */
public record KeyedAppointment(Appointment appointment, RequestFingerprint fingerprint) {}
