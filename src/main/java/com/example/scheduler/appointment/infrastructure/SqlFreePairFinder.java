package com.example.scheduler.appointment.infrastructure;

import com.example.scheduler.appointment.domain.BayId;
import com.example.scheduler.appointment.domain.DealershipId;
import com.example.scheduler.appointment.domain.FreePairFinder;
import com.example.scheduler.appointment.domain.ResourcePair;
import com.example.scheduler.appointment.domain.TechnicianId;
import com.example.scheduler.appointment.domain.TimeSlot;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads {@code service_bay} and {@code technician} of other features in one statement, so the
 * search sees one consistent snapshot (system-design.md Section 3). Writes nothing.
 */
@Component
class SqlFreePairFinder implements FreePairFinder {

  // The predicate `status <> 'CANCELLED' AND period && slot` is the exclusion constraints'
  // own, so the planner can use their GiST indexes.
  // TODO: keep only technicians holding every skill the service type requires (BR-5)
  private static final String FIRST_FREE_PAIR =
      """
      WITH slot AS (SELECT tstzrange(:start, :end, '[)') AS period)
      SELECT b.id AS bay_id, t.id AS technician_id
      FROM service_bay b
      JOIN technician t ON t.dealership_id = b.dealership_id
      CROSS JOIN slot s
      WHERE b.dealership_id = :dealershipId
        AND NOT EXISTS (SELECT 1 FROM appointment a
                        WHERE a.service_bay_id = b.id
                          AND a.status <> 'CANCELLED'
                          AND a.period && s.period)
        AND NOT EXISTS (SELECT 1 FROM appointment a
                        WHERE a.technician_id = t.id
                          AND a.status <> 'CANCELLED'
                          AND a.period && s.period)
      ORDER BY b.code, t.code
      LIMIT 1
      """;

  private final JdbcClient jdbc;

  SqlFreePairFinder(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<ResourcePair> findFirstFreePair(DealershipId dealershipId, TimeSlot slot) {
    return jdbc.sql(FIRST_FREE_PAIR)
        .param("dealershipId", dealershipId.value())
        // The PostgreSQL driver binds OffsetDateTime, not Instant, as timestamptz.
        .param("start", OffsetDateTime.ofInstant(slot.start(), ZoneOffset.UTC))
        .param("end", OffsetDateTime.ofInstant(slot.end(), ZoneOffset.UTC))
        .query((resultSet, rowNumber) ->
            new ResourcePair(
                new BayId(resultSet.getObject("bay_id", UUID.class)),
                new TechnicianId(resultSet.getObject("technician_id", UUID.class))))
        .optional();
  }
}
