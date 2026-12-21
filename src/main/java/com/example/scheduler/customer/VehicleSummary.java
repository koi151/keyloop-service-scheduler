package com.example.scheduler.customer;

import java.util.UUID;

/** A vehicle and the customer who owns it. */
public record VehicleSummary(UUID id, UUID ownerId) {}
