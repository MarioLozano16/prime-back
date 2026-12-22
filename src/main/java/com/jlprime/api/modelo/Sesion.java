package com.jlprime.api.modelo;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

@Entity public class Sesion {
    @Id public UUID id;
    public Long usuarioId;
    public String huella;
    public Instant venceEn;
    public boolean revocada;
}
