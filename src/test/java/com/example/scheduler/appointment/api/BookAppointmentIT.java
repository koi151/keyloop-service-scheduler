package com.example.scheduler.appointment.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.support.ApiClient;
import com.example.scheduler.support.BookingFixture;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
class BookAppointmentIT {

  /** A Monday; London is on UTC in January, so this is 10:00 local time. */
  private static final String MONDAY_TEN_UTC = "2030-01-07T10:00:00Z";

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
  @DisplayName(
      "AC-1: a free bay and technician are booked for start plus duration; 201 with Location,"
          + " instants in UTC")
  void booksFreeBayAndTechnicianAndReturnsLocation() {
    HttpResponse<String> response =
        // Sent with another offset: the response must still state the instants in UTC.
        api.postJson("/api/v1/appointments", fixture.bookingJson("2030-01-07T11:00:00+01:00"));

    assertThat(response.statusCode()).isEqualTo(201);
    DocumentContext body = JsonPath.parse(response.body());
    String id = body.read("$.id");
    assertThat(response.headers().firstValue("Location")).contains("/api/v1/appointments/" + id);
    assertThat(body.read("$.serviceBayId", String.class)).isEqualTo(fixture.bayId.toString());
    assertThat(body.read("$.technicianId", String.class))
        .isEqualTo(fixture.technicianId.toString());
    assertThat(body.read("$.startAt", String.class)).isEqualTo(MONDAY_TEN_UTC);
    assertThat(body.read("$.endAt", String.class)).isEqualTo("2030-01-07T11:00:00Z");
    assertThat(body.read("$.status", String.class)).isEqualTo("CONFIRMED");
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM appointment WHERE dealership_id = ?",
                Integer.class,
                fixture.dealershipId))
        .isEqualTo(1);
  }
}
