package com.example.scheduler.shared;

import java.net.URI;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Turns a {@link ProblemException} into an RFC 9457 problem-details response. */
@RestControllerAdvice
class ProblemDetailsHandler {

  @ExceptionHandler(ProblemException.class)
  ResponseEntity<ProblemDetail> handle(ProblemException exception) {
    ProblemType type = exception.type();
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatusCode.valueOf(type.status()), exception.getMessage());
    problem.setType(URI.create("/problems/" + type.name()));
    problem.setTitle(type.title());
    exception.extensions().forEach(problem::setProperty);
    return ResponseEntity.of(problem).build();
  }
}
