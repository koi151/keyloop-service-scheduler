package com.example.scheduler.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.support.ApiClient;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/** Every response carries an {@code X-Request-Id} (spec NFR-3). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
class RequestIdFilterIT {

  private static final String UUID_PATTERN =
      "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

  @LocalServerPort int port;

  private ApiClient api;

  @BeforeEach
  void setUp() {
    api = new ApiClient(port);
  }

  @AfterEach
  void tearDown() {
    api.close();
  }

  @Test
  @DisplayName("NFR-3: the client's X-Request-Id is echoed in the response")
  void echoesRequestIdHeader() {
    HttpResponse<String> response =
        api.get("/actuator/health", Map.of("X-Request-Id", "client-id-42"));

    assertThat(response.headers().firstValue("X-Request-Id")).contains("client-id-42");
  }

  @Test
  @DisplayName("NFR-3: without X-Request-Id, an error response still carries a new UUID")
  void generatesRequestIdWhenAbsent() {
    HttpResponse<String> response = api.get("/api/v1/appointments/not-a-uuid");

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.headers().firstValue("X-Request-Id"))
        .hasValueSatisfying(id -> assertThat(id).matches(UUID_PATTERN));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("unusableRequestIds")
  @DisplayName(
      "An X-Request-Id with spaces or longer than 128 characters is replaced by a new UUID, so"
          + " log fields stay short and plain")
  void replacesUnusableRequestId(String unusable) {
    HttpResponse<String> response = api.get("/actuator/health", Map.of("X-Request-Id", unusable));

    assertThat(response.headers().firstValue("X-Request-Id"))
        .hasValueSatisfying(id -> assertThat(id).matches(UUID_PATTERN));
  }

  static Stream<String> unusableRequestIds() {
    return Stream.of("has space", "x".repeat(129));
  }
}
