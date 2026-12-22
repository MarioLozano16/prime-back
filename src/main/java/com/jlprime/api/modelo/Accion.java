package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;

@Entity public class Accion {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long turnoId, leadId;
    public String herramienta, resultado;
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON) public java.util.Map<String, Object> argumentos;
    public boolean ok;
    public Instant en;
}
