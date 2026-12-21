package com.example.scheduler.support;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Reference data for one booking test: a dealership open Monday to Friday 08:00-18:00 London time
 * with one bay and one technician, a 60-minute service type with no required skill, and one
 * customer with one vehicle, plus a second customer without one. Tests add bays, technicians,
 * skills and existing appointments as they need. Every row gets fresh ids, so tests sharing the
 * database do not see each other's resources; {@link #delete()} removes the rows again,
 * appointments included.
 */
public final class BookingFixture {

  public final UUID dealershipId = UUID.randomUUID();
  public final UUID serviceTypeId = UUID.randomUUID();
  public final UUID bayId = UUID.randomUUID();
  public final UUID technicianId = UUID.randomUUID();
  public final UUID customerId = UUID.randomUUID();
  public final UUID vehicleId = UUID.randomUUID();

  /** A second customer, who owns no vehicle. */
  public final UUID otherCustomerId = UUID.randomUUID();

  private final JdbcTemplate jdbc;
  private final List<UUID> skillIds = new ArrayList<>();

  private BookingFixture(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public static BookingFixture create(JdbcTemplate jdbc) {
    BookingFixture fixture = new BookingFixture(jdbc);
    fixture.insert();
    return fixture;
  }

  private void insert() {
    jdbc.update(
        "INSERT INTO dealership (id, code, name, time_zone) VALUES (?, ?, 'Test', 'Europe/London')",
        dealershipId,
        "D-" + dealershipId);
    for (int day = 1; day <= 5; day++) {
      jdbc.update(
          "INSERT INTO dealership_opening_hours (dealership_id, day_of_week, opens_at, closes_at)"
              + " VALUES (?, ?, '08:00', '18:00')",
          dealershipId,
          day);
    }
    jdbc.update(
        "INSERT INTO service_type (id, code, name, duration_minutes) VALUES (?, ?, 'Test', 60)",
        serviceTypeId,
        "ST-" + serviceTypeId);
    jdbc.update(
        "INSERT INTO service_bay (id, dealership_id, code, name) VALUES (?, ?, 'BAY-1', 'Bay')",
        bayId,
        dealershipId);
    jdbc.update(
        "INSERT INTO technician (id, dealership_id, code, full_name) VALUES (?, ?, 'T-01', 'Tech')",
        technicianId,
        dealershipId);
    jdbc.update("INSERT INTO customer (id, full_name) VALUES (?, 'Customer')", customerId);
    jdbc.update("INSERT INTO customer (id, full_name) VALUES (?, 'Other')", otherCustomerId);
    jdbc.update(
        "INSERT INTO vehicle (id, customer_id, vin, make, model) VALUES (?, ?, ?, 'Make', 'Model')",
        vehicleId,
        customerId,
        randomVin());
  }

  /** A new skill, not yet held or required by anyone. */
  public UUID addSkill() {
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO skill (id, code, name) VALUES (?, ?, 'Skill')", id, "SK-" + id);
    skillIds.add(id);
    return id;
  }

  /** Makes the fixture's service type require {@code skillId}. */
  public void requireSkill(UUID skillId) {
    jdbc.update(
        "INSERT INTO service_type_required_skill (service_type_id, skill_id) VALUES (?, ?)",
        serviceTypeId,
        skillId);
  }

  /** Gives the technician the skill. */
  public void grantSkill(UUID technicianId, UUID skillId) {
    jdbc.update(
        "INSERT INTO technician_skill (technician_id, skill_id) VALUES (?, ?)",
        technicianId,
        skillId);
  }

  /** A further bay of the dealership. */
  public UUID addBay(String code) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO service_bay (id, dealership_id, code, name) VALUES (?, ?, ?, 'Bay')",
        id,
        dealershipId,
        code);
    return id;
  }

  /** A further technician of the dealership, with no skill. */
  public UUID addTechnician(String code) {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO technician (id, dealership_id, code, full_name) VALUES (?, ?, ?, 'Tech')",
        id,
        dealershipId,
        code);
    return id;
  }

  /**
   * An existing appointment on the bay and technician from {@code startAt} to {@code endAt}, for a
   * vehicle of its own, so it never blocks the fixture's vehicle.
   */
  public void addAppointment(UUID bayId, UUID technicianId, String startAt, String endAt) {
    addAppointment(addVehicle(), bayId, technicianId, startAt, endAt);
  }

  /** An existing appointment of the fixture's customer for {@code vehicleId}. */
  public void addAppointment(
      UUID vehicleId, UUID bayId, UUID technicianId, String startAt, String endAt) {
    jdbc.update(
        "INSERT INTO appointment (dealership_id, customer_id, vehicle_id, service_type_id,"
            + " service_bay_id, technician_id, start_at, end_at)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        dealershipId,
        customerId,
        vehicleId,
        serviceTypeId,
        bayId,
        technicianId,
        OffsetDateTime.parse(startAt),
        OffsetDateTime.parse(endAt));
  }

  /** A further vehicle of the fixture's customer. */
  public UUID addVehicle() {
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO vehicle (id, customer_id, vin, make, model) VALUES (?, ?, ?, 'Make', 'Model')",
        id,
        customerId,
        randomVin());
    return id;
  }

  /** The number of appointments stored for the dealership. */
  public int appointmentCount() {
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM appointment WHERE dealership_id = ?",
            Integer.class,
            dealershipId);
    return count == null ? 0 : count;
  }

  public void delete() {
    jdbc.update("DELETE FROM appointment WHERE dealership_id = ?", dealershipId);
    jdbc.update("DELETE FROM vehicle WHERE customer_id = ?", customerId);
    jdbc.update("DELETE FROM customer WHERE id IN (?, ?)", customerId, otherCustomerId);
    jdbc.update("DELETE FROM technician WHERE dealership_id = ?", dealershipId);
    jdbc.update("DELETE FROM service_bay WHERE dealership_id = ?", dealershipId);
    jdbc.update("DELETE FROM service_type WHERE id = ?", serviceTypeId);
    skillIds.forEach(id -> jdbc.update("DELETE FROM skill WHERE id = ?", id));
    jdbc.update("DELETE FROM dealership WHERE id = ?", dealershipId);
  }

  private static String randomVin() {
    return UUID.randomUUID().toString().replace("-", "").substring(0, 17).toUpperCase(Locale.ROOT);
  }

  /** A request body booking the fixture's vehicle and service at {@code startAt}. */
  public String bookingJson(String startAt) {
    return bookingJson(Map.of("startAt", startAt));
  }

  /**
   * A request body for the fixture's ids at a valid Monday 10:00, with the given fields replaced.
   */
  public String bookingJson(Map<String, ?> overrides) {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("customerId", customerId);
    fields.put("vehicleId", vehicleId);
    fields.put("serviceTypeId", serviceTypeId);
    fields.put("dealershipId", dealershipId);
    fields.put("startAt", "2030-01-07T10:00:00Z");
    fields.putAll(overrides);
    return fields.entrySet().stream()
        .map(e -> "\"%s\": \"%s\"".formatted(e.getKey(), e.getValue()))
        .collect(Collectors.joining(", ", "{", "}"));
  }
}
