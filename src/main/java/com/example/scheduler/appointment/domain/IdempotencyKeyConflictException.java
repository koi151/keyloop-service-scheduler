package com.example.scheduler.appointment.domain;

/**
 * Another request stored the same {@code Idempotency-Key} first, so this insert hit the key's
 * UNIQUE constraint. Unchecked, so the attempt rolls back.
 */
public final class IdempotencyKeyConflictException extends RuntimeException {

  public IdempotencyKeyConflictException(Throwable cause) {
    super("Another request stored the same idempotency key first", cause);
  }
}
