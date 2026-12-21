package com.example.scheduler.appointment.domain;

/**
 * The chosen bay or technician was taken by a concurrent booking, or the database aborted the
 * attempt as a deadlock or serialization failure: a lost race. Unchecked, so the attempt's
 * transaction rolls back; the booking service then tries again with a new attempt (system-design.md
 * Section 6.3). Never reaches the client.
 */
public final class SlotTakenException extends RuntimeException {

  private final ResourcePair pair;
  private final String reason;

  /**
   * @param reason the violated constraint, or {@code deadlock} for a transaction PostgreSQL
   *     aborted; a fixed set of values, used in the log and as a metric tag
   */
  public SlotTakenException(ResourcePair pair, String reason, Throwable cause) {
    super("Lost the race for " + pair + ": " + reason, cause);
    this.pair = pair;
    this.reason = reason;
  }

  public ResourcePair pair() {
    return pair;
  }

  public String reason() {
    return reason;
  }
}
