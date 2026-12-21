package com.example.scheduler.shared;

import java.util.Map;

/**
 * Base of every exception that ends a request with a documented error. The message becomes the
 * problem-details {@code detail}. Kept free of Spring types so that framework-free code can extend
 * it.
 */
public abstract class ProblemException extends RuntimeException {

  private final ProblemType type;

  protected ProblemException(ProblemType type, String detail) {
    super(detail);
    this.type = type;
  }

  public ProblemType type() {
    return type;
  }

  /** Extra problem-details members, sent next to the standard ones. */
  public Map<String, String> extensions() {
    return Map.of();
  }
}
