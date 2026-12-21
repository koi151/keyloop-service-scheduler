package com.example.scheduler.appointment.infrastructure;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface AppointmentJpaRepository extends JpaRepository<AppointmentEntity, UUID> {

  Optional<AppointmentEntity> findByIdempotencyKey(String idempotencyKey);

  // The exclusion constraint's own predicate, so the planner can use its GiST index.
  @Query(
      value =
          """
          SELECT EXISTS (SELECT 1 FROM appointment
                         WHERE vehicle_id = :vehicleId
                           AND status <> 'CANCELLED'
                           AND period && tstzrange(:start, :end, '[)'))
          """,
      nativeQuery = true)
  boolean vehicleHasActiveOverlap(UUID vehicleId, Instant start, Instant end);
}
