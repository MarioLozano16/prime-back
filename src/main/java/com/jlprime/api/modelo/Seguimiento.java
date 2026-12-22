package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;

@Entity public class Seguimiento {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long leadId;
    public Instant paraEl, creadoEn;
    public String nota, estado = "PENDIENTE", autor;
}
