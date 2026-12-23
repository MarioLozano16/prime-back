package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Lead {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long clienteId, propiedadId, asesorId;
    public String canal, tipo = "SIN_TIPO", etapa = "NUEVO", motivoCierre, reparto = "PENDIENTE", nivel;
    public boolean colega, saludado, botPausado;
    public Instant etapaEn, llegoEn, asignadoEn, avisoEn, relojEn, aceptadoEn, atendidoEn, seguimientoEn, importadoEn;
    public int plazoMin, recordatorios;
    public String zona, formaPago, plazo, pregunta, necesidades, resumen, temperatura, origen, origenUrl, externoId, asesorExterno;
    public BigDecimal presupuesto;
    @Version public long version;

    public boolean cerrado() { return etapa.equals("GANADO") || etapa.equals("PERDIDO"); }
}
