package com.example.scheduler.catalog;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "service_type")
class ServiceTypeEntity {

  @Id private UUID id;

  @Column(name = "duration_minutes", nullable = false)
  private int durationMinutes;

  protected ServiceTypeEntity() {}

  UUID id() {
    return id;
  }

  int durationMinutes() {
    return durationMinutes;
  }
}
