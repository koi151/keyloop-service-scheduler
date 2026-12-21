package com.example.scheduler.appointment.api;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/**
 * Reads a request instant only from an ISO-8601 string with an explicit offset (spec BR-10).
 * Jackson's default would also take a JSON number as epoch seconds in UTC, which carries none.
 */
final class OffsetDateTimeText extends ValueDeserializer<OffsetDateTime> {

  @Override
  public OffsetDateTime deserialize(JsonParser parser, DeserializationContext context) {
    if (!parser.hasToken(JsonToken.VALUE_STRING)) {
      return context.reportInputMismatch(OffsetDateTime.class, "expected a date-time string");
    }
    try {
      return OffsetDateTime.parse(parser.getString());
    } catch (DateTimeParseException e) {
      return context.reportInputMismatch(OffsetDateTime.class, "date-time without offset");
    }
  }
}
