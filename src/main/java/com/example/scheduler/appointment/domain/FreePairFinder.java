package com.example.scheduler.appointment.domain;

import java.util.Optional;

/** Finds a bay and a technician of a dealership that are both free for a slot. */
public interface FreePairFinder {

  /**
   * The free pair with the lowest bay code, then the lowest technician code, or empty if none is
   * free. The answer may be stale by the time it is used: only the insert decides.
   */
  Optional<ResourcePair> findFirstFreePair(DealershipId dealershipId, TimeSlot slot);
}
