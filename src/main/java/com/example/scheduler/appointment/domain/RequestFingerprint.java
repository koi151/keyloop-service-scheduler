package com.example.scheduler.appointment.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * SHA-256 (hex) of a booking request after normalisation, stored with its idempotency key to tell
 * "the same request again" from "the key reused for another request" (BR-11).
 */
public record RequestFingerprint(String value) {

  /**
   * The fingerprint of the request's five fields: ids as UUIDs, so their case does not matter, and
   * the start as an instant, so {@code 10:00+01:00} and {@code 09:00Z} are the same.
   */
  public static RequestFingerprint of(BookingRequest request) {
    // UUID.toString is lower case and Instant.toString is UTC, so equal requests give equal text.
    String canonical =
        String.join(
            "|",
            request.customerId().value().toString(),
            request.vehicleId().value().toString(),
            request.serviceTypeId().value().toString(),
            request.dealershipId().value().toString(),
            request.startAt().toString());
    return new RequestFingerprint(
        HexFormat.of().formatHex(sha256().digest(canonical.getBytes(StandardCharsets.UTF_8))));
  }

  private static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      // Every Java platform must provide SHA-256 (MessageDigest Javadoc).
      throw new IllegalStateException(e);
    }
  }
}
