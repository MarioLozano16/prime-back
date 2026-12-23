package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;

@Entity public class Reporte {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public String tipo, texto, cobertura, nota;
    public LocalDate dia;
    public Instant desde, hasta, en;
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON) public java.util.Map<String, Object> cifras;
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON) public java.util.List<Long> casos = java.util.List.of();
    public boolean conIa;
}
