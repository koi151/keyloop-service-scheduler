package com.example.scheduler.appointment.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.scheduler.support.ApiClient;
import com.example.scheduler.support.BookingFixture;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Metrics and the summary log line of booking requests (system-design.md Section 8, NFR-3). Both
 * are written after the response, so the client can have its answer a moment before they exist:
 * assertions on them wait (bounded) instead of reading once.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
@ExtendWith(OutputCaptureExtension.class)
class BookingObservabilityIT {

  private static final String PATH = "/api/v1/appointments";
  private static final String TEN = "2030-01-07T10:00:00Z";
  private static final Duration WAIT = Duration.ofSeconds(5);

  @LocalServerPort int port;
  @Autowired JdbcTemplate jdbc;
  @Autowired MeterRegistry registry;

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
      "NFR-3: booking.requests counts each booking under its outcome, including a body rejected"
          + " before the controller, and never a read; booking.attempts records the requests that"
          + " tried to reserve")
  void countsBookingsByOutcome() {
    String key = "key-" + UUID.randomUUID();
    UUID otherVehicle = fixture.addVehicle();
    Map<String, Double> before = outcomeCounts();
    DistributionSummary attempts = registry.summary("booking.attempts");
    long attemptsBefore = attempts.count();

    expectStatus(201, () -> api.postJson(PATH, fixture.bookingJson(TEN), key));
    expectStatus(200, () -> api.postJson(PATH, fixture.bookingJson(TEN), key));
    expectStatus(422, () -> api.postJson(PATH, fixture.bookingJson("2030-01-07T14:00:00Z"), key));
    expectStatus(409, () -> api.postJson(PATH, fixture.bookingJson(TEN)));
    expectStatus(
        409, () -> api.postJson(PATH, fixture.bookingJson(Map.of("vehicleId", otherVehicle))));
    expectStatus(
        404,
        () -> api.postJson(PATH, fixture.bookingJson(Map.of("dealershipId", UUID.randomUUID()))));
    expectStatus(400, () -> api.postJson(PATH, fixture.bookingJson("2020-01-06T10:00:00Z")));
    expectStatus(400, () -> api.postJson(PATH, "{}"));
    expectStatus(400, () -> api.get(PATH + "/not-a-uuid"));

    await()
        .atMost(WAIT)
        .untilAsserted(() -> {
          assertThat(delta(before, outcomeCounts()))
              .containsExactlyInAnyOrderEntriesOf(
                  Map.of(
                      "created", 1.0,
                      "replayed", 1.0,
                      "idempotency_key_reused", 1.0,
                      "vehicle_already_booked", 1.0,
                      "slot_unavailable", 1.0,
                      "not_found", 1.0,
                      "invalid", 2.0));
          // The 201 and the two 409s reached an attempt, one each.
          assertThat(attempts.count() - attemptsBefore).isEqualTo(3);
        });
  }

  @Test
  @DisplayName(
      "NFR-3: a booking logs one summary line with its outcome, bay and technician, carrying the"
          + " request id and a trace id; its metrics reach /actuator/prometheus")
  void logsOneSummaryLinePerBookingAndExposesMetrics(CapturedOutput output) {
    String requestId = "req-" + UUID.randomUUID();

    HttpResponse<String> response =
        api.postJson(PATH, fixture.bookingJson(TEN), Map.of("X-Request-Id", requestId));

    assertThat(response.statusCode()).isEqualTo(201);
    await()
        .atMost(WAIT)
        .untilAsserted(() -> assertThat(summaryLines(output, requestId)).hasSize(1));
    DocumentContext summary = summaryLines(output, requestId).getFirst();
    assertThat(summary.read("$.message", String.class))
        .startsWith("booking.finished outcome=created ")
        .contains("attempts=1", "bay=" + fixture.bayId, "technician=" + fixture.technicianId);
    assertThat(summary.read("$.traceId", String.class)).matches("[0-9a-f]{32}");

    HttpResponse<String> scrape = api.get("/actuator/prometheus");
    assertThat(scrape.statusCode()).isEqualTo(200);
    assertThat(scrape.body())
        .contains(
            "booking_requests_total{",
            "booking_attempts_count",
            "http_server_requests_seconds_bucket{");
  }

  @Test
  @DisplayName("A failed booking's summary line names the problem type")
  void logsProblemTypeOfFailedBooking(CapturedOutput output) {
    String requestId = "req-" + UUID.randomUUID();

    api.postJson(
        PATH, fixture.bookingJson("2020-01-06T10:00:00Z"), Map.of("X-Request-Id", requestId));

    await()
        .atMost(WAIT)
        .untilAsserted(() ->
            assertThat(summaryLines(output, requestId))
                .singleElement()
                .satisfies(summary ->
                    assertThat(summary.read("$.message", String.class))
                        .startsWith("booking.finished outcome=invalid ")
                        .contains("problem=start-not-in-future")));
  }

  @Test
  @DisplayName(
      "AC-25: an unexpected failure gives a 500 problem without internal detail; the log line with"
          + " its stack trace carries the request id and trace id, the summary line says 500, and"
          + " no booking outcome is counted")
  void reportsUnexpectedFailureWithoutLeakingIt(CapturedOutput output) {
    String requestId = "req-" + UUID.randomUUID();
    Map<String, Double> before = outcomeCounts();

    HttpResponse<String> response = bookWhileInsertsFail(requestId);

    assertThat(response.statusCode()).isEqualTo(500);
    assertThat(response.headers().firstValue("Content-Type")).contains("application/problem+json");
    assertThat(response.headers().firstValue("X-Request-Id")).contains(requestId);
    assertThat(JsonPath.parse(response.body()).read("$.type", String.class))
        .isEqualTo("about:blank");
    assertThat(response.body()).doesNotContain("broken by test", "Exception", "insert");
    await()
        .atMost(WAIT)
        .untilAsserted(() -> {
          assertThat(logLines(output, requestId, "request.failed"))
              .singleElement()
              .satisfies(line -> {
                assertThat(line.read("$.traceId", String.class)).matches("[0-9a-f]{32}");
                assertThat(line.read("$.error.stack_trace", String.class))
                    .contains("broken by test", "at com.example.scheduler");
              });
          assertThat(summaryLines(output, requestId))
              .singleElement()
              .satisfies(summary ->
                  assertThat(summary.read("$.message", String.class))
                      .startsWith("booking.finished outcome=error status=500 "));
        });
    assertThat(delta(before, outcomeCounts())).isEmpty();
  }

  /** Books the fixture's vehicle while a trigger makes its insert fail for no known reason. */
  private HttpResponse<String> bookWhileInsertsFail(String requestId) {
    jdbc.execute(
        """
        CREATE FUNCTION test_fail_insert() RETURNS trigger AS $$
        BEGIN
          RAISE EXCEPTION 'broken by test';
        END $$ LANGUAGE plpgsql
        """);
    jdbc.execute(
        "CREATE TRIGGER test_fail_insert BEFORE INSERT ON appointment FOR EACH ROW"
            + " WHEN (NEW.vehicle_id = '%s') EXECUTE FUNCTION test_fail_insert()"
                .formatted(fixture.vehicleId));
    try {
      return api.postJson(PATH, fixture.bookingJson(TEN), Map.of("X-Request-Id", requestId));
    } finally {
      jdbc.execute("DROP TRIGGER test_fail_insert ON appointment");
      jdbc.execute("DROP FUNCTION test_fail_insert()");
    }
  }

  private static void expectStatus(int status, Supplier<HttpResponse<String>> request) {
    assertThat(request.get().statusCode()).isEqualTo(status);
  }

  private Map<String, Double> outcomeCounts() {
    return registry.find("booking.requests").counters().stream()
        .collect(Collectors.toMap(counter -> counter.getId().getTag("outcome"), Counter::count));
  }

  private static Map<String, Double> delta(Map<String, Double> before, Map<String, Double> after) {
    return after.entrySet().stream()
        .filter(entry -> entry.getValue() > before.getOrDefault(entry.getKey(), 0.0))
        .collect(
            Collectors.toMap(
                Map.Entry::getKey,
                entry -> entry.getValue() - before.getOrDefault(entry.getKey(), 0.0)));
  }

  /** The JSON log lines of the booking summary event written for this request id. */
  private static List<DocumentContext> summaryLines(CapturedOutput output, String requestId) {
    return logLines(output, requestId, "booking.finished");
  }

  /** The JSON log lines of an event written for this request id. */
  private static List<DocumentContext> logLines(
      CapturedOutput output, String requestId, String event) {
    return output
        .getOut()
        .lines()
        .filter(line -> line.startsWith("{") && line.contains(event))
        .map(JsonPath::parse)
        .filter(line -> requestId.equals(line.read("$.requestId", String.class)))
        .toList();
  }
}
