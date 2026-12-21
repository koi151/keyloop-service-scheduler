package com.example.scheduler.catalog;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read access to service types. */
@Service
@Transactional(readOnly = true)
public class ServiceTypeCatalog {

  private final ServiceTypeRepository repository;

  ServiceTypeCatalog(ServiceTypeRepository repository) {
    this.repository = repository;
  }

  /** The service type with this id, or empty if there is none. */
  public Optional<ServiceTypeSummary> findById(UUID id) {
    return repository
        .findById(id)
        .map(serviceType ->
            new ServiceTypeSummary(
                serviceType.id(), Duration.ofMinutes(serviceType.durationMinutes())));
  }
}
