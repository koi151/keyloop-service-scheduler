package com.example.scheduler.appointment.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class RequestFingerprintTest {

  private static final BookingRequest REQUEST =
      new BookingRequest(
          new CustomerId(UUID.fromString("6f1c2a9e-4b3d-4e8f-9a7b-1c2d3e4f5a6b")),
          new VehicleId(UUID.fromString("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")),
          new ServiceTypeId(UUID.fromString("1b2c3d4e-5f6a-4b7c-9d8e-0f1a2b3c4d5e")),
          new DealershipId(UUID.fromString("2c3d4e5f-6a7b-4c8d-ae9f-1a2b3c4d5e6f")),
          Instant.parse("2030-01-07T09:00:00Z"));

  @ParameterizedTest(name = "{0}")
  @MethodSource("changedFields")
  @DisplayName("BR-11: a request differing in any one of the five fields has another fingerprint")
  void differsWhenAnyFieldDiffers(String field, UnaryOperator<BookingRequest> change) {
    assertThat(RequestFingerprint.of(change.apply(REQUEST)))
        .isNotEqualTo(RequestFingerprint.of(REQUEST));
  }

  @Test
  @DisplayName("The fingerprint is SHA-256 in hex, as the request_fingerprint column holds it")
  void isSha256InHex() {
    assertThat(RequestFingerprint.of(REQUEST).value()).matches("[0-9a-f]{64}");
  }

  static Stream<Arguments> changedFields() {
    UUID other = UUID.randomUUID();
    return Stream.of(
        Arguments.of(
            "customerId",
            (UnaryOperator<BookingRequest>)
                request ->
                    new BookingRequest(
                        new CustomerId(other),
                        request.vehicleId(),
                        request.serviceTypeId(),
                        request.dealershipId(),
                        request.startAt())),
        Arguments.of(
            "vehicleId",
            (UnaryOperator<BookingRequest>)
                request ->
                    new BookingRequest(
                        request.customerId(),
                        new VehicleId(other),
                        request.serviceTypeId(),
                        request.dealershipId(),
                        request.startAt())),
        Arguments.of(
            "serviceTypeId",
            (UnaryOperator<BookingRequest>)
                request ->
                    new BookingRequest(
                        request.customerId(),
                        request.vehicleId(),
                        new ServiceTypeId(other),
                        request.dealershipId(),
                        request.startAt())),
        Arguments.of(
            "dealershipId",
            (UnaryOperator<BookingRequest>)
                request ->
                    new BookingRequest(
                        request.customerId(),
                        request.vehicleId(),
                        request.serviceTypeId(),
                        new DealershipId(other),
                        request.startAt())),
        Arguments.of(
            "startAt",
            (UnaryOperator<BookingRequest>)
                request -> withStart(request.startAt().plusSeconds(60))));
  }

  private static BookingRequest withStart(Instant start) {
    return new BookingRequest(
        REQUEST.customerId(),
        REQUEST.vehicleId(),
        REQUEST.serviceTypeId(),
        REQUEST.dealershipId(),
        start);
  }
}
