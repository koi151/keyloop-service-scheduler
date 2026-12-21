package com.example.scheduler.appointment.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.support.ApiClient;
import com.example.scheduler.support.BookingFixture;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Which bay and technician a booking gets, or 409 when no pair is free (spec BR-4, BR-5, BR-8).
 * Every test books the fixture's 60-minute service on Monday 2030-01-07 at 10:00 London time.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
class ChooseBayAndTechnicianIT {

  private static final String PATH = "/api/v1/appointments";
  private static final String TEN = "2030-01-07T10:00:00Z";
  private static final String ELEVEN = "2030-01-07T11:00:00Z";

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
  @DisplayName("AC-2: the only bay is booked 10:00-11:00; a booking at 10:00 gets slot-unavailable")
  void rejectsWhenAllBaysAreBusy() {
    fixture.addTechnician("T-02");
    fixture.addAppointment(fixture.bayId, fixture.technicianId, TEN, ELEVEN);

    rejectedAsSlotUnavailable(book());

    assertThat(fixture.appointmentCount()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "AC-3: a bay is free but the only technician with the required skill is busy;"
          + " slot-unavailable")
  void rejectsWhenBayIsFreeButNoQualifiedTechnician() {
    UUID brakes = fixture.addSkill();
    fixture.requireSkill(brakes);
    fixture.grantSkill(fixture.technicianId, brakes);
    fixture.addTechnician("T-02");
    fixture.addAppointment(fixture.addBay("BAY-2"), fixture.technicianId, TEN, ELEVEN);

    rejectedAsSlotUnavailable(book());

    assertThat(fixture.appointmentCount()).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "AC-4: of two free technicians only the second holds every required skill; it is chosen")
  void choosesTechnicianWhoHoldsEveryRequiredSkill() {
    UUID brakes = fixture.addSkill();
    UUID electrics = fixture.addSkill();
    fixture.requireSkill(brakes);
    fixture.requireSkill(electrics);
    // T-01 sorts first but holds only one of the two skills.
    fixture.grantSkill(fixture.technicianId, brakes);
    UUID qualified = fixture.addTechnician("T-02");
    fixture.grantSkill(qualified, brakes);
    fixture.grantSkill(qualified, electrics);

    DocumentContext body = booked(book());

    assertThat(body.read("$.technicianId", String.class)).isEqualTo(qualified.toString());
  }

  @Test
  @DisplayName("AC-7: of several free pairs, the lowest bay code, then technician code, is chosen")
  void choosesLowestBayCodeThenLowestTechnicianCode() {
    // Added after BAY-1 and T-01, so only ordering by code puts them first.
    UUID lowestBay = fixture.addBay("BAY-0");
    UUID lowestTechnician = fixture.addTechnician("T-00");

    DocumentContext body = booked(book());

    assertThat(body.read("$.serviceBayId", String.class)).isEqualTo(lowestBay.toString());
    assertThat(body.read("$.technicianId", String.class)).isEqualTo(lowestTechnician.toString());
  }

  @Test
  @DisplayName(
      "AC-10: bay and technician booked 09:00-10:00 and 11:00-12:00 are free for 10:00-11:00")
  void acceptsBookingThatStartsWhenAnotherEnds() {
    fixture.addAppointment(fixture.bayId, fixture.technicianId, "2030-01-07T09:00:00Z", TEN);
    fixture.addAppointment(fixture.bayId, fixture.technicianId, ELEVEN, "2030-01-07T12:00:00Z");

    DocumentContext body = booked(book());

    assertThat(body.read("$.serviceBayId", String.class)).isEqualTo(fixture.bayId.toString());
    assertThat(body.read("$.technicianId", String.class))
        .isEqualTo(fixture.technicianId.toString());
  }

  private HttpResponse<String> book() {
    return api.postJson(PATH, fixture.bookingJson(TEN));
  }

  private static DocumentContext booked(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(201);
    return JsonPath.parse(response.body());
  }

  private static void rejectedAsSlotUnavailable(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(response.headers().firstValue("Content-Type"))
        .hasValueSatisfying(value -> assertThat(value).startsWith("application/problem+json"));
    assertThat(JsonPath.parse(response.body()).read("$.type", String.class))
        .isEqualTo("/problems/slot-unavailable");
  }
}
