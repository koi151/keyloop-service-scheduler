package com.example.scheduler.appointment.domain;

import java.util.Optional;

/**
 * Finds a bay and a technician of a dealership that are both free for a slot, the technician
 * holding every skill the service type requires.
 */
public interface FreePairFinder {

  /**
   * The free pair with the lowest bay code, then the lowest technician code, or empty if none is
   * free. Stays true until the end of the transaction only for a caller holding the {@link
   * DealershipLock}; in any case the insert decides.
   */
  Optional<ResourcePair> findFirstFreePair(
      DealershipId dealershipId, ServiceTypeId serviceTypeId, TimeSlot slot);
}
