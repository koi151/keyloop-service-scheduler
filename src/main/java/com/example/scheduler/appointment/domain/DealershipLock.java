package com.example.scheduler.appointment.domain;

/**
 * Lets one booking attempt at a time choose and reserve resources of a dealership, across all
 * application instances. It only keeps attempts from choosing the same pair; the database's
 * exclusion constraints still decide (system-design.md Section 6.3).
 */
public interface DealershipLock {

  /**
   * Waits until no other transaction holds the dealership's lock, then holds it until the current
   * transaction ends. Call it inside a transaction, before reading what is free: only a read that
   * starts after the wait sees what the previous holder booked.
   */
  void holdUntilTransactionEnds(DealershipId dealershipId);
}
