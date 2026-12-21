package com.example.scheduler.catalog;

import java.time.Duration;
import java.util.UUID;

/**
 * Read model of a service type for other features.
 *
 * @param duration how long one service of this type occupies a bay and a technician
 */
public record ServiceTypeSummary(UUID id, Duration duration) {}
