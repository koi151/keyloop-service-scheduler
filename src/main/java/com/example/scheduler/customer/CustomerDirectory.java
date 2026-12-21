package com.example.scheduler.customer;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read access to customers and their vehicles. */
@Service
@Transactional(readOnly = true)
public class CustomerDirectory {

  private final CustomerRepository customers;
  private final VehicleRepository vehicles;

  CustomerDirectory(CustomerRepository customers, VehicleRepository vehicles) {
    this.customers = customers;
    this.vehicles = vehicles;
  }

  public boolean customerExists(UUID id) {
    return customers.existsById(id);
  }

  /** The vehicle with this id, or empty if there is none. */
  public Optional<VehicleSummary> findVehicle(UUID id) {
    return vehicles
        .findById(id)
        .map(vehicle -> new VehicleSummary(vehicle.id(), vehicle.customerId()));
  }
}
