package com.example.scheduler;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.scheduler.support.ApiClient;
import com.example.scheduler.support.FixedClock;
import com.example.scheduler.support.PostgresContainer;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * Keeps {@code docs/openapi.yaml} equal to the document the code generates. After an intended API
 * change, run with {@code -Dopenapi.write=true} to rewrite the file, then review its diff.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({PostgresContainer.class, FixedClock.class})
class OpenApiContractIT {

  private static final Path COMMITTED = Path.of("docs", "openapi.yaml");

  @LocalServerPort int port;

  @Test
  @DisplayName("the generated OpenAPI document equals the committed docs/openapi.yaml")
  void generatedDocumentMatchesCommittedFile() throws IOException {
    String generated;
    try (ApiClient api = new ApiClient(port)) {
      HttpResponse<String> response = api.get("/v3/api-docs.yaml");
      assertThat(response.statusCode()).isEqualTo(200);
      generated = response.body();
    }

    if (Boolean.getBoolean("openapi.write")) {
      Files.writeString(COMMITTED, generated);
      return;
    }
    assertThat(COMMITTED).exists();
    assertThat(generated)
        .as("docs/openapi.yaml is out of date; see this test's Javadoc")
        .isEqualTo(Files.readString(COMMITTED));
  }
}
