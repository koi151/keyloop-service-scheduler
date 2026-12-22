package com.example.scheduler.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.support.ApiClient;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.net.http.HttpResponse;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/** Calls refused before any controller runs still get problem details (spec Section 6.2). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
class ErrorResponseIT {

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

  @ParameterizedTest(name = "{3} {4}")
  @CsvSource({
    "GET, /api/v1/nope, text/html, 404, Not Found, X-Request-Id",
    "DELETE, /api/v1/appointments, application/json, 405, Method Not Allowed, Allow",
    "POST, /api/v1/appointments, application/xml, 406, Not Acceptable, Accept",
    "POST, /api/v1/appointments, application/json, 415, Unsupported Media Type, Accept",
  })
  @DisplayName(
      "AC-25: an unknown path, method or media type gives about:blank problem details, whatever"
          + " the client accepts, and a header naming what is supported")
  void answersUnsupportedCallsWithProblemDetails(
      String method, String path, String accept, int status, String title, String header) {
    String contentType = status == 415 ? "text/plain" : "application/json";

    HttpResponse<String> response =
        api.send(method, path, "{}", Map.of("Accept", accept, "Content-Type", contentType));

    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type")).contains("application/problem+json");
    assertThat(response.headers().firstValue(header)).isPresent();
    DocumentContext body = JsonPath.parse(response.body());
    assertThat(body.read("$.type", String.class)).isEqualTo("about:blank");
    assertThat(body.read("$.title", String.class)).isEqualTo(title);
    assertThat(body.read("$.status", Integer.class)).isEqualTo(status);
    assertThat(body.read("$.detail", String.class)).isNotBlank();
  }
}
