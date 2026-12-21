package com.example.scheduler.shared;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.exc.MismatchedInputException;

/**
 * Turns a {@link ProblemException}, or a request Spring could not read or validate, into an RFC
 * 9457 problem-details response.
 */
@RestControllerAdvice
class ProblemDetailsHandler {

  private static final ProblemType INVALID_REQUEST =
      new ProblemType("invalid-request", 400, "Invalid request");

  /** One entry of the {@code errors} member of an {@code invalid-request} problem. */
  record InvalidField(String field, String message) {}

  @ExceptionHandler(ProblemException.class)
  ResponseEntity<ProblemDetail> handle(ProblemException exception) {
    ProblemDetail problem = problem(exception.type(), exception.getMessage());
    exception.extensions().forEach(problem::setProperty);
    return ResponseEntity.of(problem).build();
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ResponseEntity<ProblemDetail> handle(MethodArgumentNotValidException exception) {
    return invalidRequest(
        exception.getBindingResult().getFieldErrors().stream()
            .map(error ->
                new InvalidField(
                    error.getField(),
                    Objects.requireNonNullElse(error.getDefaultMessage(), "is invalid")))
            .sorted(Comparator.comparing(InvalidField::field))
            .toList());
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<ProblemDetail> handle(HttpMessageNotReadableException exception) {
    // Jackson stops at the first value it cannot read, so at most one field is known.
    if (exception.getCause() instanceof JacksonException cause && !cause.getPath().isEmpty()) {
      String field =
          cause.getPath().stream()
              .map(JacksonException.Reference::getPropertyName)
              .filter(Objects::nonNull)
              .collect(Collectors.joining("."));
      Class<?> target =
          cause instanceof MismatchedInputException mismatch ? mismatch.getTargetType() : null;
      return invalidRequest(List.of(new InvalidField(field, expected(target))));
    }
    return invalidRequest(List.of(new InvalidField("body", "must be a JSON object")));
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ResponseEntity<ProblemDetail> handle(MethodArgumentTypeMismatchException exception) {
    return invalidRequest(
        List.of(new InvalidField(exception.getName(), expected(exception.getRequiredType()))));
  }

  private static String expected(@Nullable Class<?> type) {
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
    return ResponseEntity.of(problem).build();
  }

  private static ProblemDetail problem(ProblemType type, String detail) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(type.status()), detail);
    problem.setType(URI.create("/problems/" + type.name()));
    problem.setTitle(type.title());
    return problem;
  }
}
