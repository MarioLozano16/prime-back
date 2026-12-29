package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Asesor {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public String nombre, telefono, correo, puesto, externoId, estado = "ACTIVO";
    public boolean recibe = true, prueba;
    public LocalDate pausadoEl;
    public Instant ultimoEn, entranteEn, leidoEn, creadoEn = Instant.now();
}
