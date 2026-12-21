package com.example.scheduler.appointment.domain;

import java.time.Instant;

/** What a client asks to book, parsed from the HTTP request. */
public record BookingRequest(
    CustomerId customerId,
    VehicleId vehicleId,
    ServiceTypeId serviceTypeId,
    DealershipId dealershipId,
    Instant startAt) {}
