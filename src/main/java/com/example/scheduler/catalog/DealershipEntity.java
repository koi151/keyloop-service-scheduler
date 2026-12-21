package com.example.scheduler.catalog;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "dealership")
class DealershipEntity {

  @Id private UUID id;

  @Column(name = "time_zone", nullable = false)
  private String timeZone;

  @ElementCollection
  @CollectionTable(
      name = "dealership_opening_hours",
      joinColumns = @JoinColumn(name = "dealership_id"))
  private List<OpeningHoursRow> openingHours = new ArrayList<>();

  protected DealershipEntity() {}

  UUID id() {
    return id;
  }

  String timeZone() {
    return timeZone;
  }

  List<OpeningHoursRow> openingHours() {
    return List.copyOf(openingHours);
  }
}
