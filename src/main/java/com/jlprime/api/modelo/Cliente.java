package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Cliente {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public String nombre, telefono, correo;
    public boolean baja, prueba, pruebaIa;
    public Instant ultimoEntranteEn, creadoEn = Instant.now();
}
