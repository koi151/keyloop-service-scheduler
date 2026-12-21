package com.example.scheduler.appointment.infrastructure;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface AppointmentJpaRepository extends JpaRepository<AppointmentEntity, UUID> {}
