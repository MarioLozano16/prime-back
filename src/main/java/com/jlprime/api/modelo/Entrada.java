package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Entrada {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public String externo, clase, estado = "PENDIENTE";
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON) public java.util.Map<String, Object> cuerpo;
    public int intentos;
    public Instant recibidaEn, noAntes;
}
