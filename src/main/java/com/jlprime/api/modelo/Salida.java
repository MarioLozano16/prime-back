package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Salida {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public String para, telefono, tipo, cuerpo, uso, estado = "PENDIENTE", canal = "WHATSAPP", waId, error;
    public Long leadId, clienteId, asesorId, reporteId;
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON) public java.util.Map<String, Object> extra;
    public boolean automatica;
    public int intentos;
    public Instant noAntes, venceEn, creadaEn, entregadaEn;
}
