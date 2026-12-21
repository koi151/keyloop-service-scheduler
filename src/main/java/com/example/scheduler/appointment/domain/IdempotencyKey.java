package com.example.scheduler.appointment.domain;

/** The client's {@code Idempotency-Key}: 1 to {@value #MAX_LENGTH} characters (BR-11). */
public record IdempotencyKey(String value) {

  /** Also the limit of the API's header and of the column's CHECK. */
  public static final int MAX_LENGTH = 255;

  public IdempotencyKey {
    if (value.isEmpty() || value.length() > MAX_LENGTH) {
      throw new IllegalArgumentException(
          "idempotency key must be 1 to " + MAX_LENGTH + " characters");
    }
  }
}
