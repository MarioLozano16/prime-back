package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Cita {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long leadId, propiedadId, asesorId;
    public Instant inicio;
    public String lugar, estado = "PROPUESTA", reporte;
    public boolean okCliente, okAsesor, okAcceso, seguimiento;
    @Column(name = "aviso_24h") public boolean aviso24h;
    @Column(name = "aviso_1h") public boolean aviso1h;
    @Version public long version;
}
