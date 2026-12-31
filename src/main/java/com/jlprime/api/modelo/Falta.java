package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Falta {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long asesorId, leadId, casoId;
    public LocalDate fecha;
    public Instant en;
    public boolean cuenta, quitada;
    public String motivo, evidencia;
}
