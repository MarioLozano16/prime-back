package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Alerta {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long leadId, asesorId;
    public String tipo, texto;
    public boolean urgente, resuelta;
    public Instant en, avisadaEn;
}
