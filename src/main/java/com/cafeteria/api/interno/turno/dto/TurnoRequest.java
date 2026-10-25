package com.cafeteria.api.interno.turno.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.LocalDate;
import java.time.LocalDateTime;

public record TurnoRequest(
        @NotNull @Positive(message = "El trabajador no es válido") Long trabajadorId,
        @NotNull LocalDate fecha,
        @NotNull LocalDateTime horaInicio,
        @NotNull LocalDateTime horaFin
) {
}
