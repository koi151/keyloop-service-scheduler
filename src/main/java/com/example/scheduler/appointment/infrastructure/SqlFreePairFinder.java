package com.example.scheduler.appointment.infrastructure;

import com.example.scheduler.appointment.domain.BayId;
import com.example.scheduler.appointment.domain.DealershipId;
import com.example.scheduler.appointment.domain.FreePairFinder;
import com.example.scheduler.appointment.domain.ResourcePair;
import com.example.scheduler.appointment.domain.ServiceTypeId;
import com.example.scheduler.appointment.domain.TechnicianId;
import com.example.scheduler.appointment.domain.TimeSlot;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Reads {@code service_bay}, {@code technician}, {@code technician_skill} and {@code
 * service_type_required_skill} of other features in one statement, so the search sees one
 * consistent snapshot (system-design.md Section 3). Writes nothing. The query is erd.md Appendix
 * A.1 with a limit of one.
 */
@Component
class SqlFreePairFinder implements FreePairFinder {

  private static final String FIRST_FREE_PAIR =
      """
      WITH slot AS (SELECT tstzrange(:start, :end, '[)') AS period),
      free_bay AS (
          SELECT b.id, b.code
          FROM service_bay b, slot s
          WHERE b.dealership_id = :dealershipId
            AND NOT EXISTS (SELECT 1 FROM appointment a
                            WHERE a.service_bay_id = b.id
                              AND a.status <> 'CANCELLED'
                              AND a.period && s.period)),
      free_qualified_technician AS (
          SELECT t.id, t.code
          FROM technician t, slot s
          WHERE t.dealership_id = :dealershipId
            AND NOT EXISTS (SELECT 1 FROM service_type_required_skill r
                            WHERE r.service_type_id = :serviceTypeId
                              AND NOT EXISTS (SELECT 1 FROM technician_skill ts
                                              WHERE ts.technician_id = t.id
                                                AND ts.skill_id = r.skill_id))
            AND NOT EXISTS (SELECT 1 FROM appointment a
                            WHERE a.technician_id = t.id
                              AND a.status <> 'CANCELLED'
                              AND a.period && s.period))
      SELECT b.id AS bay_id, t.id AS technician_id
      FROM free_bay b
      CROSS JOIN free_qualified_technician t
      ORDER BY b.code, t.code
      LIMIT 1
      """;

  private final JdbcClient jdbc;

  SqlFreePairFinder(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<ResourcePair> findFirstFreePair(
      DealershipId dealershipId, ServiceTypeId serviceTypeId, TimeSlot slot) {
    return jdbc.sql(FIRST_FREE_PAIR)
        .param("dealershipId", dealershipId.value())
        .param("serviceTypeId", serviceTypeId.value())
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
