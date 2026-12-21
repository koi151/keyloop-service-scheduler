package com.example.scheduler.customer;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

@Entity
@Table(name = "customer")
class CustomerEntity {

  @Id private UUID id;

  protected CustomerEntity() {}
}
