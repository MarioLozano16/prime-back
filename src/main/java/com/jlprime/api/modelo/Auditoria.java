package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Auditoria {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long usuarioId;
    public String quien, accion, objeto, detalle = "";
    public Instant en;
}
