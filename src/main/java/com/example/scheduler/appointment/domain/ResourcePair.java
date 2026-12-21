package com.example.scheduler.appointment.domain;

/** A service bay and a technician that are both free for a slot. */
public record ResourcePair(BayId bayId, TechnicianId technicianId) {}
