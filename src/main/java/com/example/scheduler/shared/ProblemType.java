package com.example.scheduler.shared;

/**
 * A stable error type of the API. Clients see it as the problem-details {@code type} {@code
 * /problems/<name>}, together with {@code status} and {@code title}.
 *
 * @param name the last path segment of the type URI, in kebab-case
 * @param status the HTTP status code sent with it
 * @param title a short, human-readable summary that does not change between occurrences
 */
public record ProblemType(String name, int status, String title) {}
