package com.example.scheduler.appointment.domain;

import com.example.scheduler.shared.ProblemException;
import com.example.scheduler.shared.ProblemType;

/** The key belongs to an appointment booked by a different request: 422 (BR-11). */
public final class IdempotencyKeyReusedException extends ProblemException {

  private static final ProblemType IDEMPOTENCY_KEY_REUSED =
      new ProblemType("idempotency-key-reused", 422, "Idempotency key reused");

  public IdempotencyKeyReusedException() {
    super(
        IDEMPOTENCY_KEY_REUSED,
        "The Idempotency-Key was already used for a different request; use a new key.");
  }
}
