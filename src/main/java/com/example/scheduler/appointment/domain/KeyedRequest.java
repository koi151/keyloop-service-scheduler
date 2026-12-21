package com.example.scheduler.appointment.domain;

/** The idempotency key of a request together with the fingerprint stored next to it. */
public record KeyedRequest(IdempotencyKey key, RequestFingerprint fingerprint) {

  public static KeyedRequest of(IdempotencyKey key, BookingRequest request) {
    return new KeyedRequest(key, RequestFingerprint.of(request));
  }
}
