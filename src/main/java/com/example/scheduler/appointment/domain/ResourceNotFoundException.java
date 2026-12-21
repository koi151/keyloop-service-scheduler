package com.example.scheduler.appointment.domain;

import com.example.scheduler.shared.ProblemException;
import com.example.scheduler.shared.ProblemType;
import java.util.Map;
import java.util.UUID;

/** A requested or referenced resource does not exist: 404 {@code not-found}. */
public final class ResourceNotFoundException extends ProblemException {

  private static final ProblemType NOT_FOUND =
      new ProblemType("not-found", 404, "Resource not found");

  private final String resource;
  private final UUID id;

  private ResourceNotFoundException(String resource, UUID id) {
    super(NOT_FOUND, "No " + resource + " with id " + id + ".");
    this.resource = resource;
    this.id = id;
  }

  public static ResourceNotFoundException appointment(AppointmentId id) {
    return new ResourceNotFoundException("appointment", id.value());
  }

  @Override
  public Map<String, String> extensions() {
    return Map.of("resource", resource, "id", id.toString());
  }
}
