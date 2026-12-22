package com.example.scheduler.appointment.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.support.ApiClient;
import com.example.scheduler.support.BookingFixture;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Requests rejected before any attempt to reserve a bay and technician (spec Section 6.1). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
class RejectBookingIT {

  private static final String PATH = "/api/v1/appointments";

  @LocalServerPort int port;
  @Autowired JdbcTemplate jdbc;

  private BookingFixture fixture;
  private ApiClient api;

  @BeforeEach
  void setUp() {
    fixture = BookingFixture.create(jdbc);
    api = new ApiClient(port);
  }

  @AfterEach
  void tearDown() {
    api.close();
    fixture.delete();
  }

  @Test
  @DisplayName("AC-15: a body without fields gives invalid-request listing every missing field")
  void rejectsMissingFieldsListingEachOne() {
    DocumentContext body = problem(api.postJson(PATH, "{}"), 400, "invalid-request");

    List<String> fields = body.read("$.errors[*].field");
    assertThat(fields)
        .containsExactly("customerId", "dealershipId", "serviceTypeId", "startAt", "vehicleId");
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      value = {
        "an id that is not a UUID | {\"customerId\": \"abc\"} | customerId",
        "a start without offset | {\"startAt\": \"2030-01-07T10:00:00\"} | startAt",
        "a body that is not JSON | {\"customerId\": | body",
      })
  @DisplayName("AC-15: an unreadable value gives invalid-request naming the field")
  void rejectsUnreadableValueNamingTheField(String caseName, String json, String field) {
    DocumentContext body = problem(api.postJson(PATH, json), 400, "invalid-request");

    List<String> fields = body.read("$.errors[*].field");
    assertThat(fields).containsExactly(field);
  }

  @Test
  @DisplayName("AC-15, BR-10: a start given as an epoch number has no offset; invalid-request")
  void rejectsStartGivenAsNumber() {
    String json =
        fixture.bookingJson("REPLACED").replace("\"REPLACED\"", "1893916800"); // 2030-01-07Z

    DocumentContext body = problem(api.postJson(PATH, json), 400, "invalid-request");

    List<String> fields = body.read("$.errors[*].field");
    assertThat(fields).containsExactly("startAt");
  }

