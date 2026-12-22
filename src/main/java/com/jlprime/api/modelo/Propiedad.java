package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Propiedad {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public String clave, titulo, operacion, tipo, zona, moneda = "MXN", estado = "ACTIVA", caracteristicas = "", fichaUrl;
    public BigDecimal precio;
    public Long captadorId;
    public boolean prueba;
    public Instant actualizadaEn = Instant.now();
}
