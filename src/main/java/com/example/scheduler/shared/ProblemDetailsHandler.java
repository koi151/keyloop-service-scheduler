package com.example.scheduler.shared;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;

/**
 * Turns every exception that ends a request into an RFC 9457 problem-details response: a {@link
 * ProblemException} or a request Spring could not read or validate with a type of this API,
 * anything else with {@code about:blank} and its HTTP status.
 */
@RestControllerAdvice
class ProblemDetailsHandler {

  private static final ProblemType INVALID_REQUEST =
      new ProblemType("invalid-request", 400, "Invalid request");

  /** The {@code detail} of every 500: what the client can do, never what went wrong. */
  static final String UNEXPECTED_FAILURE =
      "The server failed unexpectedly. Quote the X-Request-Id when reporting this.";

  private static final Logger LOG = LoggerFactory.getLogger(ProblemDetailsHandler.class);

  /** One entry of the {@code errors} member of an {@code invalid-request} problem. */
  record InvalidField(String field, String message) {}

  @ExceptionHandler(ProblemException.class)
  ResponseEntity<ProblemDetail> documentedProblem(ProblemException exception) {
    ProblemDetail problem = problem(exception.type(), exception.getMessage());
    exception.extensions().forEach(problem::setProperty);
    return respond(problem, HttpHeaders.EMPTY);
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<ProblemDetail> invalidFields(MethodArgumentNotValidException exception) {
    return invalidRequest(
        exception.getBindingResult().getFieldErrors().stream()
            .map(error -> new InvalidField(error.getField(), messageOf(error)))
            .sorted(Comparator.comparing(InvalidField::field))
            .toList());
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<ProblemDetail> unreadableBody(HttpMessageNotReadableException exception) {
    // Jackson stops at the first value it cannot read, so at most one field is known.
    if (exception.getCause() instanceof JacksonException cause && !cause.getPath().isEmpty()) {
      return invalidRequest(
          List.of(new InvalidField(fieldPath(cause), invalidValueMessage(targetType(cause)))));
    }
    return invalidRequest(List.of(new InvalidField("body", "must be a JSON object")));
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ResponseEntity<ProblemDetail> unparsableRequestValue(
      MethodArgumentTypeMismatchException exception) {
    return invalidRequest(
        List.of(
            new InvalidField(
                exception.getName(), invalidValueMessage(exception.getRequiredType()))));
  }

  /**
   * A constraint on a header failed, such as the length of {@code Idempotency-Key}. Spring then
   * validates the {@code @Valid} body in the same pass, so its field errors arrive here too.
   */
  @ExceptionHandler(HandlerMethodValidationException.class)
  ResponseEntity<ProblemDetail> invalidParameters(HandlerMethodValidationException exception) {
    return invalidRequest(
        exception.getParameterValidationResults().stream()
            .flatMap(ProblemDetailsHandler::fieldsOf)
            .sorted(Comparator.comparing(InvalidField::field))
            .toList());
  }

  /** The client went away while its answer was being written: nobody to answer, no failure. */
  @ExceptionHandler(AsyncRequestNotUsableException.class)
  void clientDisconnected() {}

  /**
   * Everything else. Spring's own refusals (no such path, unsupported method or media type) say
   * their status and headers through {@link ErrorResponse}; the rest is an unexpected failure. It
   * is logged here, while the request id and trace id are still in the logging context, and the
   * client learns nothing about it.
   */
  @ExceptionHandler(Exception.class)
  ResponseEntity<ProblemDetail> otherFailure(Exception exception) {
    if (exception instanceof ErrorResponse refusal && refusal.getStatusCode().is4xxClientError()) {
      String detail =
          Objects.requireNonNullElse(refusal.getBody().getDetail(), "The request was refused.");
      return respond(untyped(refusal.getStatusCode(), detail), refusal.getHeaders());
    }
    LOG.error("request.failed", exception);
    return respond(
        untyped(HttpStatus.INTERNAL_SERVER_ERROR, UNEXPECTED_FAILURE), HttpHeaders.EMPTY);
  }

  private static Stream<InvalidField> fieldsOf(ParameterValidationResult result) {
    if (result instanceof ParameterErrors body) {
      return body.getFieldErrors().stream()
          .map(error -> new InvalidField(error.getField(), messageOf(error)));
    }
    String name = parameterName(result.getMethodParameter());
    return result.getResolvableErrors().stream()
        .map(error -> new InvalidField(name, messageOf(error)));
  }

  private static String messageOf(MessageSourceResolvable error) {
    return Objects.requireNonNullElse(error.getDefaultMessage(), "is invalid");
  }

  /** The name the client used: the header's name for a header, else the parameter's. */
  private static String parameterName(MethodParameter parameter) {
    RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
    if (header != null && !header.name().isEmpty()) {
      return header.name();
    }
    return Objects.requireNonNullElse(parameter.getParameterName(), "parameter");
  }

  /** The path of the property Jackson could not read, its names joined by dots. */
  private static String fieldPath(JacksonException cause) {
    return cause.getPath().stream()
        .map(JacksonException.Reference::getPropertyName)
        .filter(Objects::nonNull)
        .collect(Collectors.joining("."));
  }

  private static @Nullable Class<?> targetType(JacksonException cause) {
    return cause instanceof MismatchedInputException mismatch ? mismatch.getTargetType() : null;
  }

  private static String invalidValueMessage(@Nullable Class<?> type) {
    if (type == UUID.class) {
      return "must be a UUID";
    }
    if (type == OffsetDateTime.class) {
      return "must be an ISO-8601 date-time with an offset (Z or ±hh:mm)";
    }
    return "has an invalid value";
  }

  private static ResponseEntity<ProblemDetail> invalidRequest(List<InvalidField> errors) {
    ProblemDetail problem =
        problem(INVALID_REQUEST, "The request is invalid; see errors for each field.");
    problem.setProperty("errors", errors);
    return respond(problem, HttpHeaders.EMPTY);
  }

  /**
   * Sets the content type, so that the body is also sent to a client that does not accept it, such
   * as one that just got a 406.
   */
  private static ResponseEntity<ProblemDetail> respond(ProblemDetail problem, HttpHeaders headers) {
    return ResponseEntity.status(problem.getStatus())
        .headers(headers)
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }

  /** A problem that means no more than its status code (RFC 9457 Section 4.2.1). */
  private static ProblemDetail untyped(HttpStatusCode status, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setType(URI.create("about:blank"));
    return problem;
  }

  private static ProblemDetail problem(ProblemType type, String detail) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(type.status()), detail);
    problem.setType(URI.create("/problems/" + type.name()));
    problem.setTitle(type.title());
    return problem;
  }
}
