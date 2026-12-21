package com.example.scheduler.appointment.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.support.ApiClient;
import com.example.scheduler.support.BookingFixture;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.net.http.HttpResponse;
import java.util.Map;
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
 * A vehicle is in one place at a time (spec BR-7). The fixture's dealership gets a second bay and
 * technician, so a free pair always exists and only the vehicle can block a booking.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
class VehicleOverlapIT {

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
    fixture.addBay("BAY-2");
    fixture.addTechnician("T-02");
    api = new ApiClient(port);
  }

  @AfterEach
  void tearDown() {
    api.close();
    fixture.delete();
  }

  @Test
  @DisplayName(
      "AC-9: the vehicle is booked 10:00-11:00; booking it at 10:30 gives vehicle-already-booked")
  void rejectsSecondOverlappingBookingForSameVehicle() {
    assertThat(api.postJson(PATH, fixture.bookingJson(TEN)).statusCode()).isEqualTo(201);

    DocumentContext body =
        rejectedAsVehicleAlreadyBooked(
            api.postJson(PATH, fixture.bookingJson("2030-01-07T10:30:00Z")));

    assertThat(body.read("$.detail", String.class)).contains(fixture.vehicleId.toString());
    assertThat(fixture.appointmentCount()).isEqualTo(1);
  }

  @Test
  @DisplayName("AC-9: the vehicle booked at one dealership cannot be booked at another meanwhile")
  void rejectsOverlappingBookingForSameVehicleAtAnotherDealership() {
    BookingFixture otherDealership = BookingFixture.create(jdbc);
    try {
      assertThat(api.postJson(PATH, fixture.bookingJson(TEN)).statusCode()).isEqualTo(201);

      rejectedAsVehicleAlreadyBooked(
          api.postJson(
              PATH,
              fixture.bookingJson(
                  Map.of(
                      "dealershipId", otherDealership.dealershipId,
                      "serviceTypeId", otherDealership.serviceTypeId,
                      "startAt", "2030-01-07T10:30:00Z"))));

      assertThat(otherDealership.appointmentCount()).isZero();
    } finally {
      otherDealership.delete();
    }
  }

  @Test
  @DisplayName(
      "BR-1, BR-7: the vehicle booked 09:00-10:00 and 11:00-12:00 can be booked 10:00-11:00")
  void acceptsSameVehicleBetweenTwoOfItsAppointments() {
    fixture.addAppointment(
        fixture.vehicleId, fixture.bayId, fixture.technicianId, "2030-01-07T09:00:00Z", TEN);
    fixture.addAppointment(
        fixture.vehicleId, fixture.bayId, fixture.technicianId, ELEVEN, "2030-01-07T12:00:00Z");

    assertThat(api.postJson(PATH, fixture.bookingJson(TEN)).statusCode()).isEqualTo(201);
  }

  @Test
  @DisplayName("BR-7: a cancelled appointment of the vehicle does not block it")
  void ignoresCancelledAppointmentOfVehicle() {
    fixture.addAppointment(fixture.vehicleId, fixture.bayId, fixture.technicianId, TEN, ELEVEN);
    jdbc.update(
        "UPDATE appointment SET status = 'CANCELLED' WHERE vehicle_id = ?", fixture.vehicleId);

    assertThat(api.postJson(PATH, fixture.bookingJson(TEN)).statusCode()).isEqualTo(201);
  }

  private static DocumentContext rejectedAsVehicleAlreadyBooked(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(response.headers().firstValue("Content-Type"))
        .hasValueSatisfying(value -> assertThat(value).startsWith("application/problem+json"));
    DocumentContext body = JsonPath.parse(response.body());
    assertThat(body.read("$.type", String.class)).isEqualTo("/problems/vehicle-already-booked");
    return body;
  }
}
