package com.example.scheduler.shared;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.servers.Server;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Document-level OpenAPI information; operations and schemas come from the controllers. */
@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

  private static final String REQUEST_ID = RequestIdFilter.HEADER;

  @Bean
  OpenAPI schedulerOpenApi() {
    return new OpenAPI()
        .info(
            new Info()
                .title("Unified Service Scheduler API")
                .version("v1")
                .description(
                    "Books vehicle service appointments at a dealership. A booking is confirmed"
                        + " only when a service bay and a technician are both free for"
                        + " the whole service. Errors use RFC 9457 problem details."))
        // A fixed server keeps the generated document identical on every run (the contract
        // test compares it as text); otherwise springdoc writes the random test port into it.
        .servers(List.of(new Server().url("http://localhost:8080").description("Local run")));
  }

  /**
   * Replaces the schema springdoc derives from Spring's {@code ProblemDetail} class, which shows
   * its internal {@code properties} map as a field, with the members clients actually receive.
   */
  @Bean
  OpenApiCustomizer problemDetailSchema() {
    ObjectSchema problem = new ObjectSchema();
    problem.setDescription(
        "An RFC 9457 problem details body. Some types add members of their own, described with"
            + " each response.");
    problem.addProperty(
        "type",
        new StringSchema()
            .format("uri-reference")
            .description("Stable error type, /problems/<name>; decide what to do from this."));
    problem.addProperty("title", new StringSchema().description("Short summary of the type."));
    problem.addProperty("status", new IntegerSchema().description("HTTP status code."));
    problem.addProperty(
        "detail", new StringSchema().description("What went wrong with this request."));
    problem.addProperty(
        "instance",
        new StringSchema().format("uri-reference").description("Path of the request that failed."));
    problem.addProperty(
        "errors",
        new ArraySchema()
            .items(invalidFieldSchema())
            .description(
                "Only with `invalid-request`: every missing field; when a value cannot be parsed, possibly only that field."));
    problem.addProperty(
        "resource",
        new StringSchema().description("Only with `not-found`: the kind of resource missing."));
    problem.addProperty(
        "id", new StringSchema().description("Only with `not-found`: the id that was not found."));
    problem.setRequired(List.of("type", "title", "status"));
    problem.setAdditionalProperties(true);
    return openApi -> openApi.getComponents().addSchemas("ProblemDetail", problem);
  }

  /**
   * Documents {@link RequestIdFilter} on every operation: the optional request header, and the
   * header every response carries (spec NFR-3).
   */
  @Bean
  OpenApiCustomizer requestIdHeader() {
    return openApi -> {
      openApi
          .getComponents()
          .addParameters(REQUEST_ID, requestIdParameter())
          .addHeaders(REQUEST_ID, requestIdResponseHeader());
      openApi.getPaths().values().stream()
          .flatMap(path -> path.readOperations().stream())
          .forEach(OpenApiConfig::referToRequestId);
    };
  }

  private static void referToRequestId(Operation operation) {
    operation.addParametersItem(new Parameter().$ref(REQUEST_ID));
    operation
        .getResponses()
        .values()
        .forEach(response -> response.addHeaderObject(REQUEST_ID, new Header().$ref(REQUEST_ID)));
  }

  private static Parameter requestIdParameter() {
    return new HeaderParameter()
        .name(RequestIdFilter.HEADER)
        .required(false)
        .description(
            "Optional id for this request, echoed in the response and written to every log"
                + " line of the request. Up to 128 visible ASCII characters without spaces;"
                + " any other value is replaced by a new UUID.")
        .schema(new StringSchema());
  }

  private static Header requestIdResponseHeader() {
    return new Header()
        .description(
            "The request's id: the one the client sent, or a new UUID. Quote it when reporting a"
                + " problem.")
        .schema(new StringSchema());
  }

  /** One entry of the {@code errors} member. */
  private static ObjectSchema invalidFieldSchema() {
    ObjectSchema invalidField = new ObjectSchema();
    invalidField.addProperty(
        "field",
        new StringSchema()
            .description(
                "Property, path parameter or header name, or `body` if the body is not a JSON"
                    + " object."));
    invalidField.addProperty(
        "message", new StringSchema().description("What is wrong with the value."));
    invalidField.setRequired(List.of("field", "message"));
    return invalidField;
  }
}
