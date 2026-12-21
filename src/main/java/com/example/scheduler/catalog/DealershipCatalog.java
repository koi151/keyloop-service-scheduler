package com.example.scheduler.catalog;

import java.time.DayOfWeek;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read access to dealerships. */
@Service
@Transactional(readOnly = true)
public class DealershipCatalog {

  private final DealershipRepository repository;

  DealershipCatalog(DealershipRepository repository) {
    this.repository = repository;
  }

  /** The opening hours of the dealership with this id, or empty if there is none. */
  public Optional<DealershipHours> findHours(UUID id) {
    return repository.findById(id).map(DealershipCatalog::toHours);
  }

  private static DealershipHours toHours(DealershipEntity dealership) {
    return new DealershipHours(
        dealership.id(),
        ZoneId.of(dealership.timeZone()),
        dealership.openingHours().stream()
            .map(row ->
                new DealershipHours.Day(
                    DayOfWeek.of(row.dayOfWeek()), row.opensAt(), row.closesAt()))
            .toList());
  }
}
