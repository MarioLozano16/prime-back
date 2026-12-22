package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Usuario {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public String correo, nombre, rol;
    @com.fasterxml.jackson.annotation.JsonIgnore public String clave;
    public Long asesorId;
    public boolean activo = true, debeCambiar, prueba;
    @com.fasterxml.jackson.annotation.JsonIgnore public int fallos;
    public Instant bloqueadoHasta, creadoEn = Instant.now();
}