  @ParameterizedTest(name = "unknown {0}")
  @ValueSource(strings = {"dealership", "serviceType", "customer", "vehicle"})
  @DisplayName("AC-14: an unknown referenced id gives 404 not-found naming the resource")
  void rejectsUnknownReferenceNamingTheResource(String resource) {
    UUID unknown = UUID.randomUUID();

    DocumentContext body =
        problem(
            api.postJson(PATH, fixture.bookingJson(Map.of(resource + "Id", unknown))),
            404,
            "not-found");

    assertThat(body.read("$.resource", String.class)).isEqualTo(resource);
    assertThat(body.read("$.id", String.class)).isEqualTo(unknown.toString());
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    // London is on UTC in January and UTC+1 in July (2030-07-01 is a Monday).
    "ends after closing, 2030-01-07T17:30:00Z",
    "on a Sunday, 2030-01-06T10:00:00Z",
    "ends after closing in summer time, 2030-07-01T16:30:00Z",
  })
  @DisplayName("AC-11: a slot not inside one opening window gives outside-opening-hours")
  void rejectsSlotOutsideOpeningHours(String caseName, String startAt) {
    problem(api.postJson(PATH, fixture.bookingJson(startAt)), 400, "outside-opening-hours");
  }

  @Test
  @DisplayName("AC-12: a start that is not later than now gives start-not-in-future")
  void rejectsStartInThePast() {
    // A Monday 10:00 in London, one week before the fixed clock's now.
    problem(
        api.postJson(PATH, fixture.bookingJson("2029-12-24T10:00:00Z")),
        400,
        "start-not-in-future");
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    // The fixed clock's now is 2030-01-01T00:00Z.
    "just over a year from now, 2031-01-01T10:00:00Z",
    "after the last instant PostgreSQL can store, +294277-01-04T10:00:00Z",
    "the last date-time Java can parse, +999999999-12-31T23:59:59-18:00",
  })
  @DisplayName("AC-23: a start more than a year from now gives start-too-far-ahead, never a 500")
  void rejectsStartBeyondTheBookingHorizon(String caseName, String startAt) {
    problem(api.postJson(PATH, fixture.bookingJson(startAt)), 400, "start-too-far-ahead");
  }

  @Test
  @DisplayName("AC-13: a vehicle of another customer gives vehicle-not-owned")
  void rejectsVehicleOfAnotherCustomer() {
    problem(
        api.postJson(PATH, fixture.bookingJson(Map.of("customerId", fixture.otherCustomerId))),
        400,
        "vehicle-not-owned");
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource({
    "existence before booking rules, unknown-vehicle, 2029-12-24T10:00:00Z, 404, not-found",
    "dealership first, unknown-all, 2030-01-07T10:00:00Z, 404, not-found",
    "service type before customer, unknown-from-service-type, 2030-01-07T10:00:00Z, 404,"
        + " not-found",
    "customer before vehicle, unknown-customer-and-vehicle, 2030-01-07T10:00:00Z, 404,"
        + " not-found",
    // 2029-12-23 is a Sunday in the past.
    "start before opening hours and owner, other-customer, 2029-12-23T10:00:00Z, 400,"
        + " start-not-in-future",
    // 2031-01-05 is a Sunday more than a year from now.
    "horizon before opening hours and owner, other-customer, 2031-01-05T10:00:00Z, 400,"
        + " start-too-far-ahead",
    "opening hours before owner, other-customer, 2030-01-06T10:00:00Z, 400,"
        + " outside-opening-hours",
    // 2029-12-24 is a Monday in the past; the only bay is booked then.
    "booking rules before availability, no-free-pair, 2029-12-24T10:00:00Z, 400,"
        + " start-not-in-future",
    // The vehicle is booked on the only bay at the requested time.
    "booking rules before vehicle, vehicle-booked, 2029-12-24T10:00:00Z, 400,"
        + " start-not-in-future",
    "owner before vehicle, other-customer-and-vehicle-booked, 2030-01-07T10:00:00Z, 400,"
        + " vehicle-not-owned",
    "vehicle before availability, vehicle-booked, 2030-01-07T10:00:00Z, 409,"
        + " vehicle-already-booked",
  })
  @DisplayName("Spec 6.1: a request breaking several rules gets the answer of the first check")
  void answersWithTheFirstFailingCheck(
      String caseName, String breaks, String startAt, int status, String type) {
    UUID unknown = UUID.randomUUID();
    Map<String, Object> overrides =
        switch (breaks) {
          case "unknown-vehicle" -> Map.of("vehicleId", unknown, "startAt", startAt);
          case "unknown-all" ->
              Map.of(
                  "dealershipId", unknown,
                  "serviceTypeId", UUID.randomUUID(),
                  "customerId", UUID.randomUUID(),
                  "vehicleId", UUID.randomUUID(),
                  "startAt", startAt);
          case "unknown-from-service-type" ->
              Map.of(
                  "serviceTypeId",
                  unknown,
                  "customerId",
                  UUID.randomUUID(),
                  "vehicleId",
                  UUID.randomUUID(),
                  "startAt",
                  startAt);
          case "unknown-customer-and-vehicle" ->
              Map.of("customerId", unknown, "vehicleId", UUID.randomUUID(), "startAt", startAt);
          case "vehicle-booked" -> {
            bookFixtureVehicle(startAt);
            yield Map.of("startAt", startAt);
          }
          case "other-customer-and-vehicle-booked" -> {
            bookFixtureVehicle(startAt);
            yield Map.of("customerId", fixture.otherCustomerId, "startAt", startAt);
          }
          case "no-free-pair" -> {
            fixture.addAppointment(
                fixture.bayId, fixture.technicianId, startAt, "2029-12-24T11:00:00Z");
            yield Map.of("startAt", startAt);
          }
          default -> Map.of("customerId", fixture.otherCustomerId, "startAt", startAt);
        };

    DocumentContext body =
        problem(api.postJson(PATH, fixture.bookingJson(overrides)), status, type);
    if (status == 404) {
      assertThat(body.read("$.id", String.class)).isEqualTo(unknown.toString());
    }
  }

  /** Books the fixture's vehicle on the only bay for an hour from {@code startAt}. */
  private void bookFixtureVehicle(String startAt) {
    fixture.addAppointment(
        fixture.vehicleId,
        fixture.bayId,
        fixture.technicianId,
        startAt,
        Instant.parse(startAt).plusSeconds(3600).toString());
  }

  private static DocumentContext problem(HttpResponse<String> response, int status, String type) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type"))
        .hasValueSatisfying(value -> assertThat(value).startsWith("application/problem+json"));
    DocumentContext body = JsonPath.parse(response.body());
    assertThat(body.read("$.type", String.class)).isEqualTo("/problems/" + type);
    return body;
  }
}
