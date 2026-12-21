package com.example.scheduler.customer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "vehicle")
class VehicleEntity {

  @Id private UUID id;

  @Column(name = "customer_id", nullable = false)
  private UUID customerId;

  protected VehicleEntity() {}

  UUID id() {
    return id;
  }

  UUID customerId() {
    return customerId;
  }
}
