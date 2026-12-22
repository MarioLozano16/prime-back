package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;

@Entity public class Turno {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long leadId;
    public String estado = "PENDIENTE", modelo, motivoModelo, error;
    public Instant noAntes, creadoEn, terminadoEn;
    public int intentos, fallos;
    public long tokensEntrada, tokensSalida;
    public BigDecimal costoUsd = BigDecimal.ZERO;
}
