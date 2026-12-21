package com.example.scheduler.appointment.domain;

public record Appointment(
    AppointmentId id,
    DealershipId dealershipId,
    CustomerId customerId,
    VehicleId vehicleId,
    ServiceTypeId serviceTypeId,
    BayId bayId,
    TechnicianId technicianId,
    TimeSlot slot,
    AppointmentStatus status) {}
