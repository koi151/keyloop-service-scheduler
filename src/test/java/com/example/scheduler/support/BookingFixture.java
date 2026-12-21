package com.example.scheduler.support;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Reference data for one booking test: a dealership open Monday to Friday 08:00-18:00 London time
 * with one bay and one technician, a 60-minute service type with no required skill, and one
 * customer with one vehicle, plus a second customer without one. Every row gets fresh ids, so tests
 * sharing the database do not see each other's resources; {@link #delete()} removes the rows again,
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
        UUID.randomUUID().toString().replace("-", "").substring(0, 17).toUpperCase(Locale.ROOT));
  }

  public void delete() {
    jdbc.update("DELETE FROM appointment WHERE dealership_id = ?", dealershipId);
    jdbc.update("DELETE FROM vehicle WHERE id = ?", vehicleId);
    jdbc.update("DELETE FROM customer WHERE id IN (?, ?)", customerId, otherCustomerId);
    jdbc.update("DELETE FROM technician WHERE id = ?", technicianId);
    jdbc.update("DELETE FROM service_bay WHERE id = ?", bayId);
    jdbc.update("DELETE FROM service_type WHERE id = ?", serviceTypeId);
    jdbc.update("DELETE FROM dealership WHERE id = ?", dealershipId);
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
