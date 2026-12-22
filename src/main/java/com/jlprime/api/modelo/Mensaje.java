package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Mensaje {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) public Long id;
    public Long clienteId, leadId, salidaId, usuarioId;
    public String autor, canal, texto;
    public Instant en;
}
