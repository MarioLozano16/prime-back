package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Propiedad {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public String clave, titulo, operacion, tipo, zona, moneda = "MXN", estado = "ACTIVA", caracteristicas = "", descripcion = "", fichaUrl, fotoUrl, origenId;
    public BigDecimal precio, banos;
    @Column(name = "superficie_m2") public BigDecimal superficieM2;
    public Integer recamaras;
    public Long captadorId;
    public boolean prueba, precioOculto;
    /** Quién dijo si el precio se publica. SIN_DATO: nadie; mientras tanto no se le dice a un cliente. */
    public String precioOcultoDe = "PERSONA";
    public Instant actualizadaEn = Instant.now();
}
